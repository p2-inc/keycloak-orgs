package io.phasetwo.service.resource;

import static io.phasetwo.service.AbstractOrganizationTest.KEYCLOAK_IMAGE;
import static io.phasetwo.service.AbstractOrganizationTest.getDeps;
import static io.phasetwo.service.Helpers.createUser;
import static io.phasetwo.service.Helpers.objectMapper;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ORG_ROLE_VIEW_ORGANIZATION;
import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.core.type.TypeReference;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.KeycloakOrgsAdminAPI;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.ws.rs.core.Response.Status;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.UserRepresentation;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Reproduces an NPE when listing the users of an organization role:
 *
 * <pre>
 * java.lang.NullPointerException: Cannot invoke "org.keycloak.models.UserModel.getServiceAccountClientLink()"
 * because "u" is null
 *   at io.phasetwo.service.model.jpa.OrganizationRoleAdapter.lambda$getUserMappingsStream$1(OrganizationRoleAdapter.java:81)
 * </pre>
 *
 * <p>Same shape as {@code OrganizationMemberOrphanedUserExportTest}, for role mappings instead of
 * memberships: {@code USER_ORGANIZATION_ROLE_MAPPING.USER_ID} has no foreign key to the Keycloak
 * user table, so a mapping can outlive its user (e.g. the user was deleted through a path that
 * bypassed the {@code UserModel.UserRemovedEvent} listener). {@code
 * OrganizationRoleAdapter#getUserMappingsStream} looks each user up by that id and dereferences the
 * result without a null check, so one such row fails the whole listing. This test inserts the row
 * directly via JDBC and drives {@code GET .../orgs/{id}/roles/{name}/users}, with and without
 * {@code excludeAdminAccounts} (each uses its own query).
 */
public class OrganizationRoleOrphanedUserTest {

  private static final Network network = Network.newNetwork();

  private static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:16")
          .withNetwork(network)
          .withNetworkAliases("postgres")
          .withDatabaseName("keycloak")
          .withUsername("keycloak")
          .withPassword("password");

  private static final KeycloakContainer keycloakContainer =
      new KeycloakContainer(KEYCLOAK_IMAGE)
          .withNetwork(network)
          .withContextPath("/auth")
          .withProviderClassesFrom("target/classes")
          .withProviderLibsFrom(getDeps())
          .withEnv("KC_DB", "postgres")
          .withEnv("KC_DB_URL", "jdbc:postgresql://postgres:5432/keycloak?loggerLevel=OFF")
          .withEnv("KC_DB_USERNAME", postgres.getUsername())
          .withEnv("KC_DB_PASSWORD", postgres.getPassword())
          .withAccessToHost(true);

  private static final String REALM = "master";

  private static Keycloak keycloak;

  @BeforeAll
  public static void setUp() {
    postgres.start();
    keycloakContainer.start();

    keycloak =
        Keycloak.getInstance(
            keycloakContainer.getAuthServerUrl(),
            REALM,
            keycloakContainer.getAdminUsername(),
            keycloakContainer.getAdminPassword(),
            "admin-cli");
  }

  @AfterAll
  public static void tearDown() {
    if (keycloakContainer != null) {
      keycloakContainer.stop();
    }
    if (postgres != null) {
      postgres.stop();
    }
    if (network != null) {
      network.close();
    }
  }

  private KeycloakOrgsAdminAPI orgsApi() {
    return new KeycloakOrgsAdminAPI(keycloakContainer.getAuthServerUrl(), REALM, keycloak);
  }

  @ParameterizedTest(name = "excludeAdminAccounts={0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "Listing a role's users with an orphaned role mapping (user deleted outside the event"
          + " listener) should not NPE, and should skip the orphaned mapping")
  void roleUsersSkipOrphanedMappingInsteadOfThrowing(boolean excludeAdminAccounts)
      throws Exception {
    // one real member holding the role, granted through the normal REST flow
    UserRepresentation member = createUser(keycloak, REALM, "rolemember-" + UUID.randomUUID());

    OrganizationRepresentation org =
        orgsApi()
            .createOrganization(
                new OrganizationRepresentation().name("orphan-role-org-" + UUID.randomUUID()));

    addMember(org.getId(), member.getId());
    grantRole(org.getId(), ORG_ROLE_VIEW_ORGANIZATION, member.getId());

    // simulate a role mapping whose user no longer exists. USER_ID has no FK to the Keycloak user
    // table, so nothing stops this row, and the same state follows from a user removed by a path
    // that skips the UserRemovedEvent listener in OrganizationResourceProviderFactory.
    insertOrphanedRoleMapping(org.getId(), ORG_ROLE_VIEW_ORGANIZATION);

    Response response =
        orgsRequest()
            .queryParam("excludeAdminAccounts", excludeAdminAccounts)
            .when()
            .get(org.getId() + "/roles/" + ORG_ROLE_VIEW_ORGANIZATION + "/users")
            .andReturn();

    // Before the fix: getUserMappingsStream() NPEs on the orphaned row. The stream is consumed
    // while the response is serialized, so the NPE surfaces wrapped by Jackson and Keycloak's
    // error handler turns it into a 400 "Cannot parse the JSON".
    assertThat(
        "listing the role's users should succeed instead of failing on the orphaned mapping: "
            + response.getBody().asString(),
        response.getStatusCode(),
        is(Status.OK.getStatusCode()));

    List<UserRepresentation> users =
        objectMapper()
            .readValue(
                response.getBody().asString(), new TypeReference<List<UserRepresentation>>() {});

    // the orphaned row must be skipped, not surfaced as a phantom user. Without
    // excludeAdminAccounts the organization's own org-admin user holds the role too, so leave it
    // out of the comparison.
    assertThat(
        users.stream()
            .map(UserRepresentation::getUsername)
            .filter(username -> !username.startsWith("org-admin-"))
            .toList(),
        contains(member.getUsername()));
  }

  private RequestSpecification orgsRequest() {
    return given()
        .baseUri(keycloakContainer.getAuthServerUrl())
        .basePath("realms/" + REALM + "/orgs")
        .contentType("application/json")
        .auth()
        .oauth2(keycloak.tokenManager().getAccessTokenString());
  }

  private void addMember(String orgId, String userId) {
    Response response = orgsRequest().when().put(orgId + "/members/" + userId).andReturn();
    assertThat(response.getStatusCode(), is(Status.CREATED.getStatusCode()));
  }

  private void grantRole(String orgId, String roleName, String userId) {
    Response response =
        orgsRequest().when().put(orgId + "/roles/" + roleName + "/users/" + userId).andReturn();
    assertThat(response.getStatusCode(), is(Status.CREATED.getStatusCode()));
  }

  private void insertOrphanedRoleMapping(String orgId, String roleName) throws SQLException {
    try (Connection conn =
        DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
      String roleId;
      try (PreparedStatement ps =
          conn.prepareStatement(
              "SELECT id FROM organization_role WHERE organization_id = ? AND name = ?")) {
        ps.setString(1, orgId);
        ps.setString(2, roleName);
        try (ResultSet rs = ps.executeQuery()) {
          assertThat("role " + roleName + " should exist on the organization", rs.next(), is(true));
          roleId = rs.getString(1);
        }
      }
      try (PreparedStatement ps =
          conn.prepareStatement(
              "INSERT INTO user_organization_role_mapping (id, created_at, user_id, role_id) "
                  + "VALUES (?, now(), ?, ?)")) {
        ps.setString(1, UUID.randomUUID().toString());
        ps.setString(2, UUID.randomUUID().toString()); // no matching USER_ENTITY row, by design
        ps.setString(3, roleId);
        ps.executeUpdate();
      }
    }
  }
}

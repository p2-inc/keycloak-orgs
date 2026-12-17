package io.phasetwo.service.resource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.phasetwo.service.representation.OrganizationScimRepresentation;
import io.phasetwo.service.representation.OrganizationsConfig;
import io.phasetwo.service.representation.SharedSecretScimAuth;
import io.phasetwo.service.scim.PhasetwoOrganizationScimServerProviderFactory;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * Calls the organization SCIM endpoints of keycloak-scim-server through the Phase Two
 * organization SCIM provider, so a change to the upstream extension points shows up here.
 */
class ScimOrganizationEndpointTest extends AbstractOrganizationTest {

  private static final String SCIM_MANAGED_ROLE = "scim-managed";
  private static final String SHARED_SECRET = "scim-endpoint-test-secret";
  private static final String SCIM_JSON = "application/scim+json";

  @BeforeEach
  void setUp() throws JsonProcessingException {
    setScimRealmFeature(true);
    if (keycloak.realm(REALM).roles().list().stream()
        .noneMatch(r -> SCIM_MANAGED_ROLE.equals(r.getName()))) {
      RoleRepresentation role = new RoleRepresentation();
      role.setName(SCIM_MANAGED_ROLE);
      keycloak.realm(REALM).roles().create(role);
    }
  }

  @AfterEach
  void tearDown() throws JsonProcessingException {
    for (var org : listOrganizations()) {
      deleteOrganization(org.getId());
    }
    for (String username : List.of("scim-alice", "not-scim-bob")) {
      keycloak.realm(REALM).users().search(username, true).stream()
          .map(UserRepresentation::getId)
          .forEach(id -> keycloak.realm(REALM).users().delete(id));
    }
    keycloak.realm(REALM).roles().deleteRole(SCIM_MANAGED_ROLE);
    setScimRealmFeature(false);
  }

  @Test
  void testCreateGetListAndDeleteUser() throws IOException {
    OrganizationRepresentation org = createDefaultOrg();
    configureScim(org.getId(), false);

    Response created =
        scim(org.getId())
            .body(
                Map.of(
                    "schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName", "scim-alice",
                    "active", true,
                    "name", Map.of("givenName", "Alice", "familyName", "Scim"),
                    "emails", List.of(Map.of("value", "alice@scim.example.com", "primary", true))))
            .post("Users");
    assertThat(created.getBody().asString(), created.getStatusCode(), is(201));
    String userId = created.jsonPath().getString("id");
    assertThat(userId, notNullValue());

    assertThat(memberIds(org), hasItem(userId));

    Response fetched = scim(org.getId()).get("Users/" + userId);
    assertThat(fetched.getStatusCode(), is(200));
    assertThat(fetched.jsonPath().getString("userName"), is("scim-alice"));

    Response listed = scim(org.getId()).get("Users");
    assertThat(listed.getStatusCode(), is(200));
    assertThat(listed.jsonPath().getList("Resources.id"), hasItem(userId));

    Response deleted = scim(org.getId()).delete("Users/" + userId);
    assertThat(deleted.getBody().asString(), deleted.getStatusCode(), is(204));

    assertThat(memberIds(org), not(hasItem(userId)));
    assertThat(scim(org.getId()).get("Users/" + userId).getStatusCode(), is(404));
  }

  @Test
  void testManageAllUsersListsMembersNotCreatedThroughScim() throws IOException {
    OrganizationRepresentation org = createDefaultOrg();

    UserRepresentation bob = new UserRepresentation();
    bob.setUsername("not-scim-bob");
    bob.setEnabled(true);
    keycloak.realm(REALM).users().create(bob).close();
    String bobId = keycloak.realm(REALM).users().search("not-scim-bob", true).get(0).getId();
    Response added = putRequest("", org.getId(), "members", bobId);
    assertThat(added.getStatusCode(), is(Status.CREATED.getStatusCode()));

    configureScim(org.getId(), false);
    assertThat(
        scim(org.getId()).get("Users").jsonPath().getList("Resources.id"), not(hasItem(bobId)));

    configureScim(org.getId(), true);
    assertThat(scim(org.getId()).get("Users").jsonPath().getList("Resources.id"), hasItem(bobId));
  }

  @Test
  void testPhaseTwoProviderIsRegisteredBesideTheKeycloakOrganizationsProvider() {
    // Both providers must survive under their own ids. They used to share "default", and the
    // organization endpoints then depended on which jar Keycloak loaded last.
    Response serverInfo =
        given()
            .baseUri(getAuthUrl())
            .auth()
            .oauth2(keycloak.tokenManager().getAccessTokenString())
            .get("admin/serverinfo");
    assertThat(serverInfo.getStatusCode(), is(200));
    Map<String, Object> providers =
        serverInfo.jsonPath().getMap("providers.organizationScimServerProvider.providers");
    assertThat(
        providers.keySet(), hasItem(PhasetwoOrganizationScimServerProviderFactory.PROVIDER_ID));
    assertThat(providers.keySet(), hasItem("default"));
  }

  @Test
  void testGroupsAreOrganizationRoles() throws IOException {
    OrganizationRepresentation org = createDefaultOrg();
    configureScim(org.getId(), false);
    String aliceId = createScimUser(org.getId(), "scim-alice");
    String engineeringId = createOrgRole(org.getId(), "engineering").getId();

    // Custom roles are groups; the default org roles are not exposed
    Response listed = scim(org.getId()).get("Groups");
    assertThat(listed.getStatusCode(), is(200));
    assertThat(listed.jsonPath().getList("Resources.displayName"), is(List.of("engineering")));
    assertThat(listed.jsonPath().getList("Resources.id"), is(List.of(engineeringId)));
    String manageMembersId =
        given()
            .baseUri(getAuthUrl())
            .auth()
            .oauth2(keycloak.tokenManager().getAccessTokenString())
            .get("realms/" + REALM + "/orgs/" + org.getId() + "/roles/manage-members")
            .jsonPath()
            .getString("id");
    assertThat(scim(org.getId()).get("Groups/" + manageMembersId).getStatusCode(), is(404));

    // PATCH add member grants the role
    Response added =
        scim(org.getId())
            .body(
                patch(
                    Map.of(
                        "op",
                        "add",
                        "path",
                        "members",
                        "value",
                        List.of(Map.of("value", aliceId)))))
            .patch("Groups/" + engineeringId);
    assertThat(added.getBody().asString(), added.getStatusCode(), is(204));
    checkUserRole(org.getId(), "engineering", aliceId, 204);
    assertThat(
        scim(org.getId()).get("Groups/" + engineeringId).jsonPath().getList("members.value"),
        is(List.of(aliceId)));

    // PATCH remove with a members filter revokes it
    Response removed =
        scim(org.getId())
            .body(patch(Map.of("op", "remove", "path", "members[value eq \"" + aliceId + "\"]")))
            .patch("Groups/" + engineeringId);
    assertThat(removed.getBody().asString(), removed.getStatusCode(), is(204));
    checkUserRole(org.getId(), "engineering", aliceId, 404);

    // A user outside the SCIM-managed members fails the whole PATCH
    UserRepresentation bob = new UserRepresentation();
    bob.setUsername("not-scim-bob");
    bob.setEnabled(true);
    keycloak.realm(REALM).users().create(bob).close();
    String bobId = keycloak.realm(REALM).users().search("not-scim-bob", true).get(0).getId();
    Response rejected =
        scim(org.getId())
            .body(
                patch(
                    Map.of(
                        "op",
                        "add",
                        "path",
                        "members",
                        "value",
                        List.of(Map.of("value", aliceId), Map.of("value", bobId)))))
            .patch("Groups/" + engineeringId);
    assertThat(rejected.getStatusCode(), is(400));
    checkUserRole(org.getId(), "engineering", aliceId, 404);
  }

  @Test
  void testCreateRenameFilterAndDeleteGroup() throws IOException {
    OrganizationRepresentation org = createDefaultOrg();
    configureScim(org.getId(), false);
    String aliceId = createScimUser(org.getId(), "scim-alice");

    // POST creates a role and grants it to the members
    Response created =
        scim(org.getId())
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "displayName",
                    "sales",
                    "members",
                    List.of(Map.of("value", aliceId))))
            .post("Groups");
    assertThat(created.getBody().asString(), created.getStatusCode(), is(201));
    String groupId = created.jsonPath().getString("id");
    checkUserRole(org.getId(), "sales", aliceId, 204);

    // A second group with the same name, or one named like a default role, is a conflict
    assertThat(
        scim(org.getId()).body(Map.of("displayName", "sales")).post("Groups").getStatusCode(),
        is(409));
    assertThat(
        scim(org.getId())
            .body(Map.of("displayName", "manage-organization"))
            .post("Groups")
            .getStatusCode(),
        is(409));

    // PATCH displayName renames the role, and the filter finds it under the new name
    Response renamed =
        scim(org.getId())
            .body(patch(Map.of("op", "replace", "path", "displayName", "value", "sales-emea")))
            .patch("Groups/" + groupId);
    assertThat(renamed.getBody().asString(), renamed.getStatusCode(), is(204));
    checkUserRole(org.getId(), "sales-emea", aliceId, 204);
    Response filtered =
        scim(org.getId()).queryParam("filter", "displayName eq \"sales-emea\"").get("Groups");
    assertThat(filtered.jsonPath().getList("Resources.id"), is(List.of(groupId)));

    // PUT with an empty member list revokes the role from every SCIM-managed member
    Response replaced =
        scim(org.getId())
            .body(Map.of("displayName", "sales-emea", "members", List.of()))
            .put("Groups/" + groupId);
    assertThat(replaced.getBody().asString(), replaced.getStatusCode(), is(200));
    checkUserRole(org.getId(), "sales-emea", aliceId, 404);

    // DELETE removes the role
    assertThat(scim(org.getId()).delete("Groups/" + groupId).getStatusCode(), is(204));
    assertThat(getRequest(org.getId(), "roles", "sales-emea").getStatusCode(), is(404));
    assertThat(scim(org.getId()).get("Groups/" + groupId).getStatusCode(), is(404));
  }

  private String createScimUser(String orgId, String username) {
    Response created =
        scim(orgId)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    username,
                    "active",
                    true,
                    "emails",
                    List.of(Map.of("value", username + "@scim.example.com", "primary", true))))
            .post("Users");
    assertThat(created.getBody().asString(), created.getStatusCode(), is(201));
    return created.jsonPath().getString("id");
  }

  private static Map<String, Object> patch(Map<String, Object> operation) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
        "Operations",
        List.of(operation));
  }

  private void configureScim(String orgId, boolean manageAllUsers) throws JsonProcessingException {
    OrganizationScimRepresentation rep = new OrganizationScimRepresentation();
    rep.setEnabled(true);
    rep.setManageAllUsers(manageAllUsers);
    SharedSecretScimAuth auth = new SharedSecretScimAuth();
    auth.setSharedSecret(SHARED_SECRET);
    rep.setAuth(auth);

    boolean exists = getRequest(orgId, "scim").getStatusCode() == 200;
    Response response = exists ? putRequest(rep, orgId, "scim") : postRequest(rep, orgId, "scim");
    assertThat(
        response.getBody().asString(),
        response.getStatusCode(),
        is(exists ? Status.OK.getStatusCode() : Status.CREATED.getStatusCode()));
  }

  private RequestSpecification scim(String orgId) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + REALM + "/scim/v2/organizations/" + orgId + "/")
        .contentType(SCIM_JSON)
        .accept(SCIM_JSON)
        .auth()
        .oauth2(SHARED_SECRET);
  }

  private List<String> memberIds(OrganizationRepresentation org) throws JsonProcessingException {
    return getOrgMembers(org, REALM).stream().map(UserRepresentation::getId).toList();
  }

  private void setScimRealmFeature(boolean enabled) throws JsonProcessingException {
    var orgConfig = new OrganizationsConfig();
    orgConfig.setScimEnabled(enabled);
    var resp = putRequest(orgConfig, getAuthUrl() + "/realms/" + REALM + "/orgs/config");
    assertThat(resp.getStatusCode(), is(Status.OK.getStatusCode()));
  }
}

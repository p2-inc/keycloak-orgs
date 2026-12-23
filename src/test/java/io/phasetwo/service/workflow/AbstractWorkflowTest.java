package io.phasetwo.service.workflow;

import static io.phasetwo.service.AbstractOrganizationTest.KEYCLOAK_IMAGE;
import static io.phasetwo.service.AbstractOrganizationTest.getDeps;
import static io.phasetwo.service.Helpers.objectMapper;
import static io.phasetwo.service.Helpers.toJsonString;
import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.core.type.TypeReference;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.Helpers;
import io.phasetwo.service.KeycloakOrgsAdminAPI;
import io.phasetwo.service.importexport.representation.KeycloakOrgsRepresentation;
import io.phasetwo.service.importexport.representation.OrganizationImportRepresentation;
import io.phasetwo.service.importexport.representation.OrganizationRoleRepresentation;
import io.phasetwo.service.importexport.representation.UserRolesRepresentation;
import io.restassured.config.EncoderConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.keycloak.services.resource.RealmResourceProviderFactory;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base for the workflow tests. All of them share one Keycloak container, separate from the one in
 * {@code AbstractOrganizationTest}, that runs immediate steps before the triggering request returns
 * and checks for due steps every second. Each test gets its own realm.
 */
abstract class AbstractWorkflowTest {

  private static final Network network = Network.newNetwork();

  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:16")
          .withNetwork(network)
          .withNetworkAliases("postgres")
          .withDatabaseName("keycloak")
          .withUsername("keycloak")
          .withPassword("password");

  static final KeycloakContainer container =
      new KeycloakContainer(KEYCLOAK_IMAGE)
          .withNetwork(network)
          .withContextPath("/auth")
          .withProviderClassesFrom("target/classes")
          .withProviderLibsFrom(providerLibs())
          .withEnv("KC_DB", "postgres")
          .withEnv("KC_DB_URL", "jdbc:postgresql://postgres:5432/keycloak?loggerLevel=OFF")
          .withEnv("KC_DB_USERNAME", "keycloak")
          .withEnv("KC_DB_PASSWORD", "password")
          .withCustomCommand("--spi-workflow--default--executor-blocking=true")
          .withCustomCommand(
              "--spi-events-listener--workflow-event-listener--step-runner-task-interval=1s");

  static {
    postgres.start();
    container.start();
  }

  Keycloak keycloak;
  String realm;

  @BeforeEach
  void createRealm() {
    realm = "wf-" + UUID.randomUUID();
    RealmRepresentation representation = new RealmRepresentation();
    representation.setRealm(realm);
    representation.setEnabled(true);
    try (Keycloak admin = adminClient()) {
      admin.realms().create(representation);
    }
    // Tokens issued before the realm existed do not have its admin roles.
    keycloak = adminClient();
  }

  @AfterEach
  void removeRealm() {
    keycloak.realm(realm).remove();
    keycloak.close();
  }

  private static Keycloak adminClient() {
    return Keycloak.getInstance(
        container.getAuthServerUrl(),
        "master",
        container.getAdminUsername(),
        container.getAdminPassword(),
        "admin-cli");
  }

  /** The usual test dependencies, plus a jar with the classes that must run in the container. */
  private static List<File> providerLibs() {
    List<File> libs = new ArrayList<>(getDeps());
    libs.add(probeJar());
    return libs;
  }

  private static File probeJar() {
    try {
      // Not a temporary file: those are readable only by this user, not by the container's user.
      Path jar = Path.of("target", "workflow-probe-" + ProcessHandle.current().pid() + ".jar");
      String prefix = WorkflowProbeProviderFactory.class.getSimpleName();
      Path classes =
          Path.of(
              "target/test-classes", AbstractWorkflowTest.class.getPackageName().replace('.', '/'));
      try (OutputStream out = Files.newOutputStream(jar);
          JarOutputStream jarOut = new JarOutputStream(out);
          Stream<Path> files = Files.list(classes)) {
        for (Path file :
            files.filter(f -> f.getFileName().toString().startsWith(prefix)).toList()) {
          jarOut.putNextEntry(
              new JarEntry(Path.of("target/test-classes").relativize(file).toString()));
          Files.copy(file, jarOut);
        }
        jarOut.putNextEntry(
            new JarEntry("META-INF/services/" + RealmResourceProviderFactory.class.getName()));
        jarOut.write(WorkflowProbeProviderFactory.class.getName().getBytes(StandardCharsets.UTF_8));
      }
      return jar.toFile();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // requests

  RequestSpecification orgsRequest() {
    return realmRequest("orgs");
  }

  RequestSpecification realmRequest(String resource) {
    return given()
        .baseUri(container.getAuthServerUrl())
        .basePath("realms/" + realm + "/" + resource)
        .contentType("application/json")
        .auth()
        .oauth2(keycloak.tokenManager().getAccessTokenString());
  }

  static void assertStatus(Response response, int status) {
    assertThat(response.asString(), response.getStatusCode(), is(status));
  }

  // users and organizations

  String createUser(String username) {
    return Helpers.createUser(keycloak, realm, username).getId();
  }

  UserRepresentation getUser(String userId) {
    return keycloak.realm(realm).users().get(userId).toRepresentation();
  }

  /** Creates an organization, which also creates its default admin, and returns its ID. */
  String createOrg(String name) throws IOException {
    return new KeycloakOrgsAdminAPI(container.getAuthServerUrl(), realm, keycloak)
        .createOrganization(new OrganizationRepresentation().name(name))
        .getId();
  }

  /** Creates an organization with a chosen ID. */
  void createOrg(String id, String name) throws IOException {
    assertStatus(orgsRequest().body(toJsonString(Map.of("id", id, "name", name))).post(), 201);
  }

  void renameOrg(String orgId, String name) throws IOException {
    assertStatus(orgsRequest().body(toJsonString(Map.of("name", name))).put(orgId), 204);
  }

  /** Changes the organization settings of the realm. Settings left out get their defaults. */
  void configureOrgs(Map<String, Object> config) throws IOException {
    assertStatus(orgsRequest().body(toJsonString(config)).put("config"), 200);
  }

  void deleteOrg(String orgId) {
    assertStatus(orgsRequest().delete(orgId), 204);
  }

  void createRole(String orgId, String role) throws IOException {
    assertStatus(
        orgsRequest().body(toJsonString(Map.of("name", role))).post(orgId + "/roles"), 201);
  }

  void addMember(String orgId, String userId) {
    assertStatus(orgsRequest().put(orgId + "/members/" + userId), 201);
  }

  void removeMember(String orgId, String userId) {
    assertStatus(orgsRequest().delete(orgId + "/members/" + userId), 204);
  }

  boolean isMember(String orgId, String userId) {
    return orgsRequest().get(orgId + "/members/" + userId).getStatusCode() == 204;
  }

  void grantRole(String orgId, String role, String userId) {
    assertStatus(orgsRequest().put(orgId + "/roles/" + role + "/users/" + userId), 201);
  }

  void revokeRole(String orgId, String role, String userId) {
    assertStatus(orgsRequest().delete(orgId + "/roles/" + role + "/users/" + userId), 204);
  }

  boolean hasRole(String orgId, String role, String userId) {
    return orgsRequest().get(orgId + "/roles/" + role + "/users/" + userId).getStatusCode() == 204;
  }

  /** Imports an organization with a role r1 and one member who has it. */
  void importOrg(String name, String userId, Boolean triggerWorkflows) throws IOException {
    OrganizationImportRepresentation organization = new OrganizationImportRepresentation();
    organization.setName(name);
    OrganizationRoleRepresentation role = new OrganizationRoleRepresentation();
    role.setName("r1");
    var representation =
        new io.phasetwo.service.importexport.representation.OrganizationRepresentation();
    representation.setOrganization(organization);
    representation.setRoles(List.of(role));
    representation.setMembers(List.of(new UserRolesRepresentation(userId, null, List.of("r1"))));
    KeycloakOrgsRepresentation body = new KeycloakOrgsRepresentation();
    body.setOrganizations(List.of(representation));

    var request = orgsRequest().body(toJsonString(body));
    if (triggerWorkflows != null) request.queryParam("triggerWorkflows", triggerWorkflows);
    assertStatus(request.post("import"), 200);
  }

  /** Creates a client with a service account, and returns the user ID of that account. */
  String createServiceAccount(String clientId) {
    ClientRepresentation client = new ClientRepresentation();
    client.setClientId(clientId);
    client.setServiceAccountsEnabled(true);
    client.setPublicClient(false);
    var clients = keycloak.realm(realm).clients();
    clients.create(client).close();
    String id = clients.findByClientId(clientId).getFirst().getId();
    return clients.get(id).getServiceAccountUser().getId();
  }

  String defaultAdmin(String orgId) {
    return keycloak
        .realm(realm)
        .users()
        .searchByUsername("org-admin-" + orgId, true)
        .getFirst()
        .getId();
  }

  /** Changes when a user became a member, in the database. A null age removes the time. */
  static void setMemberAge(String orgId, String userId, Duration age) throws SQLException {
    setCreatedAt(
        "UPDATE organization_member SET created_at = ? WHERE organization_id = ? AND user_id = ?",
        age,
        orgId,
        userId);
  }

  /** Changes when a role was granted, in the database. A null age removes the time. */
  static void setRoleAge(String orgId, String role, String userId, Duration age)
      throws SQLException {
    setCreatedAt(
        "UPDATE user_organization_role_mapping SET created_at = ? WHERE role_id ="
            + " (SELECT id FROM organization_role WHERE organization_id = ? AND name = ?)"
            + " AND user_id = ?",
        age,
        orgId,
        role,
        userId);
  }

  private static void setCreatedAt(String sql, Duration age, String... parameters)
      throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setTimestamp(1, age == null ? null : Timestamp.from(Instant.now().minus(age)));
      for (int i = 0; i < parameters.length; i++) statement.setString(i + 2, parameters[i]);
      assertThat("rows changed", statement.executeUpdate(), is(1));
    }
  }

  // recorded events

  /** The membership and role events of this realm, as "type organization-name user-id [role]". */
  List<String> recordedEvents() throws IOException {
    Response response = realmRequest(WorkflowProbeProviderFactory.ID).get("events");
    assertStatus(response, 200);
    return objectMapper().readValue(response.asString(), new TypeReference<List<String>>() {});
  }

  void clearRecordedEvents() {
    assertStatus(realmRequest(WorkflowProbeProviderFactory.ID).delete("events"), 204);
  }

  // workflows

  Response postWorkflow(String yaml) {
    return adminRequest()
        .config(
            RestAssuredConfig.config()
                .encoderConfig(
                    EncoderConfig.encoderConfig()
                        .encodeContentTypeAs("application/yaml", ContentType.TEXT)))
        .contentType("application/yaml")
        .body(yaml)
        .post("workflows");
  }

  /** Creates a workflow and returns its ID. */
  String createWorkflow(String yaml) {
    Response response = postWorkflow(yaml);
    assertStatus(response, 201);
    String location = response.getHeader("Location");
    return location.substring(location.lastIndexOf('/') + 1);
  }

  /** Runs a workflow for a user, without an event. */
  void activateWorkflow(String workflowId, String userId) {
    assertStatus(adminRequest().post("workflows/" + workflowId + "/activate/USERS/" + userId), 204);
  }

  /** The names of the workflows that are waiting to run a delayed step for a user. */
  List<String> scheduledWorkflows(String userId) {
    Response response = adminRequest().get("workflows/scheduled/" + userId);
    assertStatus(response, 200);
    return response.jsonPath().getList("name");
  }

  RequestSpecification adminRequest() {
    return given()
        .baseUri(container.getAuthServerUrl())
        .basePath("admin/realms/" + realm)
        .contentType("application/json")
        .auth()
        .oauth2(keycloak.tokenManager().getAccessTokenString());
  }

  static void await(String description, BooleanSupplier condition) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (!condition.getAsBoolean()) {
      assertThat("Timed out waiting: " + description, System.nanoTime() < deadline);
      try {
        Thread.sleep(200);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }
  }
}

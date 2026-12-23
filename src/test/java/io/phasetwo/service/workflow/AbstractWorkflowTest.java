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
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.keycloak.admin.client.Keycloak;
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
}

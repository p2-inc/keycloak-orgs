package io.phasetwo.service.resource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.KeycloakOrgsAdminAPI;
import io.phasetwo.service.model.jpa.migration.NormalizeOrganizationDomains;
import jakarta.ws.rs.core.Response.Status;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import lombok.extern.jbosslog.JBossLog;
import org.jboss.shrinkwrap.resolver.api.maven.Maven;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.keycloak.admin.client.Keycloak;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.images.PullPolicy;
import org.testcontainers.utility.MountableFile;

/**
 * Base class for database-compatibility smoke tests. To add support for a new database, extend this
 * class, annotate it with {@code @TestInstance(Lifecycle.PER_CLASS)}, and implement the three
 * abstract methods. The inherited {@code @Test} will run automatically.
 *
 * <p>Tests only execute when {@code -Dinclude.integration=true} is set (activated by the {@code
 * integration-tests} Maven profile).
 */
@JBossLog
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfSystemProperty(named = "include.integration", matches = "true")
abstract class AbstractDbCompatibilityTest {

  static final String KEYCLOAK_IMAGE =
      String.format(
          "quay.io/phasetwo/keycloak-crdb:%s", System.getProperty("keycloak-version", "26.8.0"));
  static final String REALM = "master";
  static final String ADMIN_CLI = "admin-cli";

  static final String[] DEPS = {
    "dnsjava:dnsjava",
    "org.wildfly.client:wildfly-client-config",
    "org.jboss.resteasy:resteasy-client",
    "org.jboss.resteasy:resteasy-client-api",
    "org.keycloak:keycloak-admin-client",
    "io.phasetwo.keycloak:keycloak-events"
  };

  static List<File> getDeps() {
    List<File> deps = new ArrayList<>();
    for (String dep : DEPS) {
      deps.addAll(
          Maven.resolver()
              .loadPomFromFile("./pom.xml")
              .resolve(dep)
              .withoutTransitivity()
              .asList(File.class));
    }
    return deps;
  }

  // Instance fields — non-static so each concrete subclass owns its own containers.
  Network network;
  JdbcDatabaseContainer<?> db;
  KeycloakContainer keycloak;
  Keycloak adminClient;

  /**
   * Return a fully configured database container attached to {@code network}. Set the network alias
   * here; it must match what {@link #getDbInternalUrl()} uses.
   */
  protected abstract JdbcDatabaseContainer<?> createDbContainer(Network network);

  /** Value passed to Keycloak as {@code KC_DB} (e.g. {@code "mysql"}, {@code "mariadb"}). */
  protected abstract String getDbVendor();

  /**
   * JDBC URL that the Keycloak container will use to reach the database over the shared Docker
   * network (e.g. {@code "jdbc:mysql://mysql-db:3306/keycloak"}).
   */
  protected abstract String getDbInternalUrl();

  @BeforeAll
  void setUp() {
    network = Network.newNetwork();
    db = createDbContainer(network);
    db.start();
    keycloak = buildKeycloakContainer();
    keycloak.start();
    adminClient =
        Keycloak.getInstance(
            keycloak.getAuthServerUrl(),
            REALM,
            keycloak.getAdminUsername(),
            keycloak.getAdminPassword(),
            ADMIN_CLI);
  }

  @AfterAll
  void tearDown() throws IOException {
    if (keycloak != null) stopKeycloak(keycloak);
    if (db != null) db.stop();
    if (network != null) network.close();
  }

  @Test
  void createSearchDeleteOrganization() throws Exception {
    KeycloakOrgsAdminAPI orgsApi =
        new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), REALM, adminClient);

    OrganizationRepresentation created =
        orgsApi.createOrganization(new OrganizationRepresentation().name("smoke-test-org"));
    String orgId = created.getId();
    assertNotNull(orgId);
    assertThat(created.getName(), is("smoke-test-org"));

    List<OrganizationRepresentation> orgs = orgsApi.listOrganizations();
    assertThat(
        "created org must appear in listing",
        orgs.stream().anyMatch(o -> orgId.equals(o.getId())),
        is(true));

    given()
        .baseUri(keycloak.getAuthServerUrl())
        .basePath("realms/" + REALM + "/orgs")
        .contentType("application/json")
        .auth()
        .oauth2(adminClient.tokenManager().getAccessTokenString())
        .delete(orgId)
        .then()
        .statusCode(Status.NO_CONTENT.getStatusCode());

    orgs = orgsApi.listOrganizations();
    assertThat(
        "deleted org must not appear in listing",
        orgs.stream().noneMatch(o -> orgId.equals(o.getId())),
        is(true));
  }

  @Test
  void domainLookupUsesExactNormalizedNamesAndReturnsVerificationStatus() throws Exception {
    KeycloakOrgsAdminAPI orgsApi =
        new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), REALM, adminClient);
    OrganizationRepresentation created =
        orgsApi.createOrganization(
            new OrganizationRepresentation()
                .name("domain-lookup-org")
                .domains(
                    List.of(
                        "example.com",
                        "b\u00fccher.de",
                        "xn--bcher-kva.de",
                        "ma\u00f1ana.es",
                        "mu\u0308nchen.de",
                        "legacy_domain.example")));
    String orgId = created.getId();
    try {
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var statement =
              connection.prepareStatement(
                  "UPDATE ORGANIZATION_DOMAIN SET VERIFIED = ?"
                      + " WHERE ORGANIZATION_ID = ? AND DOMAIN = ?")) {
        statement.setBoolean(1, true);
        statement.setString(2, orgId);
        statement.setString(3, "example.com");
        assertThat(statement.executeUpdate(), is(1));
        statement.setString(3, "b\u00fccher.de");
        assertThat(statement.executeUpdate(), is(1));
      }

      var request =
          given()
              .baseUri(keycloak.getAuthServerUrl())
              .basePath("realms/" + REALM + "/orgs/" + orgId + "/domains")
              .auth()
              .oauth2(adminClient.tokenManager().getAccessTokenString());
      request
          .pathParam("domain", "EXAMPLE.COM")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("example.com"))
          .body("verified", is(true));
      request
          .pathParam("domain", "xn--bcher-kva.de")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("xn--bcher-kva.de"))
          .body("verified", is(false));
      request
          .pathParam("domain", "b\u00fccher.de")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("b\u00fccher.de"))
          .body("verified", is(true));
      request
          .pathParam("domain", "XN--MAANA-PTA.ES")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("ma\u00f1ana.es"))
          .body("verified", is(false));
      request
          .pathParam("domain", "exampl_.com")
          .get("/{domain}")
          .then()
          .statusCode(Status.NOT_FOUND.getStatusCode());
      request
          .pathParam("domain", "legacy_domain.example")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("legacy_domain.example"));
      request
          .pathParam("domain", "mu\u0308nchen.de")
          .get("/{domain}")
          .then()
          .statusCode(Status.OK.getStatusCode())
          .body("domain_name", is("mu\u0308nchen.de"));
      request
          .pathParam("domain", "exampl%.com")
          .get("/{domain}")
          .then()
          .statusCode(Status.NOT_FOUND.getStatusCode());
    } finally {
      given()
          .baseUri(keycloak.getAuthServerUrl())
          .basePath("realms/" + REALM + "/orgs")
          .auth()
          .oauth2(adminClient.tokenManager().getAccessTokenString())
          .delete(orgId)
          .then()
          .statusCode(Status.NO_CONTENT.getStatusCode());
    }
  }

  /**
   * A domain stored in decomposed Unicode form (u + combining diaeresis) is the same domain as its
   * composed and punycode spellings, so a lookup by either spelling must find it.
   */
  @Test
  void domainStoredInDecomposedUnicodeFormIsFoundByEquivalentSpellings() throws Exception {
    KeycloakOrgsAdminAPI orgsApi =
        new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), REALM, adminClient);
    OrganizationRepresentation created =
        orgsApi.createOrganization(
            new OrganizationRepresentation()
                .name("decomposed-domain-org")
                .domains(List.of(DECOMPOSED_DOMAIN)));
    String orgId = created.getId();
    try {
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var statement =
              connection.prepareStatement(
                  "UPDATE ORGANIZATION_DOMAIN SET VERIFIED = ?"
                      + " WHERE ORGANIZATION_ID = ? AND DOMAIN = ?")) {
        statement.setBoolean(1, true);
        statement.setString(2, orgId);
        statement.setString(3, DECOMPOSED_DOMAIN);
        assertThat(statement.executeUpdate(), is(1));
      }

      for (String spelling : List.of(DECOMPOSED_DOMAIN, COMPOSED_DOMAIN, PUNYCODE_DOMAIN)) {
        given()
            .baseUri(keycloak.getAuthServerUrl())
            .basePath("realms/" + REALM + "/orgs/" + orgId + "/domains")
            .auth()
            .oauth2(adminClient.tokenManager().getAccessTokenString())
            .pathParam("domain", spelling)
            .get("/{domain}")
            .then()
            .statusCode(Status.OK.getStatusCode())
            .body("domain_name", is(DECOMPOSED_DOMAIN))
            .body("verified", is(true));
      }
    } finally {
      given()
          .baseUri(keycloak.getAuthServerUrl())
          .basePath("realms/" + REALM + "/orgs")
          .auth()
          .oauth2(adminClient.tokenManager().getAccessTokenString())
          .delete(orgId)
          .then()
          .statusCode(Status.NO_CONTENT.getStatusCode());
    }
  }

  @Test
  void backfillPreservesExistingDomainsAndVerification() throws Exception {
    KeycloakOrgsAdminAPI orgsApi =
        new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), REALM, adminClient);
    OrganizationRepresentation created =
        orgsApi.createOrganization(
            new OrganizationRepresentation()
                .name("domain-backfill-org")
                .domains(List.of(DECOMPOSED_DOMAIN, "legacy_domain.example")));
    String orgId = created.getId();
    try {
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var statement =
              connection.prepareStatement(
                  "UPDATE ORGANIZATION_DOMAIN SET NORMALIZED_DOMAIN = NULL, VERIFIED = ?"
                      + " WHERE ORGANIZATION_ID = ?")) {
        statement.setBoolean(1, true);
        statement.setString(2, orgId);
        assertThat(statement.executeUpdate(), is(2));
      }

      // Rows written by an older node must remain visible before they are backfilled.
      assertDecomposedDomainLookup(orgId);

      try (var connection =
          DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
        try (var insert =
            connection.prepareStatement(
                "INSERT INTO ORGANIZATION_DOMAIN (ID, DOMAIN, ORGANIZATION_ID, VERIFIED)"
                    + " VALUES (?, ?, ?, ?)")) {
          for (int i = 0; i < 501; i++) {
            insert.setString(1, UUID.randomUUID().toString());
            insert.setString(2, "batch-" + i + ".example");
            insert.setString(3, orgId);
            insert.setBoolean(4, false);
            insert.addBatch();
          }
          assertThat(insert.executeBatch().length, is(501));
        }
        var database =
            DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(connection));
        var backfill = new NormalizeOrganizationDomains();
        backfill.execute(database);
        backfill.execute(database);
        try (var query =
            connection.prepareStatement(
                "SELECT DOMAIN, NORMALIZED_DOMAIN, VERIFIED FROM ORGANIZATION_DOMAIN"
                    + " WHERE ORGANIZATION_ID = ?")) {
          query.setString(1, orgId);
          try (var rows = query.executeQuery()) {
            int count = 0;
            while (rows.next()) {
              String domain = rows.getString(1);
              if (domain.equals(DECOMPOSED_DOMAIN)) {
                assertThat(rows.getString(2), is(PUNYCODE_DOMAIN));
                assertThat(rows.getBoolean(3), is(true));
              } else if (domain.equals("legacy_domain.example")) {
                assertThat(rows.getString(2), is(""));
                assertThat(rows.getBoolean(3), is(true));
              } else {
                assertThat(rows.getString(2), is(domain));
                assertThat(rows.getBoolean(3), is(false));
              }
              count++;
            }
            assertThat(count, is(503));
          }
        }
      }
      assertDecomposedDomainLookup(orgId);
    } finally {
      given()
          .baseUri(keycloak.getAuthServerUrl())
          .basePath("realms/" + REALM + "/orgs")
          .auth()
          .oauth2(adminClient.tokenManager().getAccessTokenString())
          .delete(orgId)
          .then()
          .statusCode(Status.NO_CONTENT.getStatusCode());
    }
  }

  @Test
  void existingDomainsAreBackfilledDuringUpgrade() throws Exception {
    KeycloakOrgsAdminAPI orgsApi =
        new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), REALM, adminClient);
    OrganizationRepresentation created =
        orgsApi.createOrganization(
            new OrganizationRepresentation()
                .name("domain-upgrade-org")
                .domains(List.of(DECOMPOSED_DOMAIN)));
    String orgId = created.getId();
    try {
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var statement =
              connection.prepareStatement(
                  "UPDATE ORGANIZATION_DOMAIN SET VERIFIED = ? WHERE ORGANIZATION_ID = ?")) {
        statement.setBoolean(1, true);
        statement.setString(2, orgId);
        assertThat(statement.executeUpdate(), is(1));
      }

      stopKeycloak(keycloak);
      keycloak = null;
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var statement = connection.createStatement()) {
        statement.executeUpdate("ALTER TABLE ORGANIZATION_DOMAIN DROP COLUMN NORMALIZED_DOMAIN");
        assertThat(
            statement.executeUpdate(
                "DELETE FROM DATABASECHANGELOG_ORGANIZATI"
                    + " WHERE ID IN ('add-normalized-organization-domain',"
                    + " 'backfill-normalized-organization-domain',"
                    + " 'index-normalized-organization-domain')"),
            is(3));
      }

      keycloak = buildKeycloakContainer();
      keycloak.start();
      adminClient =
          Keycloak.getInstance(
              keycloak.getAuthServerUrl(),
              REALM,
              keycloak.getAdminUsername(),
              keycloak.getAdminPassword(),
              ADMIN_CLI);
      try (var connection =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var query =
              connection.prepareStatement(
                  "SELECT DOMAIN, NORMALIZED_DOMAIN, VERIFIED FROM ORGANIZATION_DOMAIN"
                      + " WHERE ORGANIZATION_ID = ?")) {
        query.setString(1, orgId);
        try (var rows = query.executeQuery()) {
          assertThat(rows.next(), is(true));
          assertThat(rows.getString(1), is(DECOMPOSED_DOMAIN));
          assertThat(rows.getString(2), is(PUNYCODE_DOMAIN));
          assertThat(rows.getBoolean(3), is(true));
          assertThat(rows.next(), is(false));
        }
      }
      assertDecomposedDomainLookup(orgId);
    } finally {
      if (keycloak != null && keycloak.isRunning()) {
        given()
            .baseUri(keycloak.getAuthServerUrl())
            .basePath("realms/" + REALM + "/orgs")
            .auth()
            .oauth2(adminClient.tokenManager().getAccessTokenString())
            .delete(orgId)
            .then()
            .statusCode(Status.NO_CONTENT.getStatusCode());
      }
    }
  }

  private void assertDecomposedDomainLookup(String orgId) {
    given()
        .baseUri(keycloak.getAuthServerUrl())
        .basePath("realms/" + REALM + "/orgs/" + orgId + "/domains")
        .auth()
        .oauth2(adminClient.tokenManager().getAccessTokenString())
        .pathParam("domain", COMPOSED_DOMAIN)
        .get("/{domain}")
        .then()
        .statusCode(Status.OK.getStatusCode())
        .body("domain_name", is(DECOMPOSED_DOMAIN))
        .body("verified", is(true));
  }

  static final String DECOMPOSED_DOMAIN = "münchen.de";
  static final String COMPOSED_DOMAIN = "münchen.de";
  static final String PUNYCODE_DOMAIN = "xn--mnchen-3ya.de";

  private KeycloakContainer buildKeycloakContainer() {
    KeycloakContainer kc =
        new KeycloakContainer(KEYCLOAK_IMAGE)
            .withNetwork(network)
            .withContextPath("/auth")
            .withImagePullPolicy(PullPolicy.alwaysPull())
            .withProviderClassesFrom("target/classes")
            .withProviderLibsFrom(getDeps())
            .withEnv("KC_DB", getDbVendor())
            .withEnv("KC_DB_URL", getDbInternalUrl())
            .withEnv("KC_DB_USERNAME", db.getUsername())
            .withEnv("KC_DB_PASSWORD", db.getPassword());
    if (isJacocoPresent()) {
      kc =
          kc.withCopyFileToContainer(
                  MountableFile.forHostPath("target/jacoco-agent/"), "/jacoco-agent")
              .withEnv(
                  "JAVA_OPTS",
                  "-XX:MetaspaceSize=96M -XX:MaxMetaspaceSize=256m"
                      + " -javaagent:/jacoco-agent/org.jacoco.agent-runtime.jar=destfile=/tmp/jacoco.exec");
    } else {
      kc = kc.withEnv("JAVA_OPTS", "-XX:MetaspaceSize=96M -XX:MaxMetaspaceSize=256m");
    }
    return kc;
  }

  static boolean isJacocoPresent() {
    return Files.exists(Path.of("target/jacoco-agent/org.jacoco.agent-runtime.jar"));
  }

  static void stopKeycloak(KeycloakContainer kc) throws IOException {
    if (isJacocoPresent()) {
      String containerId = kc.getContainerId();
      String shortId = containerId.length() > 12 ? containerId.substring(0, 12) : containerId;
      kc.getDockerClient().stopContainerCmd(containerId).exec();
      Files.createDirectories(Path.of("target", "jacoco-report"));
      kc.copyFileFromContainer(
          "/tmp/jacoco.exec", "./target/jacoco-report/jacoco-%s.exec".formatted(shortId));
    }
    kc.stop();
  }
}

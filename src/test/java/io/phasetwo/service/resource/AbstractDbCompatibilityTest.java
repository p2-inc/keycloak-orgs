package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.objectMapper;
import static io.phasetwo.service.Helpers.toJsonString;
import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.KeycloakOrgsAdminAPI;
import io.phasetwo.service.representation.LinkIdp;
import jakarta.ws.rs.core.Response.Status;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.jbosslog.JBossLog;
import org.jboss.shrinkwrap.resolver.api.maven.Maven;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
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
      for (String spelling : List.of(DECOMPOSED_DOMAIN, COMPOSED_DOMAIN, PUNYCODE_DOMAIN)) {
        int status =
            given()
                .baseUri(keycloak.getAuthServerUrl())
                .basePath("realms/" + REALM + "/orgs/" + orgId + "/domains")
                .auth()
                .oauth2(adminClient.tokenManager().getAccessTokenString())
                .pathParam("domain", spelling)
                .get("/{domain}")
                .statusCode();
        assertThat(
            "lookup by " + describe(spelling) + " must find the stored domain",
            status,
            is(Status.OK.getStatusCode()));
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

  /**
   * Home IdP discovery must route a user to the organization's IdP whichever equivalent spelling of
   * the organization's domain appears in the email address.
   */
  @Test
  void homeIdpDiscoveryRoutesToOrgIdpForDomainStoredInDecomposedUnicodeForm() throws Exception {
    RealmRepresentation realm =
        objectMapper()
            .readValue(
                getClass().getResourceAsStream("/realms/kc-realm-with-home-idp-flow.json"),
                RealmRepresentation.class);
    realm.setRealm(HOME_IDP_REALM);
    adminClient.realms().create(realm);
    try {
      IdentityProviderRepresentation idp = new IdentityProviderRepresentation();
      idp.setAlias(HOME_IDP_ALIAS);
      idp.setProviderId("oidc");
      idp.setEnabled(true);
      idp.setConfig(
          Map.of(
              "authorizationUrl", HOME_IDP_AUTH_URL,
              "tokenUrl", "https://idp.example.com/token",
              "clientId", "client",
              "clientSecret", "secret",
              "clientAuthMethod", "client_secret_post"));
      try (var response = adminClient.realm(HOME_IDP_REALM).identityProviders().create(idp)) {
        assertThat(response.getStatus(), is(Status.CREATED.getStatusCode()));
      }

      KeycloakOrgsAdminAPI orgsApi =
          new KeycloakOrgsAdminAPI(keycloak.getAuthServerUrl(), HOME_IDP_REALM, adminClient);
      OrganizationRepresentation org =
          orgsApi.createOrganization(
              new OrganizationRepresentation()
                  .name("decomposed-domain-org")
                  .domains(List.of(DECOMPOSED_DOMAIN)));
      LinkIdp link = new LinkIdp();
      link.setAlias(HOME_IDP_ALIAS);
      link.setSyncMode("IMPORT");
      given()
          .baseUri(keycloak.getAuthServerUrl())
          .basePath("realms/" + HOME_IDP_REALM + "/orgs/" + org.getId() + "/idps/link")
          .contentType("application/json")
          .auth()
          .oauth2(adminClient.tokenManager().getAccessTokenString())
          .body(toJsonString(link))
          .post()
          .then()
          .statusCode(Status.CREATED.getStatusCode());

      // Control: an unrelated domain is not routed, the stored spelling is.
      assertThat(routedToOrgIdp("someone@unrelated.example"), is(false));
      assertThat(
          "control: the stored spelling must route to the org IdP",
          routedToOrgIdp("someone@" + DECOMPOSED_DOMAIN),
          is(true));

      for (String spelling : List.of(COMPOSED_DOMAIN, PUNYCODE_DOMAIN)) {
        assertThat(
            "email at " + describe(spelling) + " must route to the org IdP",
            routedToOrgIdp("someone@" + spelling),
            is(true));
      }
    } finally {
      adminClient.realm(HOME_IDP_REALM).remove();
    }
  }

  static final String DECOMPOSED_DOMAIN = "münchen.de";
  static final String COMPOSED_DOMAIN = "münchen.de";
  static final String PUNYCODE_DOMAIN = "xn--mnchen-3ya.de";
  static final String HOME_IDP_REALM = "home-idp-unicode";
  static final String HOME_IDP_ALIAS = "org-oidc";
  static final String HOME_IDP_AUTH_URL = "https://idp.example.com/auth";
  private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*action=\"([^\"]+)\"");

  private static String describe(String domain) {
    return domain.equals(DECOMPOSED_DOMAIN)
        ? "the decomposed spelling"
        : domain.equals(COMPOSED_DOMAIN) ? "the composed spelling" : "the punycode spelling";
  }

  /**
   * Starts a browser login, submits {@code username} to the home IdP discovery form and reports
   * whether Keycloak answers with a redirect to the organization's IdP.
   */
  private boolean routedToOrgIdp(String username) throws Exception {
    HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    String realmUrl = keycloak.getAuthServerUrl() + "/realms/" + HOME_IDP_REALM;
    String authUrl =
        realmUrl
            + "/protocol/openid-connect/auth?client_id=account-console&response_type=code"
            + "&scope=openid&code_challenge_method=S256"
            + "&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
            + "&redirect_uri="
            + URLEncoder.encode(realmUrl + "/account/", StandardCharsets.UTF_8);
    HttpResponse<String> loginPage =
        client.send(
            HttpRequest.newBuilder(URI.create(authUrl)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat("login page must render", loginPage.statusCode(), is(Status.OK.getStatusCode()));
    // Keycloak marks its cookies Secure even over http, so a CookieManager would not send them
    // back.
    String cookies =
        loginPage.headers().allValues("Set-Cookie").stream()
            .map(cookie -> cookie.substring(0, cookie.indexOf(';')))
            .collect(Collectors.joining("; "));
    Matcher action = FORM_ACTION.matcher(loginPage.body());
    assertThat("login page must contain a form", action.find(), is(true));

    HttpResponse<String> submitted =
        client.send(
            HttpRequest.newBuilder(URI.create(action.group(1).replace("&amp;", "&")))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookies)
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        "username=" + URLEncoder.encode(username, StandardCharsets.UTF_8)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    String location = submitted.headers().firstValue("Location").orElse("");
    log.infof(
        "home idp discovery for '%s': status %d location '%s'",
        username, submitted.statusCode(), location);
    return submitted.statusCode() >= 300
        && submitted.statusCode() < 400
        && location.startsWith(HOME_IDP_AUTH_URL);
  }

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

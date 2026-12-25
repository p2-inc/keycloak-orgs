package io.phasetwo.service.resource;

import static io.phasetwo.service.resource.OrganizationAdminAuth.ORG_ROLE_VIEW_MEMBERS;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.LDAP_ATTRIBUTE;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.MANAGED_ORGANIZATION_IDS;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.MATCH_BY;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.ORGANIZATION_ROLES;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.PROVIDER_ID;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.sdk.Modification;
import com.unboundid.ldap.sdk.ModificationType;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.KeycloakOrgsAdminAPI;
import io.restassured.specification.RequestSpecification;
import jakarta.ws.rs.core.Response;
import java.net.InetAddress;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.representations.idm.ComponentRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.storage.UserStorageProvider;
import org.keycloak.storage.ldap.mappers.LDAPStorageMapper;
import org.testcontainers.Testcontainers;
import org.testcontainers.images.PullPolicy;

@EnabledIfSystemProperty(named = "include.integration", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LdapOrganizationMembershipTest {

  private static final String BASE_DN = "dc=example,dc=org";
  private static final String BIND_DN = "cn=directory-manager";
  private static final String BIND_PASSWORD = "test-ldap-password";
  private static final String USERNAME = "ldap-member";
  private static final String USER_PASSWORD = "test-user-password";

  private InMemoryDirectoryServer ldap;
  private KeycloakContainer keycloak;
  private Keycloak adminClient;
  private String keycloakUrl;
  private String ldapUrl;

  private String realmName;
  private RealmResource realm;
  private String usersDn;
  private String userDn;
  private String ldapProviderId;

  @BeforeAll
  void startServers() throws Exception {
    InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE_DN);
    config.addAdditionalBindCredentials(BIND_DN, BIND_PASSWORD);
    config.setGenerateOperationalAttributes(true);
    config.setListenerConfigs(
        InMemoryListenerConfig.createLDAPConfig(
            "ldap", InetAddress.getByName("127.0.0.1"), 0, null));
    ldap = new InMemoryDirectoryServer(config);
    ldap.add("dn: " + BASE_DN, "objectClass: domain", "dc: example");
    ldap.startListening();

    keycloakUrl = System.getProperty("ldap.test.keycloak-url");
    String username = System.getProperty("ldap.test.keycloak-username", "admin");
    String password = System.getProperty("ldap.test.keycloak-password", "admin");
    String ldapHost = "127.0.0.1";
    if (keycloakUrl == null) {
      Testcontainers.exposeHostPorts(ldap.getListenPort());
      keycloak =
          new KeycloakContainer(AbstractDbCompatibilityTest.KEYCLOAK_IMAGE)
              .withImagePullPolicy(PullPolicy.alwaysPull())
              .withContextPath("/auth")
              .withAccessToHost(true)
              .withProviderClassesFrom("target/classes")
              .withProviderLibsFrom(AbstractDbCompatibilityTest.getDeps());
      keycloak.start();
      keycloakUrl = keycloak.getAuthServerUrl();
      username = keycloak.getAdminUsername();
      password = keycloak.getAdminPassword();
      ldapHost = "host.testcontainers.internal";
    }

    ldapUrl = "ldap://" + ldapHost + ":" + ldap.getListenPort();
    adminClient = Keycloak.getInstance(keycloakUrl, "master", username, password, "admin-cli");
  }

  @AfterAll
  void stopServers() {
    if (adminClient != null) adminClient.close();
    if (keycloak != null) keycloak.stop();
    if (ldap != null) ldap.shutDown(true);
  }

  @BeforeEach
  void createRealm() throws Exception {
    realmName = "ldap-orgs-" + UUID.randomUUID();
    RealmRepresentation representation = new RealmRepresentation();
    representation.setRealm(realmName);
    representation.setEnabled(true);
    representation.setSslRequired("none");
    adminClient.realms().create(representation);
    realm = adminClient.realm(realmName);

    usersDn = "ou=" + realmName + "," + BASE_DN;
    userDn = "uid=" + USERNAME + "," + usersDn;
    ldap.add("dn: " + usersDn, "objectClass: organizationalUnit", "ou: " + realmName);
    ldapProviderId =
        addComponent(
            "test-ldap",
            "ldap",
            UserStorageProvider.class.getName(),
            realm.toRepresentation().getId(),
            Map.ofEntries(
                Map.entry("enabled", "true"),
                Map.entry("importEnabled", "true"),
                Map.entry("editMode", "READ_ONLY"),
                Map.entry("connectionUrl", ldapUrl),
                Map.entry("authType", "simple"),
                Map.entry("bindDn", BIND_DN),
                Map.entry("bindCredential", BIND_PASSWORD),
                Map.entry("usersDn", usersDn),
                Map.entry("usernameLDAPAttribute", "uid"),
                Map.entry("rdnLDAPAttribute", "uid"),
                Map.entry("uuidLDAPAttribute", "entryUUID"),
                Map.entry("userObjectClasses", "inetOrgPerson")));
  }

  @AfterEach
  void removeRealm() {
    if (realm != null) {
      realm.remove();
      realm = null;
    }
  }

  @Test
  void importsMultipleOrganizationsByNameAndKeepsMembershipsOnSyncByDefault() throws Exception {
    String firstOrg = createOrganization("first-org");
    String secondOrg = createOrganization("second-org");
    String thirdOrg = createOrganization("third-org");
    addMapper(Map.of(LDAP_ATTRIBUTE, "o", ORGANIZATION_ROLES, ORG_ROLE_VIEW_MEMBERS));
    addLdapUser("first-org", "second-org", "unknown-org");

    String userId = importLdapUser();
    assertMemberWithRole(firstOrg, userId);
    assertMemberWithRole(secondOrg, userId);
    assertNotMember(thirdOrg);

    replaceLdapOrganizations("third-org");
    syncLdapUsers();

    assertMemberWithRole(firstOrg, userId);
    assertMemberWithRole(secondOrg, userId);
    assertMemberWithRole(thirdOrg, userId);
  }

  @Test
  void syncsMembershipsByIdAndOnlyRevokesWithinManagedOrganizations() throws Exception {
    String firstOrg = createOrganization("first-org");
    String secondOrg = createOrganization("second-org");
    String manualOrg = createOrganization("manual-org");
    addMapper(
        Map.of(
            LDAP_ATTRIBUTE,
            "o",
            MATCH_BY,
            "id",
            MANAGED_ORGANIZATION_IDS,
            firstOrg + "," + secondOrg,
            ORGANIZATION_ROLES,
            ORG_ROLE_VIEW_MEMBERS));
    addLdapUser(firstOrg);

    String userId = importLdapUser();
    assertMemberWithRole(firstOrg, userId);
    assertNotMember(secondOrg);
    orgRequest().put(manualOrg + "/members/" + userId).then().statusCode(201);

    replaceLdapOrganizations(secondOrg);
    syncLdapUsers();
    syncLdapUsers();

    assertNotMember(firstOrg);
    assertMemberWithRole(secondOrg, userId);
    members(manualOrg).then().statusCode(200).body("id", contains(userId));

    ldap.modify(userDn, new Modification(ModificationType.DELETE, "o"));
    syncLdapUsers();

    assertMemberWithRole(secondOrg, userId);
    members(manualOrg).then().statusCode(200).body("id", contains(userId));
  }

  private void addMapper(Map<String, String> config) {
    addComponent(
        "ldap-organization-membership",
        PROVIDER_ID,
        LDAPStorageMapper.class.getName(),
        ldapProviderId,
        config);
  }

  private String addComponent(
      String name,
      String providerId,
      String providerType,
      String parentId,
      Map<String, String> values) {
    ComponentRepresentation component = new ComponentRepresentation();
    component.setName(name);
    component.setProviderId(providerId);
    component.setProviderType(providerType);
    component.setParentId(parentId);
    MultivaluedHashMap<String, String> config = new MultivaluedHashMap<>();
    values.forEach(config::putSingle);
    component.setConfig(config);
    try (Response response = realm.components().add(component)) {
      return CreatedResponseUtil.getCreatedId(response);
    }
  }

  private void addLdapUser(String... organizationValues) throws Exception {
    ldap.add(
        "dn: " + userDn,
        "objectClass: inetOrgPerson",
        "uid: " + USERNAME,
        "cn: LDAP Member",
        "sn: Member",
        "mail: ldap-member@example.org",
        "userPassword: " + USER_PASSWORD);
    replaceLdapOrganizations(organizationValues);
  }

  private void replaceLdapOrganizations(String... organizationValues) throws Exception {
    ldap.modify(userDn, new Modification(ModificationType.REPLACE, "o", organizationValues));
  }

  private String importLdapUser() {
    given()
        .baseUri(keycloakUrl)
        .basePath("realms/" + realmName + "/protocol/openid-connect")
        .contentType("application/x-www-form-urlencoded")
        .formParam("client_id", "admin-cli")
        .formParam("grant_type", "password")
        .formParam("username", USERNAME)
        .formParam("password", USER_PASSWORD)
        .post("token")
        .then()
        .statusCode(200);

    var users = realm.users().searchByUsername(USERNAME, true);
    assertEquals(1, users.size());
    assertEquals(ldapProviderId, users.getFirst().getFederationLink());
    return users.getFirst().getId();
  }

  private void syncLdapUsers() {
    given()
        .baseUri(keycloakUrl)
        .basePath("admin/realms/" + realmName + "/user-storage/" + ldapProviderId)
        .auth()
        .oauth2(adminClient.tokenManager().getAccessTokenString())
        .queryParam("action", "triggerFullSync")
        .post("sync")
        .then()
        .statusCode(200)
        .body("updated", equalTo(1))
        .body("failed", equalTo(0));
  }

  private String createOrganization(String name) throws Exception {
    return new KeycloakOrgsAdminAPI(keycloakUrl, realmName, adminClient)
        .createOrganization(new OrganizationRepresentation().name(name))
        .getId();
  }

  private RequestSpecification orgRequest() {
    return given()
        .baseUri(keycloakUrl)
        .basePath("realms/" + realmName + "/orgs")
        .auth()
        .oauth2(adminClient.tokenManager().getAccessTokenString());
  }

  private io.restassured.response.Response members(String orgId) {
    return orgRequest()
        .queryParam("search", USERNAME)
        .queryParam("includeOrgs", true)
        .get(orgId + "/members");
  }

  private void assertMemberWithRole(String orgId, String userId) {
    members(orgId)
        .then()
        .statusCode(200)
        .body("id", contains(userId))
        .body("[0].organizations['" + orgId + "'].name", hasItem(ORG_ROLE_VIEW_MEMBERS));
  }

  private void assertNotMember(String orgId) {
    members(orgId).then().statusCode(200).body("id", empty());
  }
}

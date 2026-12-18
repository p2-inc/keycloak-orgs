package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.phasetwo.service.Orgs.ORG_CONFIG_VALIDATE_IDP_KEY;
import static io.phasetwo.service.Orgs.ORG_VALIDATION_PENDING_CONFIG_KEY;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.restassured.response.Response;
import jakarta.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;

/**
 * With IdP validation turned on, an IdP created through the organization API is stored as pending
 * validation. Only a validation login (ValidateIdpAuthenticator) may clear that flag: a delegated
 * organization admin must not be able to clear it by updating the IdP.
 * https://github.com/p2-inc/keycloak-orgs/issues/549
 */
@JBossLog
public class OrgAdminIdpValidationPendingTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";

  private String originalValidateIdp;

  @BeforeEach
  void enableIdpValidation() {
    RealmRepresentation realmRep = keycloak.realm(REALM).toRepresentation();
    originalValidateIdp = realmRep.getAttributes().get(ORG_CONFIG_VALIDATE_IDP_KEY);
    setValidateIdp("true");
  }

  @AfterEach
  void restoreIdpValidation() {
    setValidateIdp(originalValidateIdp == null ? "false" : originalValidateIdp);
  }

  private void setValidateIdp(String value) {
    RealmRepresentation realmRep = keycloak.realm(REALM).toRepresentation();
    realmRep.getAttributes().put(ORG_CONFIG_VALIDATE_IDP_KEY, value);
    keycloak.realm(REALM).update(realmRep);
  }

  private Keycloak makeOrgAdmin(OrganizationRepresentation org, String username, String[] userIdOut)
      throws JsonProcessingException {
    String userId = createUserWithCredentials(keycloak, REALM, username, "pass").getId();
    userIdOut[0] = userId;
    Response response = putRequest("foo", org.getId(), "members", userId);
    assertThat(response.getStatusCode(), is(Status.CREATED.getStatusCode()));
    for (String role : OrganizationAdminAuth.DEFAULT_ORG_ROLES) {
      grantUserRole(org.getId(), role, userId);
    }
    return getKeycloak(REALM, ADMIN_CLI, username, "pass");
  }

  private Map<String, Object> oidcConfig() {
    Map<String, Object> config = new HashMap<>();
    config.put("useJwksUrl", "true");
    config.put("syncMode", "IMPORT");
    config.put("authorizationUrl", "https://foo.example/auth");
    config.put("tokenUrl", "https://foo.example/token");
    config.put("clientAuthMethod", "client_secret_post");
    config.put("clientId", "aabbcc");
    config.put("clientSecret", "112233");
    return config;
  }

  private io.phasetwo.client.openapi.model.IdentityProviderRepresentation oidcIdp(
      String alias, Map<String, Object> config) {
    io.phasetwo.client.openapi.model.IdentityProviderRepresentation idp =
        new io.phasetwo.client.openapi.model.IdentityProviderRepresentation();
    idp.setAlias(alias);
    idp.setProviderId("oidc");
    idp.setEnabled(true);
    idp.setConfig(config);
    return idp;
  }

  private IdentityProviderRepresentation rawIdp(String alias) {
    return keycloak.realm(REALM).identityProviders().get(alias).toRepresentation();
  }

  private void cleanup(String alias, String userId, String orgId) {
    try {
      keycloak.realm(REALM).identityProviders().get(alias).remove();
    } catch (Exception ignore) {
    }
    if (userId != null) deleteUser(keycloak, REALM, userId);
    deleteOrganization(orgId);
  }

  private void assertOrgAdminUpdateKeepsPendingFlag(String name, Map<String, Object> updateConfig)
      throws IOException {
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name(name).domains(List.of(name + ".example")));
    String[] userId = new String[1];
    String alias = name + "-idp";
    try {
      Keycloak orgAdmin = makeOrgAdmin(org, name + "-admin", userId);
      String idpPath = String.join("/", org.getId(), "idps");

      Response create = postRequest(orgAdmin, oidcIdp(alias, oidcConfig()), idpPath);
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));
      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), is("true"));

      Response update = putRequest(orgAdmin, oidcIdp(alias, updateConfig), idpPath + "/" + alias);
      assertThat(update.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));

      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), is("true"));
    } finally {
      cleanup(alias, userId[0], org.getId());
    }
  }

  @Test
  void orgAdminUpdateWithoutPendingKeyKeepsIdpPending() throws IOException {
    assertOrgAdminUpdateKeepsPendingFlag("vp-omit", oidcConfig());
  }

  @Test
  void orgAdminUpdateSettingPendingFalseKeepsIdpPending() throws IOException {
    Map<String, Object> config = oidcConfig();
    config.put(ORG_VALIDATION_PENDING_CONFIG_KEY, "false");
    assertOrgAdminUpdateKeepsPendingFlag("vp-false", config);
  }

  @Test
  void orgAdminUpdateCannotMarkValidatedIdpAsPending() throws IOException {
    // the flag is server-controlled in both directions: an org admin can't set it either
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("vp-set").domains(List.of("vp-set.example")));
    String[] userId = new String[1];
    String alias = "vp-set-idp";
    try {
      Keycloak orgAdmin = makeOrgAdmin(org, "vp-set-admin", userId);
      String idpPath = String.join("/", org.getId(), "idps");

      setValidateIdp("false");
      Response create = postRequest(orgAdmin, oidcIdp(alias, oidcConfig()), idpPath);
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));
      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), nullValue());

      Map<String, Object> config = oidcConfig();
      config.put(ORG_VALIDATION_PENDING_CONFIG_KEY, "true");
      Response update = putRequest(orgAdmin, oidcIdp(alias, config), idpPath + "/" + alias);
      assertThat(update.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));

      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), nullValue());
    } finally {
      cleanup(alias, userId[0], org.getId());
    }
  }

  @Test
  void realmAdminUpdateCanClearPendingFlag() throws IOException {
    // a full realm admin (manage-organizations) keeps control of the flag
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("vp-ra").domains(List.of("vp-ra.example")));
    String alias = "vp-ra-idp";
    try {
      String idpPath = String.join("/", org.getId(), "idps");
      Response create = postRequest(oidcIdp(alias, oidcConfig()), idpPath);
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));
      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), is("true"));

      Response update = putRequest(oidcIdp(alias, oidcConfig()), idpPath, alias);
      assertThat(update.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));

      assertThat(rawIdp(alias).getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY), nullValue());
    } finally {
      cleanup(alias, null, org.getId());
    }
  }
}

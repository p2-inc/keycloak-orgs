package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.phasetwo.service.Orgs.ORG_AUTH_FLOW_ALIAS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.google.common.collect.ImmutableMap;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.restassured.response.Response;
import jakarta.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;

/**
 * A delegated organization admin (org-scoped {@code manage-identity-providers}, no realm
 * manage-organizations) must not be able to choose an identity provider's broker login flows when
 * creating it through the organization API.
 */
@JBossLog
public class OrgAdminIdpBrokerFlowCreateTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";
  private static final String FIRST_BROKER_LOGIN_FLOW_ID = "firstBrokerLoginFlowId";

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

  private io.phasetwo.client.openapi.model.IdentityProviderRepresentation oidcIdp(String alias) {
    io.phasetwo.client.openapi.model.IdentityProviderRepresentation idp =
        new io.phasetwo.client.openapi.model.IdentityProviderRepresentation();
    idp.setAlias(alias);
    idp.setProviderId("oidc");
    idp.setEnabled(true);
    idp.setConfig(
        new HashMap<String, Object>(
            new ImmutableMap.Builder<String, Object>()
                .put("useJwksUrl", "true")
                .put("syncMode", "IMPORT")
                .put("authorizationUrl", "https://foo.example/auth")
                .put("tokenUrl", "https://foo.example/token")
                .put("clientAuthMethod", "client_secret_post")
                .put("clientId", "aabbcc")
                .put("clientSecret", "112233")
                .build()));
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

  /** Review finding #1: the post-broker flow supplied in the create request is kept. */
  @Test
  void orgAdminCannotChoosePostBrokerFlowOnCreate() throws IOException {
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("pbf-org").domains(List.of("pbf.example")));
    String[] userId = new String[1];
    String alias = "pbf-idp";
    try {
      Keycloak orgAdmin = makeOrgAdmin(org, "pbf-admin", userId);

      var createRep = oidcIdp(alias);
      // "browser" exists in every realm, so Keycloak accepts it; it is not the org flow
      createRep.setPostBrokerLoginFlowAlias("browser");
      Response create = postRequest(orgAdmin, createRep, String.join("/", org.getId(), "idps"));
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));

      // the org post-broker flow (membership / IdP validation) must still be in place
      assertThat(rawIdp(alias).getPostBrokerLoginFlowAlias(), is(ORG_AUTH_FLOW_ALIAS));
    } finally {
      cleanup(alias, userId[0], org.getId());
    }
  }

  /** Review finding #1, blank variant: an empty alias removes the post-broker flow entirely. */
  @Test
  void orgAdminCannotRemovePostBrokerFlowOnCreate() throws IOException {
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("pbf2-org").domains(List.of("pbf2.example")));
    String[] userId = new String[1];
    String alias = "pbf2-idp";
    try {
      Keycloak orgAdmin = makeOrgAdmin(org, "pbf2-admin", userId);

      var createRep = oidcIdp(alias);
      createRep.setPostBrokerLoginFlowAlias("");
      Response create = postRequest(orgAdmin, createRep, String.join("/", org.getId(), "idps"));
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));

      assertThat(rawIdp(alias).getPostBrokerLoginFlowAlias(), is(ORG_AUTH_FLOW_ALIAS));
    } finally {
      cleanup(alias, userId[0], org.getId());
    }
  }

  /**
   * Review finding #3: when the realm has no default first-broker flow, the delegated admin's
   * first-broker flow is kept as sent.
   */
  @Test
  void orgAdminCannotChooseFirstBrokerFlowWhenRealmHasNoDefault() throws IOException {
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("fbf-org").domains(List.of("fbf.example")));
    String[] userId = new String[1];
    String alias = "fbf-idp";
    RealmRepresentation realmRep = keycloak.realm(REALM).toRepresentation();
    String originalFirstBrokerFlow = realmRep.getFirstBrokerLoginFlow();
    try {
      Keycloak orgAdmin = makeOrgAdmin(org, "fbf-admin", userId);

      // Leave the realm without a resolvable default first-broker flow. The admin API cannot set it
      // to null (JPA RealmAdapter.setFirstBrokerLoginFlow NPEs), so point the stored flow id at a
      // flow that doesn't exist: RealmModel.getFirstBrokerLoginFlow() then returns null.
      RealmRepresentation update = new RealmRepresentation();
      update.setAttributes(new HashMap<>(realmRep.getAttributes()));
      update.getAttributes().put(FIRST_BROKER_LOGIN_FLOW_ID, "does-not-exist");
      keycloak.realm(REALM).update(update);
      assertThat(keycloak.realm(REALM).toRepresentation().getFirstBrokerLoginFlow(), nullValue());

      var createRep = oidcIdp(alias);
      createRep.setFirstBrokerLoginFlowAlias("browser");
      Response create = postRequest(orgAdmin, createRep, String.join("/", org.getId(), "idps"));
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));

      assertThat(rawIdp(alias).getFirstBrokerLoginFlowAlias(), not(is("browser")));
    } finally {
      RealmRepresentation restore = new RealmRepresentation();
      restore.setFirstBrokerLoginFlow(originalFirstBrokerFlow);
      keycloak.realm(REALM).update(restore);
      cleanup(alias, userId[0], org.getId());
    }
  }
}

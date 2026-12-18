package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.phasetwo.service.Orgs.ORG_AUTH_FLOW_ALIAS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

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

/**
 * A delegated organization admin (holding only the org-scoped {@code manage-identity-providers}
 * role) must not be able to repoint an identity provider's broker login flows when updating it.
 * Changing them would drop the organization post-broker login flow (which enforces org membership
 * and IdP validation) or point first-broker login at an arbitrary realm flow. The persisted flows
 * are kept for a delegated admin; a full realm admin (manage-organizations) may still change them.
 */
@JBossLog
public class OrgAdminIdpBrokerFlowTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";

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

  private ImmutableMap.Builder<String, Object> baseOidcConfig() {
    return new ImmutableMap.Builder<String, Object>()
        .put("useJwksUrl", "true")
        .put("syncMode", "IMPORT")
        .put("authorizationUrl", "https://foo.example/auth")
        .put("tokenUrl", "https://foo.example/token")
        .put("clientAuthMethod", "client_secret_post")
        .put("clientId", "aabbcc")
        .put("clientSecret", "112233");
  }

  private io.phasetwo.client.openapi.model.IdentityProviderRepresentation oidcIdp(String alias) {
    io.phasetwo.client.openapi.model.IdentityProviderRepresentation idp =
        new io.phasetwo.client.openapi.model.IdentityProviderRepresentation();
    idp.setAlias(alias);
    idp.setProviderId("oidc");
    idp.setEnabled(true);
    idp.setConfig(baseOidcConfig().build());
    return idp;
  }

  private IdentityProviderRepresentation rawIdp(String alias) {
    return keycloak.realm(REALM).identityProviders().get(alias).toRepresentation();
  }

  private io.phasetwo.client.openapi.model.IdentityProviderRepresentation toOpenApi(
      IdentityProviderRepresentation raw) {
    io.phasetwo.client.openapi.model.IdentityProviderRepresentation rep =
        new io.phasetwo.client.openapi.model.IdentityProviderRepresentation();
    rep.setAlias(raw.getAlias());
    rep.setProviderId(raw.getProviderId());
    rep.setEnabled(raw.isEnabled());
    rep.setFirstBrokerLoginFlowAlias(raw.getFirstBrokerLoginFlowAlias());
    rep.setPostBrokerLoginFlowAlias(raw.getPostBrokerLoginFlowAlias());
    rep.setConfig(new HashMap<String, Object>(raw.getConfig()));
    return rep;
  }

  @Test
  void orgAdminCannotRepointBrokerLoginFlows() throws IOException {
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("bfg-org").domains(List.of("bfg.example")));
    String[] userId = new String[1];
    Keycloak orgAdmin = makeOrgAdmin(org, "bfg-admin", userId);
    String alias = "bfg-idp";
    try {
      // the delegated org admin also attempts to choose a custom first-broker flow on create
      var createRep = oidcIdp(alias);
      createRep.setFirstBrokerLoginFlowAlias("browser");
      Response create = postRequest(orgAdmin, createRep, String.join("/", org.getId(), "idps"));
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));

      // the org API pins the post-broker flow to the org flow and first-broker to the realm default
      IdentityProviderRepresentation created = rawIdp(alias);
      assertThat(created.getPostBrokerLoginFlowAlias(), is(ORG_AUTH_FLOW_ALIAS));
      assertThat(created.getFirstBrokerLoginFlowAlias(), not(is("browser")));
      String originalFirst = created.getFirstBrokerLoginFlowAlias();

      // the delegated org admin tries to drop the post-broker flow and repoint first-broker login
      created.setPostBrokerLoginFlowAlias("");
      created.setFirstBrokerLoginFlowAlias("browser");
      Response update =
          putRequest(orgAdmin, toOpenApi(created), String.join("/", org.getId(), "idps", alias));
      assertThat(update.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));

      // the persisted flows must be unchanged
      IdentityProviderRepresentation after = rawIdp(alias);
      assertThat(after.getPostBrokerLoginFlowAlias(), is(ORG_AUTH_FLOW_ALIAS));
      assertThat(after.getFirstBrokerLoginFlowAlias(), is(originalFirst));
      assertThat(after.getFirstBrokerLoginFlowAlias(), not(is("browser")));
    } finally {
      try {
        keycloak.realm(REALM).identityProviders().get(alias).remove();
      } catch (Exception ignore) {
      }
      deleteUser(keycloak, REALM, userId[0]);
      deleteOrganization(org.getId());
    }
  }

  @Test
  void realmAdminCanRepointBrokerLoginFlows() throws IOException {
    // Backward compatibility: a full realm admin (manage-organizations) is unaffected.
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation()
                .name("bfg-admin-org")
                .domains(List.of("bfgadmin.example")));
    String alias = "bfg-admin-idp";
    try {
      Response create = postRequest(oidcIdp(alias), String.join("/", org.getId(), "idps"));
      assertThat(create.getStatusCode(), is(Status.CREATED.getStatusCode()));

      IdentityProviderRepresentation created = rawIdp(alias);
      assertThat(created.getPostBrokerLoginFlowAlias(), is(ORG_AUTH_FLOW_ALIAS));

      created.setPostBrokerLoginFlowAlias("");
      Response update =
          putRequest(toOpenApi(created), String.join("/", org.getId(), "idps", alias));
      assertThat(update.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));

      // the realm admin's change takes effect: the org post-broker flow is no longer pinned
      assertThat(rawIdp(alias).getPostBrokerLoginFlowAlias(), not(is(ORG_AUTH_FLOW_ALIAS)));
    } finally {
      try {
        keycloak.realm(REALM).identityProviders().get(alias).remove();
      } catch (Exception ignore) {
      }
      deleteOrganization(org.getId());
    }
  }
}

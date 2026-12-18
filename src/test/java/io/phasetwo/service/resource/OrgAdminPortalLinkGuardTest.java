package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.restassured.http.Header;
import io.restassured.response.Response;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;

/**
 * A delegated organization admin (org-scoped manage roles, without realm {@code
 * manage-organizations}) must not be able to mint a {@code portal-link} login session for an
 * arbitrary user. Membership plus the default org roles are not a sufficient guard, because an org
 * admin can force-add any realm user as a member and self-grant those roles; opening the returned
 * link is then a browser session as that user (account takeover). The target must instead be the
 * organization's own admin service user or a user with a verified email on a verified org domain.
 */
@JBossLog
public class OrgAdminPortalLinkGuardTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";

  private Keycloak makeOrgAdmin(OrganizationRepresentation org, String username, String[] idOut)
      throws JsonProcessingException {
    String userId = createUserWithCredentials(keycloak, REALM, username, "pass").getId();
    idOut[0] = userId;
    assertThat(
        putRequest("foo", org.getId(), "members", userId).getStatusCode(),
        is(Status.CREATED.getStatusCode()));
    for (String role : OrganizationAdminAuth.DEFAULT_ORG_ROLES) {
      grantUserRole(org.getId(), role, userId);
    }
    return getKeycloak(REALM, ADMIN_CLI, username, "pass");
  }

  private void createWizardClient() {
    ClientRepresentation wizard = new ClientRepresentation();
    wizard.setName("idp-wizard");
    wizard.setId("idp-wizard");
    keycloak.realm(REALM).clients().create(wizard);
  }

  private Response portalLinkAs(Keycloak client, String orgId, String userId) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + REALM + "/orgs/" + orgId + "/portal-link")
        .header(new Header("content-type", MediaType.APPLICATION_FORM_URLENCODED))
        .auth()
        .oauth2(client.tokenManager().getAccessTokenString())
        .formParam("userId", userId)
        .when()
        .post()
        .andReturn();
  }

  @Test
  void orgAdminCannotMintPortalLinkForArbitraryUser() throws IOException {
    createWizardClient();
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("pl-guard").domains(List.of("pl-guard.example")));
    String[] adminId = new String[1];
    Keycloak orgAdmin = makeOrgAdmin(org, "pl-admin", adminId);
    // an unrelated realm user with no tie to the org
    String victimId = createUserWithCredentials(keycloak, REALM, "pl-victim", "pass").getId();
    try {
      // the victim is made a member with all default roles (as an attacker org admin could)
      assertThat(
          putRequest("foo", org.getId(), "members", victimId).getStatusCode(),
          is(Status.CREATED.getStatusCode()));
      for (String role : OrganizationAdminAuth.DEFAULT_ORG_ROLES) {
        grantUserRole(org.getId(), role, victimId);
      }

      // the delegated org admin may not mint a login link as the victim
      Response asOrgAdmin = portalLinkAs(orgAdmin, org.getId(), victimId);
      assertThat(asOrgAdmin.getStatusCode(), is(Status.FORBIDDEN.getStatusCode()));

      // a realm admin (manage-organizations) is unrestricted and still gets the link
      Response asRealmAdmin = portalLinkAs(keycloak, org.getId(), victimId);
      assertThat(asRealmAdmin.getStatusCode(), is(Status.OK.getStatusCode()));
    } finally {
      deleteUser(keycloak, REALM, victimId);
      deleteUser(keycloak, REALM, adminId[0]);
      deleteOrganization(org.getId());
    }
  }

  private Response portalLinkWithBaseUri(Keycloak client, String orgId, String baseUri) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + REALM + "/orgs/" + orgId + "/portal-link")
        .header(new Header("content-type", MediaType.APPLICATION_FORM_URLENCODED))
        .auth()
        .oauth2(client.tokenManager().getAccessTokenString())
        .formParam("baseUri", baseUri)
        .when()
        .post()
        .andReturn();
  }

  @Test
  void orgAdminCannotRedirectPortalLinkOffOrigin() throws IOException {
    // The baseUri is reflected into the post-auth redirect in the action token. A delegated org
    // admin must not aim it at an off-origin URL; a realm admin is unrestricted. The target is the
    // org's own admin service user (empty userId), which passes the target guard, so the baseUri is
    // what decides the outcome.
    createWizardClient();
    OrganizationRepresentation org =
        createOrganization(
            new OrganizationRepresentation().name("pl-redir").domains(List.of("pl-redir.example")));
    String[] adminId = new String[1];
    Keycloak orgAdmin = makeOrgAdmin(org, "pl-redir-admin", adminId);
    try {
      Response evil =
          portalLinkWithBaseUri(orgAdmin, org.getId(), "https://evil-redirect.example/pwn");
      assertThat(evil.getStatusCode(), is(Status.BAD_REQUEST.getStatusCode()));

      // a same-origin baseUri is accepted
      Response sameOrigin = portalLinkWithBaseUri(orgAdmin, org.getId(), getAuthUrl());
      assertThat(sameOrigin.getStatusCode(), is(Status.OK.getStatusCode()));

      // a realm admin (manage-organizations) is unrestricted
      Response asRealmAdmin =
          portalLinkWithBaseUri(keycloak, org.getId(), "https://evil-redirect.example/pwn");
      assertThat(asRealmAdmin.getStatusCode(), is(Status.OK.getStatusCode()));
    } finally {
      deleteUser(keycloak, REALM, adminId[0]);
      deleteOrganization(org.getId());
    }
  }
}

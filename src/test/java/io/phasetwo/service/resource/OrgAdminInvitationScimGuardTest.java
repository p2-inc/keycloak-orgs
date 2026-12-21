package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.phasetwo.service.representation.JwtScimAuth;
import io.phasetwo.service.representation.OrganizationScimRepresentation;
import io.phasetwo.service.representation.OrganizationsConfig;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * Regression tests for the Medium-severity invitation and SCIM hardening: resend-email requires
 * manage (#11); a delegated admin cannot forge the invitation inviter (#12); a user cannot read
 * another user's invitations by id (#13); and a delegated admin cannot store an internal SCIM
 * external JWKS URL (#14).
 */
@JBossLog
public class OrgAdminInvitationScimGuardTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";

  private final List<String> createdUserIds = new ArrayList<>();

  @AfterEach
  void cleanup() throws IOException {
    for (String userId : createdUserIds) {
      try {
        deleteUser(keycloak, REALM, userId);
      } catch (Exception e) {
        log.warnf("could not clean up user %s: %s", userId, e.getMessage());
      }
    }
    createdUserIds.clear();
  }

  private String newOrg(String slug) throws IOException {
    return createOrganization(
            new OrganizationRepresentation()
                .name("med-" + slug)
                .domains(List.of(slug + ".example")))
        .getId();
  }

  private UserRepresentation addMember(String orgId, String username, String... roles)
      throws IOException {
    UserRepresentation user = createUserWithCredentials(keycloak, REALM, username, "pass");
    createdUserIds.add(user.getId());
    putRequest("foo", orgId, "members", user.getId());
    for (String role : roles) {
      grantUserRole(orgId, role, user.getId());
    }
    return user;
  }

  private Keycloak kc(String username) {
    return getKeycloak(REALM, ADMIN_CLI, username, "pass");
  }

  // #11 ---------------------------------------------------------------------
  @Test
  void viewOnlyMemberCannotResendInvitation() throws IOException {
    String orgId = newOrg("resend");
    var created =
        postRequest(Map.of("email", "invitee@resend.example"), "%s/invitations".formatted(orgId));
    assertThat(created.getStatusCode(), is(Response.Status.CREATED.getStatusCode()));
    String location = created.getHeader("Location");
    String invId = location.substring(location.lastIndexOf('/') + 1);

    addMember(orgId, "resend-viewer", OrganizationAdminAuth.ORG_ROLE_VIEW_INVITATIONS);
    Keycloak viewer = kc("resend-viewer");

    var resend = putRequest(viewer, "", "%s/invitations/%s/resend-email".formatted(orgId, invId));
    assertThat(resend.getStatusCode(), is(Response.Status.UNAUTHORIZED.getStatusCode()));

    deleteOrganization(orgId);
  }

  // #12 ---------------------------------------------------------------------
  @Test
  void delegatedAdminCannotSpoofInviter() throws IOException {
    String orgId = newOrg("spoof");
    UserRepresentation admin =
        addMember(
            orgId,
            "spoof-admin",
            OrganizationAdminAuth.ORG_ROLE_VIEW_INVITATIONS,
            OrganizationAdminAuth.ORG_ROLE_MANAGE_INVITATIONS);
    Keycloak orgAdmin = kc("spoof-admin");
    UserRepresentation victim = addMember(orgId, "spoof-victim");

    var created =
        postRequest(
            orgAdmin,
            Map.of("email", "target@spoof.example", "inviterId", victim.getId()),
            "%s/invitations".formatted(orgId));
    assertThat(created.getStatusCode(), is(Response.Status.CREATED.getStatusCode()));
    String location = created.getHeader("Location");
    String invId = location.substring(location.lastIndexOf('/') + 1);

    var read = getRequest(orgAdmin, "%s/invitations/%s".formatted(orgId, invId));
    String storedInviter = read.jsonPath().getString("inviterId");
    assertThat(storedInviter, is(admin.getId()));
    assertThat(storedInviter, is(not(victim.getId())));

    deleteOrganization(orgId);
  }

  // #13 ---------------------------------------------------------------------
  @Test
  void userCannotReadAnotherUsersInvitations() throws IOException {
    String victimOrg = newOrg("idor-victim");
    UserRepresentation victim = addMember(victimOrg, "idor-victim");
    var inv =
        postRequest(
            Map.of("email", "idor-victim@idor-victim.example"),
            "%s/invitations".formatted(victimOrg));
    assertThat(inv.getStatusCode(), is(Response.Status.CREATED.getStatusCode()));

    // An unrelated member with no view over the victim org, and not the victim.
    String attackerOrg = newOrg("idor-attacker");
    addMember(attackerOrg, "idor-attacker");
    Keycloak attacker = kc("idor-attacker");
    var cross = getRequestFromRoot(attacker, "users", victim.getId(), "invitations");
    assertThat(cross.getStatusCode(), is(Response.Status.UNAUTHORIZED.getStatusCode()));

    // The victim may read their own invitations.
    Keycloak victimKc = kc("idor-victim");
    var self = getRequestFromRoot(victimKc, "users", victim.getId(), "invitations");
    assertThat(self.getStatusCode(), is(Response.Status.OK.getStatusCode()));

    deleteOrganization(victimOrg);
    deleteOrganization(attackerOrg);
  }

  // #13 regression guard: a realm admin holding only manage-organizations (not view-organizations)
  // must still read any user's invitations. manage- and view-organizations are independent
  // composites of realm-admin, so dropping the manage path would lock such an admin out.
  @Test
  void manageOrgsAdminCanReadAnotherUsersInvitations() throws IOException {
    String victimOrg = newOrg("manageread");
    UserRepresentation victim = addMember(victimOrg, "manageread-victim");
    var inv =
        postRequest(
            Map.of("email", "manageread-victim@manageread.example"),
            "%s/invitations".formatted(victimOrg));
    assertThat(inv.getStatusCode(), is(Response.Status.CREATED.getStatusCode()));

    // A realm admin with manage-organizations only -- NOT view-organizations, NOT the victim.
    UserRepresentation admin =
        createUserWithCredentials(keycloak, REALM, "manageread-admin", "pass");
    createdUserIds.add(admin.getId());
    // master realm's org admin roles live on its master-realm admin client
    String rmId = keycloak.realm(REALM).clients().findByClientId("master-realm").get(0).getId();
    var manageRole =
        keycloak
            .realm(REALM)
            .clients()
            .get(rmId)
            .roles()
            .get(OrganizationAdminAuth.ROLE_MANAGE_ORGANIZATION)
            .toRepresentation();
    keycloak
        .realm(REALM)
        .users()
        .get(admin.getId())
        .roles()
        .clientLevel(rmId)
        .add(List.of(manageRole));
    Keycloak adminKc = kc("manageread-admin");

    var read = getRequestFromRoot(adminKc, "users", victim.getId(), "invitations");
    assertThat(read.getStatusCode(), is(Response.Status.OK.getStatusCode()));

    deleteOrganization(victimOrg);
  }

  // #14 ---------------------------------------------------------------------
  @Test
  void delegatedAdminCannotSetInternalScimJwks() throws IOException {
    OrganizationsConfig scimOn = new OrganizationsConfig();
    scimOn.setScimEnabled(true);
    assertThat(
        putRequest(scimOn, "config").getStatusCode(), is(Response.Status.OK.getStatusCode()));
    try {
      String orgId = newOrg("scim");
      addMember(
          orgId,
          "scim-admin",
          OrganizationAdminAuth.ORG_ROLE_VIEW_IDENTITY_PROVIDERS,
          OrganizationAdminAuth.ORG_ROLE_MANAGE_IDENTITY_PROVIDERS);
      Keycloak orgAdmin = kc("scim-admin");

      OrganizationScimRepresentation rep = new OrganizationScimRepresentation();
      rep.setEnabled(true);
      JwtScimAuth jwt = new JwtScimAuth();
      jwt.setIssuer("https://issuer.example.com");
      jwt.setAudience("aud");
      jwt.setJwksUri("http://169.254.169.254/latest/meta-data/");
      rep.setAuth(jwt);

      var resp = postRequest(orgAdmin, rep, "%s/scim".formatted(orgId));
      assertThat(resp.getStatusCode(), is(Response.Status.FORBIDDEN.getStatusCode()));

      deleteOrganization(orgId);
    } finally {
      putRequest(new OrganizationsConfig(), "config");
    }
  }
}

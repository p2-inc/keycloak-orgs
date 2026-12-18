package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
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
 * Regression tests for the SSRF / authorization hardening on the organization-scoped identity
 * provider endpoints. A delegated org admin (holder of the org-scoped IdP roles, not {@code
 * manage-organizations}) must not be able to make the server open a connection to an internal host
 * through {@code import-config} or {@code test-ldap-connection}, and {@code test-ldap-connection}
 * must require manage, not merely view.
 */
@JBossLog
public class OrgAdminIdpSsrfGuardTest extends AbstractOrganizationTest {

  private static final String ADMIN_CLI = "admin-cli";
  private static final String INTERNAL_HTTP = "http://127.0.0.1:1234/metadata";
  private static final String INTERNAL_LDAP = "ldap://127.0.0.1:1";

  private final List<String> createdUserIds = new ArrayList<>();

  @AfterEach
  void cleanup() {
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
    OrganizationRepresentation rep =
        new OrganizationRepresentation()
            .name("idp-ssrf-" + slug)
            .domains(List.of(slug + ".example"));
    return createOrganization(rep).getId();
  }

  private Keycloak member(String orgId, String username, String... roles) throws IOException {
    UserRepresentation user = createUserWithCredentials(keycloak, REALM, username, "pass");
    createdUserIds.add(user.getId());
    putRequest("foo", orgId, "members", user.getId());
    for (String role : roles) {
      grantUserRole(orgId, role, user.getId());
    }
    return getKeycloak(REALM, ADMIN_CLI, username, "pass");
  }

  @Test
  void delegatedAdminCannotImportConfigFromInternalUrl() throws IOException {
    String orgId = newOrg("import");
    Keycloak orgAdmin =
        member(
            orgId,
            "ssrf-import-admin",
            OrganizationAdminAuth.ORG_ROLE_VIEW_IDENTITY_PROVIDERS,
            OrganizationAdminAuth.ORG_ROLE_MANAGE_IDENTITY_PROVIDERS);

    var resp =
        postRequest(
            orgAdmin,
            Map.of("fromUrl", INTERNAL_HTTP, "providerId", "oidc"),
            "%s/idps/import-config".formatted(orgId));
    assertThat(resp.getStatusCode(), is(Response.Status.FORBIDDEN.getStatusCode()));

    deleteOrganization(orgId);
  }

  @Test
  void delegatedAdminCannotTestLdapToInternalUrl() throws IOException {
    String orgId = newOrg("ldap");
    Keycloak orgAdmin =
        member(
            orgId,
            "ssrf-ldap-admin",
            OrganizationAdminAuth.ORG_ROLE_VIEW_IDENTITY_PROVIDERS,
            OrganizationAdminAuth.ORG_ROLE_MANAGE_IDENTITY_PROVIDERS);

    var resp =
        postRequest(
            orgAdmin,
            Map.of("action", "testConnection", "connectionUrl", INTERNAL_LDAP),
            "%s/idps/test-ldap-connection".formatted(orgId));
    assertThat(resp.getStatusCode(), is(Response.Status.FORBIDDEN.getStatusCode()));

    deleteOrganization(orgId);
  }

  @Test
  void viewOnlyMemberCannotTestLdap() throws IOException {
    String orgId = newOrg("view");
    Keycloak viewer =
        member(orgId, "ssrf-ldap-viewer", OrganizationAdminAuth.ORG_ROLE_VIEW_IDENTITY_PROVIDERS);

    var resp =
        postRequest(
            viewer,
            Map.of("action", "testConnection", "connectionUrl", INTERNAL_LDAP),
            "%s/idps/test-ldap-connection".formatted(orgId));
    assertThat(resp.getStatusCode(), is(Response.Status.UNAUTHORIZED.getStatusCode()));

    deleteOrganization(orgId);
  }
}

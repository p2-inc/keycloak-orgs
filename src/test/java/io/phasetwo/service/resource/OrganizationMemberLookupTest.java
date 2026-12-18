package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUser;
import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.phasetwo.service.Helpers.objectMapper;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ORG_ROLE_VIEW_MEMBERS;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ORG_ROLE_VIEW_ORGANIZATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.restassured.response.Response;
import jakarta.ws.rs.core.Response.Status;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;

class OrganizationMemberLookupTest extends AbstractOrganizationTest {

  @Test
  void memberDetailsUseListPermissionsAndStayWithinTheRequestedOrganization() throws IOException {
    String firstOrg =
        createOrganization(new OrganizationRepresentation().name("lookup-first-org")).getId();
    String secondOrg =
        createOrganization(new OrganizationRepresentation().name("lookup-second-org")).getId();
    String viewerId = createUserWithCredentials(keycloak, REALM, "lookup-viewer", "pass").getId();
    String sharedMemberId = createUser(keycloak, REALM, "lookup-shared-member").getId();
    String otherMemberId = createUser(keycloak, REALM, "lookup-other-member").getId();

    try (Keycloak viewer = getKeycloak(REALM, ADMIN_CLI, "lookup-viewer", "pass")) {
      addMember(firstOrg, viewerId);
      addMember(secondOrg, viewerId);
      addMember(firstOrg, sharedMemberId);
      addMember(secondOrg, sharedMemberId);
      addMember(secondOrg, otherMemberId);
      grantUserRole(firstOrg, ORG_ROLE_VIEW_ORGANIZATION, viewerId);
      grantUserRole(firstOrg, ORG_ROLE_VIEW_MEMBERS, viewerId);
      grantUserRole(secondOrg, ORG_ROLE_VIEW_ORGANIZATION, viewerId);
      grantUserRole(firstOrg, ORG_ROLE_VIEW_ORGANIZATION, sharedMemberId);
      grantUserRole(secondOrg, ORG_ROLE_VIEW_MEMBERS, sharedMemberId);

      Response lookup = getRequest(viewer, "orgs", firstOrg, "members", sharedMemberId, "user");
      assertEquals(Status.OK.getStatusCode(), lookup.statusCode());
      JsonNode brief = objectMapper().readTree(lookup.asString());
      assertEquals(sharedMemberId, brief.path("id").asText());
      assertEquals("lookup-shared-member", brief.path("username").asText());
      assertTrue(brief.path("organizations").isEmpty());

      Response withRoles =
          givenSpec(viewer, "orgs", firstOrg, "members", sharedMemberId, "user")
              .queryParam("includeOrgs", true)
              .get();
      assertEquals(Status.OK.getStatusCode(), withRoles.statusCode());
      JsonNode detail = objectMapper().readTree(withRoles.asString());
      assertEquals(1, detail.path("organizations").size());
      assertEquals(
          ORG_ROLE_VIEW_ORGANIZATION,
          detail.path("organizations").path(firstOrg).get(0).path("name").asText());

      Response list =
          givenSpec(viewer, "orgs", firstOrg, "members").queryParam("includeOrgs", true).get();
      assertEquals(Status.OK.getStatusCode(), list.statusCode());
      JsonNode listed =
          objectMapper()
              .readTree(list.asString())
              .valueStream()
              .filter(member -> sharedMemberId.equals(member.path("id").asText()))
              .findFirst()
              .orElseThrow();
      assertEquals(listed, detail);
      assertEquals(
          Status.UNAUTHORIZED.getStatusCode(),
          getRequest(viewer, "orgs", secondOrg, "members", sharedMemberId, "user").statusCode());
      assertEquals(
          Status.NOT_FOUND.getStatusCode(),
          getRequest(viewer, "orgs", firstOrg, "members", otherMemberId, "user").statusCode());
      assertEquals(
          Status.NOT_FOUND.getStatusCode(),
          getRequest(viewer, "orgs", firstOrg, "members", UUID.randomUUID().toString(), "user")
              .statusCode());

      Response membershipCheck = getRequest(viewer, "orgs", firstOrg, "members", sharedMemberId);
      assertEquals(Status.NO_CONTENT.getStatusCode(), membershipCheck.statusCode());
      assertTrue(membershipCheck.asString().isEmpty());
    } finally {
      deleteOrganization(firstOrg);
      deleteOrganization(secondOrg);
      deleteUser(keycloak, REALM, viewerId);
      deleteUser(keycloak, REALM, sharedMemberId);
      deleteUser(keycloak, REALM, otherMemberId);
    }
  }

  private void addMember(String organizationId, String userId) throws IOException {
    assertEquals(
        Status.CREATED.getStatusCode(),
        putRequest("foo", organizationId, "members", userId).statusCode());
  }
}

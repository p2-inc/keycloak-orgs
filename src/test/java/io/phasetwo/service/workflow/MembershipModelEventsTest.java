package io.phasetwo.service.workflow;

import static io.phasetwo.service.Helpers.toJsonString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import io.phasetwo.service.importexport.representation.KeycloakOrgsRepresentation;
import io.phasetwo.service.importexport.representation.OrganizationImportRepresentation;
import io.phasetwo.service.importexport.representation.OrganizationRepresentation;
import io.phasetwo.service.importexport.representation.OrganizationRoleRepresentation;
import io.phasetwo.service.importexport.representation.UserRolesRepresentation;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ClientRepresentation;

class MembershipModelEventsTest extends AbstractWorkflowTest {

  @Test
  void addingAndGrantingPublishOnlyWhenSomethingChanges() throws IOException {
    String org = createOrg("acme");
    createRole(org, "r1");
    String user = createUser("jane");

    addMember(org, user);
    addMember(org, user);
    grantRole(org, "r1", user);
    grantRole(org, "r1", user);

    assertThat(
        recordedEvents(),
        contains("MemberAddedEvent acme " + user, "RoleGrantedEvent acme " + user + " r1"));
  }

  @Test
  void revokingPublishesOnlyWhenSomethingChanges() throws IOException {
    String org = createOrg("acme");
    createRole(org, "r1");
    String user = createUser("jane");
    addMember(org, user);
    grantRole(org, "r1", user);
    clearRecordedEvents();

    revokeRole(org, "r1", user);
    orgsRequest().delete(org + "/roles/r1/users/" + user);

    assertThat(recordedEvents(), contains("RoleRevokedEvent acme " + user + " r1"));
  }

  @Test
  void removingAMemberPublishesEachRoleThenTheMembership() throws IOException {
    String org = createOrg("acme");
    createRole(org, "r1");
    createRole(org, "r2");
    String user = createUser("jane");
    addMember(org, user);
    grantRole(org, "r1", user);
    grantRole(org, "r2", user);
    clearRecordedEvents();

    removeMember(org, user);

    List<String> events = recordedEvents();
    assertThat(events.size(), is(3));
    assertThat(
        events.subList(0, 2),
        containsInAnyOrder(
            "RoleRevokedEvent acme " + user + " r1", "RoleRevokedEvent acme " + user + " r2"));
    assertThat(events.get(2), is("MemberRemovedEvent acme " + user));
  }

  @Test
  void deletingAnOrganizationRoleOrUserPublishesNothing() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    createRole(acme, "r1");
    createRole(acme, "r2");
    createRole(globex, "r1");
    String user = createUser("jane");
    addMember(acme, user);
    addMember(globex, user);
    grantRole(acme, "r1", user);
    grantRole(acme, "r2", user);
    grantRole(globex, "r1", user);
    clearRecordedEvents();

    assertStatus(orgsRequest().delete(acme + "/roles/r1"), 204);
    deleteOrg(globex);
    assertThat(recordedEvents(), empty());

    keycloak.realm(realm).users().delete(user).close();
    assertThat(recordedEvents(), empty());
  }

  @Test
  void defaultAdminAndServiceAccountsPublishNothing() throws IOException {
    String org = createOrg("acme");

    ClientRepresentation client = new ClientRepresentation();
    client.setClientId("robot");
    client.setServiceAccountsEnabled(true);
    client.setPublicClient(false);
    keycloak.realm(realm).clients().create(client).close();
    String clientId = keycloak.realm(realm).clients().findByClientId("robot").getFirst().getId();
    String robot = keycloak.realm(realm).clients().get(clientId).getServiceAccountUser().getId();
    addMember(org, robot);
    grantRole(org, "view-members", robot);

    assertThat(recordedEvents(), empty());
  }

  @Test
  void importPublishesNothingByDefault() throws IOException {
    String user = createUser("jane");

    importOrg("acme", user, null);
    importOrg("globex", user, false);

    assertThat(recordedEvents(), empty());
  }

  @Test
  void importPublishesWhenAsked() throws IOException {
    String user = createUser("jane");

    importOrg("acme", user, true);

    assertThat(
        recordedEvents(),
        contains("MemberAddedEvent acme " + user, "RoleGrantedEvent acme " + user + " r1"));
  }

  private void importOrg(String name, String userId, Boolean triggerWorkflows) throws IOException {
    OrganizationImportRepresentation organization = new OrganizationImportRepresentation();
    organization.setName(name);
    OrganizationRoleRepresentation role = new OrganizationRoleRepresentation();
    role.setName("r1");
    OrganizationRepresentation representation = new OrganizationRepresentation();
    representation.setOrganization(organization);
    representation.setRoles(List.of(role));
    representation.setMembers(List.of(new UserRolesRepresentation(userId, null, List.of("r1"))));
    KeycloakOrgsRepresentation body = new KeycloakOrgsRepresentation();
    body.setOrganizations(List.of(representation));

    var request = orgsRequest().body(toJsonString(body));
    if (triggerWorkflows != null) request.queryParam("triggerWorkflows", triggerWorkflows);
    assertStatus(request.post("import"), 200);
  }
}

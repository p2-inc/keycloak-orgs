package io.phasetwo.service.workflow;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.toJsonString;
import static io.phasetwo.service.Orgs.ACTIVE_ORGANIZATION;
import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import io.phasetwo.service.representation.OrganizationScimRepresentation;
import io.phasetwo.service.representation.SharedSecretScimAuth;
import io.restassured.response.Response;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.keycloak.representations.userprofile.config.UPConfig;

/** The events, conditions and steps, in workflows run by Keycloak. */
class OrganizationWorkflowTest extends AbstractWorkflowTest {

  private static final String ONBOARDING =
      """
      name: onboarding
      on: ext-org-member-added
      steps:
        - uses: ext-org-grant-role
          with:
            role: basic-user
      """;

  @Test
  void addingAMemberGrantsARoleInTheTriggeringOrganization() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    createRole(acme, "basic-user");
    createRole(globex, "basic-user");
    String user = createUser("jane");
    addMember(globex, user);
    createWorkflow(ONBOARDING);

    addMember(acme, user);

    assertThat(hasRole(acme, "basic-user", user), is(true));
    assertThat(hasRole(globex, "basic-user", user), is(false));
  }

  @Test
  void acceptingAnInvitationStartsTheSameWorkflow() throws IOException {
    String acme = createOrg("acme");
    createRole(acme, "basic-user");
    createWorkflow(ONBOARDING);

    ClientRepresentation client = new ClientRepresentation();
    client.setClientId("app");
    client.setPublicClient(true);
    client.setDirectAccessGrantsEnabled(true);
    keycloak.realm(realm).clients().create(client).close();
    String email = "jane@example.com";
    UserRepresentation jane = createUserWithCredentials(keycloak, realm, "jane", "pass", email);
    jane.setEmailVerified(true);
    jane.setFirstName("Jane");
    jane.setLastName("Doe");
    keycloak.realm(realm).users().get(jane.getId()).update(jane);

    Response invited =
        orgsRequest().body(toJsonString(Map.of("email", email))).post(acme + "/invitations");
    assertStatus(invited, 201);
    String location = invited.getHeader("Location");
    String invitation = location.substring(location.lastIndexOf('/') + 1);

    try (Keycloak user =
        Keycloak.getInstance(container.getAuthServerUrl(), realm, "jane", "pass", "app")) {
      assertStatus(
          given()
              .baseUri(container.getAuthServerUrl())
              .auth()
              .oauth2(user.tokenManager().getAccessTokenString())
              .post("realms/" + realm + "/orgs/me/invitations/" + invitation),
          204);
    }

    assertThat(isMember(acme, jane.getId()), is(true));
    assertThat(hasRole(acme, "basic-user", jane.getId()), is(true));
  }

  @Test
  void memberAddedMatchesOnlyTheNamedOrganization() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    String audit = createOrg("audit");
    createWorkflow(addToAudit("ext-org-member-added(acme)"));

    String jane = createUser("jane");
    addMember(globex, jane);
    assertThat(isMember(audit, jane), is(false));

    addMember(acme, jane);
    assertThat(isMember(audit, jane), is(true));
  }

  @Test
  void roleGrantedMatchesByRoleAndOrganization() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    for (String org : List.of(acme, globex)) {
      for (String role : List.of("r", "other")) createRole(org, role);
    }

    assertThat(startsOnGrant("r", acme, "r"), is(true));
    assertThat(startsOnGrant("r", globex, "r"), is(true));
    assertThat(startsOnGrant("r", acme, "other"), is(false));
    assertThat(startsOnGrant("R", acme, "r"), is(false));

    assertThat(startsOnGrant("*/r", globex, "r"), is(true));
    assertThat(startsOnGrant("*/r", globex, "other"), is(false));

    assertThat(startsOnGrant("acme/r", acme, "r"), is(true));
    assertThat(startsOnGrant(acme + "/r", acme, "r"), is(true));
    assertThat(startsOnGrant("acme/r", globex, "r"), is(false));
    assertThat(startsOnGrant("acme/r", acme, "other"), is(false));
    assertThat(startsOnGrant("typo/r", acme, "r"), is(false));
  }

  /** Whether granting a role to a new member starts a workflow with this parameter. */
  private boolean startsOnGrant(String parameter, String org, String role) throws IOException {
    String workflow =
        createWorkflow(
            """
            name: role granted
            on: ext-org-role-granted(%s)
            steps:
              - uses: disable-user
            """
                .formatted(parameter));
    String user = createUser("user-" + System.nanoTime());
    addMember(org, user);
    grantRole(org, role, user);
    assertStatus(adminRequest().delete("workflows/" + workflow), 204);
    return !getUser(user).isEnabled();
  }

  @Test
  void removingAndRevokingStartWorkflows() throws IOException {
    String acme = createOrg("acme");
    String left = createOrg("left");
    String demoted = createOrg("demoted");
    createRole(acme, "r");
    String user = createUser("jane");
    addMember(acme, user);
    grantRole(acme, "r", user);
    createWorkflow(addTo("left", "ext-org-member-removed(acme)"));
    createWorkflow(addTo("demoted", "ext-org-role-revoked(acme/r)"));

    revokeRole(acme, "r", user);
    assertThat(isMember(demoted, user), is(true));
    assertThat(isMember(left, user), is(false));

    removeMember(acme, user);
    assertThat(isMember(left, user), is(true));
  }

  @Test
  void deletingAnOrganizationRoleOrUserStartsNothing() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    createRole(acme, "r");
    createRole(globex, "r");
    String user = createUser("jane");
    for (String org : List.of(acme, globex)) {
      addMember(org, user);
      grantRole(org, "r", user);
    }
    // The step is delayed so that a started workflow leaves a state row, even without a user.
    createWorkflow(
        """
        name: left
        on: ext-org-member-removed or ext-org-role-revoked
        steps:
          - uses: disable-user
            after: 1h
        """);

    assertStatus(orgsRequest().delete(acme + "/roles/r"), 204);
    deleteOrg(globex);
    assertThat(scheduledWorkflows(user), empty());

    keycloak.realm(realm).users().delete(user).close();
    assertThat(scheduledWorkflows(user), empty());

    // The same workflow does start when a member is removed.
    String other = createUser("joe");
    addMember(acme, other);
    removeMember(acme, other);
    assertThat(scheduledWorkflows(other), contains("left"));
  }

  @Test
  void importStartsWorkflowsOnlyWhenAsked() throws IOException {
    String audit = createOrg("audit");
    createWorkflow(addToAudit("ext-org-role-granted(r1)"));
    String user = createUser("jane");

    importOrg("acme", user, null);
    assertThat(isMember(audit, user), is(false));

    importOrg("globex", user, true);
    assertThat(isMember(audit, user), is(true));
  }

  @Test
  void organizationNamedAfterAnotherIdDoesNotMatchIt() throws IOException {
    String acme = createOrg("acme");
    String evil = createOrg("evil");
    String audit = createOrg("audit");
    createWorkflow(addToAudit("ext-org-member-added(" + acme + ")"));
    renameOrg(evil, acme);

    String jane = createUser("jane");
    addMember(evil, jane);
    assertThat(isMember(audit, jane), is(false));

    // Not even once the ID is no longer in use.
    deleteOrg(acme);
    String joe = createUser("joe");
    addMember(evil, joe);
    assertThat(isMember(audit, joe), is(false));
  }

  /** The cases that docs/workflows.md warns about: an ID is only safe while it is in use. */
  @Test
  void unusedIdCanBeTakenByAnotherOrganization() throws IOException {
    String uuid = createOrg("acme");
    createOrg("globex-prod", "globex");
    String audit = createOrg("audit");
    createWorkflow(
        addToAudit("ext-org-member-added(" + uuid + ") or ext-org-member-added(globex-prod)"));
    deleteOrg(uuid);
    String other = createOrg("other");

    // While the ID is in use, an organization with that name does not match.
    renameOrg(other, "globex-prod");
    String jane = createUser("jane");
    addMember(other, jane);
    assertThat(isMember(audit, jane), is(false));

    // An ID that is not a UUID can match a name once it is unused.
    deleteOrg("globex-prod");
    String joe = createUser("joe");
    addMember(other, joe);
    assertThat(isMember(audit, joe), is(true));

    // Any unused ID can be given to a new organization.
    createOrg(uuid, "recreated");
    String jim = createUser("jim");
    addMember(uuid, jim);
    assertThat(isMember(audit, jim), is(true));
  }

  @Test
  void organizationInAnotherRealmIsNotFound() throws IOException {
    String otherRealm = realm;
    String theirs = createOrg("acme");
    createRealm();
    String ourRealm = realm;
    String user = createUser("jane");

    for (String reference : List.of("acme", theirs)) {
      activateWorkflow(createWorkflow(addTo(reference, "ext-org-member-added")), user);
    }

    realm = otherRealm;
    assertThat(
        "only the default admin", orgsRequest().get(theirs + "/members/count").asString(), is("1"));
    keycloak.realm(otherRealm).remove();
    realm = ourRealm;
  }

  @Test
  void rolledBackRequestStartsNothing() throws IOException {
    String audit = createOrg("audit");
    createWorkflow(addToAudit("ext-org-member-added"));
    String user = createUser("jane");
    Map<String, Object> valid =
        Map.of(
            "organization", Map.of("name", "acme"),
            "roles", List.of(),
            "members", List.of(Map.of("id", user, "roles", List.of())));
    Map<String, Object> invalid =
        Map.of(
            "organization", Map.of("name", "globex"),
            "roles", List.of(),
            "members", List.of(Map.of("username", "missing", "roles", List.of())));

    Response response =
        orgsRequest()
            .queryParam("triggerWorkflows", true)
            .body(toJsonString(Map.of("organizations", List.of(valid, invalid))))
            .post("import");

    assertStatus(response, 400);
    // The first organization was imported, with its member, before the second one failed.
    assertThat(recordedEvents(), contains("MemberAddedEvent acme " + user));
    assertThat(isMember(audit, user), is(false));
  }

  @Test
  void provisioningOverScimStartsTheSameWorkflow() throws IOException {
    configureOrgs(Map.of("scimEnabled", true));
    RoleRepresentation managed = new RoleRepresentation();
    managed.setName("scim-managed");
    keycloak.realm(realm).roles().create(managed);
    String acme = createOrg("acme");
    createRole(acme, "basic-user");
    SharedSecretScimAuth auth = new SharedSecretScimAuth();
    auth.setSharedSecret("scim-secret");
    OrganizationScimRepresentation scim = new OrganizationScimRepresentation();
    scim.setEnabled(true);
    scim.setAuth(auth);
    assertStatus(orgsRequest().body(toJsonString(scim)).post(acme + "/scim"), 201);
    createWorkflow(ONBOARDING);

    Response created =
        given()
            .baseUri(container.getAuthServerUrl())
            .basePath("realms/" + realm + "/scim/v2/organizations/" + acme)
            .contentType("application/scim+json")
            .accept("application/scim+json")
            .auth()
            .oauth2("scim-secret")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    "jane",
                    "active",
                    true,
                    "emails",
                    List.of(Map.of("value", "jane@example.com", "primary", true))))
            .post("Users");

    assertStatus(created, 201);
    assertThat(hasRole(acme, "basic-user", created.jsonPath().getString("id")), is(true));
  }

  @Test
  void removeMemberClearsTheActiveOrganization() throws IOException {
    UPConfig profile = keycloak.realm(realm).users().userProfile().getConfiguration();
    profile.setUnmanagedAttributePolicy(UPConfig.UnmanagedAttributePolicy.ENABLED);
    keycloak.realm(realm).users().userProfile().update(profile);
    String acme = createOrg("acme");
    createRole(acme, "leaver");
    String user = createUser("jane");
    addMember(acme, user);
    UserRepresentation representation = getUser(user);
    representation.singleAttribute(ACTIVE_ORGANIZATION, acme);
    keycloak.realm(realm).users().get(user).update(representation);
    assertThat(getUser(user).firstAttribute(ACTIVE_ORGANIZATION), is(acme));
    createWorkflow(
        """
        name: offboarding
        on: ext-org-role-granted(leaver)
        steps:
          - uses: ext-org-remove-member
        """);

    grantRole(acme, "leaver", user);

    assertThat(isMember(acme, user), is(false));
    assertThat(getUser(user).getAttributes() == null, is(true));
  }

  @Test
  void stepsSkipTheDefaultAdmin() throws IOException {
    String acme = createOrg("acme");
    String admin = defaultAdmin(acme);

    activateWorkflow(
        createWorkflow(
            """
            name: remove from all
            steps:
              - uses: ext-org-revoke-role
                with: { organization: "*", role: view-members }
              - uses: ext-org-remove-member
                with: { organization: "*" }
            """),
        admin);

    assertThat(isMember(acme, admin), is(true));
    assertThat(hasRole(acme, "view-members", admin), is(true));
  }

  @Test
  void stepsSkipTheDefaultAdminOfAnOrganizationWithAnUppercaseId() throws IOException {
    createOrg("Acme-Prod", "acme");
    String admin = defaultAdmin("acme-prod");

    activateWorkflow(
        createWorkflow(
            """
            name: remove from all
            steps:
              - uses: ext-org-remove-member
                with: { organization: "*" }
            """),
        admin);

    assertThat(isMember("Acme-Prod", admin), is(true));
  }

  @Test
  void stepsApplyToEveryOrganizationOfTheUser() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    String user = createUser("jane");
    addMember(acme, user);
    addMember(globex, user);

    activateWorkflow(
        createWorkflow(
            """
            name: remove from all
            steps:
              - uses: ext-org-remove-member
                with: { organization: "*" }
            """),
        user);

    assertThat(isMember(acme, user), is(false));
    assertThat(isMember(globex, user), is(false));
  }

  @Test
  void grantRoleAddsTheMemberOnlyWhenAsked() throws IOException {
    String acme = createOrg("acme");
    createRole(acme, "r1");
    createRole(acme, "r2");
    String user = createUser("jane");
    String yaml =
        """
        name: %s
        steps:
          - uses: ext-org-grant-role
            with:
              organization: acme
              role: [r1, missing, r2]
              add-member: %s
        """;

    activateWorkflow(createWorkflow(yaml.formatted("members only", false)), user);
    assertThat(isMember(acme, user), is(false));

    String workflow = createWorkflow(yaml.formatted("anyone", true));
    activateWorkflow(workflow, user);
    activateWorkflow(workflow, user);
    assertThat(isMember(acme, user), is(true));
    assertThat(hasRole(acme, "r1", user), is(true));
    assertThat(hasRole(acme, "r2", user), is(true));
  }

  @Test
  void losingTheRoleCancelsADelayedStep() throws IOException {
    String acme = createOrg("acme");
    createRole(acme, "r");
    String leaves = createUser("jane");
    String stays = createUser("joe");
    addMember(acme, leaves);
    addMember(acme, stays);
    createWorkflow(
        """
        name: delayed
        on: ext-org-role-granted(acme/r)
        if: ext-org-has-role(acme/r)
        steps:
          - uses: disable-user
            after: 3s
        """);

    grantRole(acme, "r", leaves);
    grantRole(acme, "r", stays);
    assertThat(scheduledWorkflows(leaves), contains("delayed"));
    revokeRole(acme, "r", leaves);

    await(
        "both runs to end",
        () -> scheduledWorkflows(leaves).isEmpty() && scheduledWorkflows(stays).isEmpty());
    assertThat(getUser(leaves).isEnabled(), is(true));
    assertThat(getUser(stays).isEnabled(), is(false));
  }

  private static String addToAudit(String on) {
    return addTo("audit", on);
  }

  private static String addTo(String org, String on) {
    return """
        name: add to %s
        on: %s
        steps:
          - uses: ext-org-add-member
            with: { organization: %s }
        """
        .formatted(org, on, org);
  }
}

package io.phasetwo.service.workflow;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;

import io.restassured.response.Response;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Conditions and steps that depend on time, and scheduled workflows. */
class ScheduledOrganizationWorkflowTest extends AbstractWorkflowTest {

  private static final Duration OLD = Duration.ofDays(20);

  private static final String SWEEP =
      """
      name: expire trial admins
      schedule:
        after: 1s
        batch-size: %d
      if: ext-org-role-held-for(trial-admin=14d)
      steps:
        - uses: ext-org-revoke-role
          with:
            organization: "*"
            role: trial-admin
            held-for: 14d
      """;

  @Test
  void sweepRevokesOnlyExpiredGrants() throws Exception {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    String user = createUser("jane");
    for (String org : List.of(acme, globex)) {
      createRole(org, "trial-admin");
      addMember(org, user);
      grantRole(org, "trial-admin", user);
    }
    setRoleAge(acme, "trial-admin", user, OLD);

    createWorkflow(SWEEP.formatted(100));

    await("the old grant to expire", () -> !hasRole(acme, "trial-admin", user));
    assertThat(hasRole(globex, "trial-admin", user), is(true));
    assertThat(isMember(acme, user), is(true));
  }

  @Test
  void smallBatchesReachEveryUser() throws Exception {
    List<String> orgs = new ArrayList<>();
    List<String> users = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      String org = createOrg("org" + i);
      orgs.add(org);
      // The default admin and a service account look expired too, but must not fill the batch.
      createRole(org, "trial-admin");
      for (String id :
          List.of(defaultAdmin(org), createServiceAccount("robot" + i), createUser("user" + i))) {
        addMember(org, id);
        grantRole(org, "trial-admin", id);
        setRoleAge(org, "trial-admin", id, OLD);
        users.add(id);
      }
    }

    createWorkflow(SWEEP.formatted(1));

    await(
        "every user to be processed",
        () ->
            !hasRole(orgs.get(0), "trial-admin", users.get(2))
                && !hasRole(orgs.get(1), "trial-admin", users.get(5))
                && !hasRole(orgs.get(2), "trial-admin", users.get(8)));
    assertThat(hasRole(orgs.get(0), "trial-admin", users.get(0)), is(true));
    assertThat(hasRole(orgs.get(0), "trial-admin", users.get(1)), is(true));
  }

  @Test
  void unknownAgeIsNeverOldEnough() throws Exception {
    String acme = createOrg("acme");
    createRole(acme, "r");
    String unknown = createUser("jane");
    String old = createUser("joe");
    for (String user : List.of(unknown, old)) {
      addMember(acme, user);
      grantRole(acme, "r", user);
    }
    setRoleAge(acme, "r", unknown, null);
    setMemberAge(acme, unknown, null);
    setRoleAge(acme, "r", old, OLD);
    setMemberAge(acme, old, OLD);
    assertCondition("ext-org-role-held-for", "r=1s", old);
    assertCondition("ext-org-member-for", "*=1s", old);

    String revoke = createWorkflow(step("ext-org-revoke-role", "role: r, held-for: 1s"));
    String remove = createWorkflow(step("ext-org-remove-member", "held-for: 1s"));
    for (String user : List.of(unknown, old)) activateWorkflow(revoke, user);
    assertThat(hasRole(acme, "r", unknown), is(true));
    assertThat(hasRole(acme, "r", old), is(false));

    for (String user : List.of(unknown, old)) activateWorkflow(remove, user);
    assertThat(isMember(acme, unknown), is(true));
    assertThat(isMember(acme, old), is(false));
  }

  private static String step(String id, String settings) {
    return """
        name: %s
        steps:
          - uses: %s
            with: { organization: "*", %s }
        """
        .formatted(id, id, settings);
  }

  @Test
  void negatedConditionWithAnUnknownOrganizationMatchesNobody() throws IOException {
    String acme = createOrg("acme");
    String user = createUser("jane");
    createWorkflow(
        """
        name: typo on an event
        on: ext-org-member-added
        if: not ext-org-is-member(typo)
        steps:
          - uses: disable-user
        """);
    addMember(acme, user);
    assertThat(getUser(user).isEnabled(), is(true));

    createWorkflow(
        """
        name: typo on a schedule
        schedule: { after: 1s }
        if: not ext-org-is-member(typo)
        steps:
          - uses: disable-user
        """);
    // Shows that schedules run: this one starts later and selects the same users.
    String seen = createOrg("seen");
    createWorkflow(
        """
        name: control
        schedule: { after: 2s }
        if: not ext-org-is-member(seen)
        steps:
          - uses: ext-org-add-member
            with: { organization: seen }
        """);
    await("the control workflow", () -> isMember(seen, user));

    assertThat(getUser(user).isEnabled(), is(true));
  }

  @Test
  void evaluatingAndSelectingAgree() throws Exception {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    for (String org : List.of(acme, globex)) createRole(org, "r");
    String acmeAdmin = defaultAdmin(acme);
    String globexAdmin = defaultAdmin(globex);
    String robot = createServiceAccount("robot");
    String oldInAcme = createUser("old-in-acme");
    String newInAcme = createUser("new-in-acme");
    String inBoth = createUser("in-both");
    String memberOnly = createUser("member-only");
    createUser("outsider");

    for (String user : List.of(acmeAdmin, robot, oldInAcme, newInAcme, inBoth)) {
      addMember(acme, user);
      grantRole(acme, "r", user);
    }
    for (String user : List.of(acmeAdmin, robot, oldInAcme)) {
      setMemberAge(acme, user, OLD);
      setRoleAge(acme, "r", user, OLD);
    }
    // New in one organization and old in the other. The default admin of acme is an ordinary
    // member of globex, so it is only excluded in acme.
    for (String user : List.of(inBoth, acmeAdmin)) {
      addMember(globex, user);
      grantRole(globex, "r", user);
      setMemberAge(globex, user, OLD);
      setRoleAge(globex, "r", user, OLD);
    }
    addMember(globex, memberOnly);

    for (String any : new String[] {null, "*"}) {
      assertCondition(
          "ext-org-is-member",
          any,
          acmeAdmin,
          globexAdmin,
          robot,
          oldInAcme,
          newInAcme,
          inBoth,
          memberOnly);
    }
    for (String ref : List.of("acme", acme)) {
      assertCondition("ext-org-is-member", ref, acmeAdmin, robot, oldInAcme, newInAcme, inBoth);
    }
    for (String ref : List.of("r", "*/r", "acme/r")) {
      assertCondition("ext-org-has-role", ref, acmeAdmin, robot, oldInAcme, newInAcme, inBoth);
    }
    assertCondition("ext-org-has-role", "globex/r", acmeAdmin, inBoth);
    assertCondition("ext-org-has-role", "acme/missing");
    assertCondition("ext-org-has-role", "acme/R");

    assertCondition("ext-org-member-for", "*=14d", oldInAcme, inBoth, acmeAdmin);
    assertCondition("ext-org-member-for", "acme=14d", oldInAcme);
    assertCondition("ext-org-member-for", "globex=14d", inBoth, acmeAdmin);
    assertCondition("ext-org-member-for", "*=30d");
    assertCondition("ext-org-member-for", "*=1000000d");
    assertCondition("ext-org-role-held-for", "r=14d", oldInAcme, inBoth, acmeAdmin);
    assertCondition("ext-org-role-held-for", "acme/r=14d", oldInAcme);
    assertCondition("ext-org-role-held-for", "globex/r=14d", inBoth, acmeAdmin);
    assertCondition("ext-org-role-held-for", "r=30d");
  }

  @Test
  void timedConditionsExcludeTheDefaultAdminOfAnOrganizationWithAnUppercaseId() throws Exception {
    createOrg("Acme-Prod", "acme");
    String admin = defaultAdmin("acme-prod");
    setMemberAge("Acme-Prod", admin, OLD);
    setRoleAge("Acme-Prod", "view-members", admin, OLD);

    assertCondition("ext-org-is-member", "acme", admin);
    assertCondition("ext-org-member-for", "acme=14d");
    assertCondition("ext-org-role-held-for", "acme/view-members=14d");
  }

  /** Checks which users a condition is true for, in both ways that Keycloak uses it. */
  private void assertCondition(String id, String parameter, String... expectedUsers) {
    var request = realmRequest(WorkflowProbeProviderFactory.ID).queryParam("id", id);
    if (parameter != null) request.queryParam("parameter", parameter);
    Response response = request.get("condition");
    assertStatus(response, 200);
    for (String way : List.of("evaluate", "predicate")) {
      assertThat(
          id + "(" + parameter + ") " + way,
          response.jsonPath().<String>getList(way),
          containsInAnyOrder(expectedUsers));
    }
  }
}

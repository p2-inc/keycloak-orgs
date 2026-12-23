package io.phasetwo.service.workflow;

import static io.phasetwo.service.Helpers.toJsonString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The event attribute filter, and the member attribute step. */
class OrganizationAttributeWorkflowTest extends AbstractWorkflowTest {

  @Test
  void eventAttributeFiltersByTheTriggeringOrganization() throws IOException {
    String trial = createOrg("trial");
    String paid = createOrg("paid");
    String plain = createOrg("plain");
    setOrgAttributes(trial, Map.of("plan", List.of("beta", "trial")));
    setOrgAttributes(paid, Map.of("plan", List.of("paid")));
    String byValue = createOrg("by-value");
    String byKey = createOrg("by-key");
    createWorkflow(
        addTo("by-value", "ext-org-role-granted(r) and ext-org-event-attribute(plan=trial)"));
    createWorkflow(addTo("by-key", "ext-org-role-granted(r) and ext-org-event-attribute(plan)"));

    String inTrial = joinWithRole(trial, "jane");
    assertThat(isMember(byValue, inTrial), is(true));
    assertThat(isMember(byKey, inTrial), is(true));

    String inPaid = joinWithRole(paid, "joe");
    assertThat(isMember(byValue, inPaid), is(false));
    assertThat(isMember(byKey, inPaid), is(true));

    String inPlain = joinWithRole(plain, "jim");
    assertThat(isMember(byValue, inPlain), is(false));
    assertThat(isMember(byKey, inPlain), is(false));
  }

  /** Why docs/workflows.md says to always combine the filter with an event, using "and". */
  @Test
  void eventAttributeStartsWorkflowsUnlessCombinedWithAnEvent() throws IOException {
    String trial = createOrg("trial");
    setOrgAttributes(trial, Map.of("plan", List.of("trial")));
    String alone = createOrg("alone");
    String either = createOrg("either");
    String both = createOrg("both");
    String jane = createUser("jane");
    addMember(trial, jane);
    createWorkflow(addTo("alone", "ext-org-event-attribute(plan=trial)"));
    createWorkflow(
        addTo("either", "ext-org-role-granted(r) or ext-org-event-attribute(plan=trial)"));
    createWorkflow(
        addTo("both", "ext-org-role-granted(r) and ext-org-event-attribute(plan=trial)"));

    removeMember(trial, jane);

    assertThat(isMember(alone, jane), is(true));
    assertThat(isMember(either, jane), is(true));
    assertThat(isMember(both, jane), is(false));
  }

  private String joinWithRole(String org, String username) throws IOException {
    createRole(org, "r");
    String user = createUser(username);
    addMember(org, user);
    grantRole(org, "r", user);
    return user;
  }

  private void setOrgAttributes(String org, Map<String, List<String>> attributes)
      throws IOException {
    String name = orgsRequest().get(org).jsonPath().getString("name");
    assertStatus(
        orgsRequest().body(toJsonString(Map.of("name", name, "attributes", attributes))).put(org),
        204);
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

  @Test
  void setMemberAttributeReplacesTheValues() throws IOException {
    String acme = createOrg("acme");
    String globex = createOrg("globex");
    String user = createUser("jane");
    addMember(globex, user);
    createWorkflow(
        """
        name: mark new members
        on: ext-org-member-added
        steps:
          - uses: ext-org-set-member-attribute
            with: { key: status, value: [new, unconfirmed] }
        """);

    addMember(acme, user);
    assertThat(memberAttribute(acme, user, "status"), containsInAnyOrder("new", "unconfirmed"));
    assertThat(memberAttribute(globex, user, "status"), nullValue());

    String everywhere =
        createWorkflow(
            """
            name: mark everywhere
            steps:
              - uses: ext-org-set-member-attribute
                with: { organization: "*", key: status, value: confirmed }
            """);
    activateWorkflow(everywhere, user);
    activateWorkflow(everywhere, user);
    assertThat(memberAttribute(acme, user, "status"), contains("confirmed"));
    assertThat(memberAttribute(globex, user, "status"), contains("confirmed"));
  }

  @Test
  void setMemberAttributeSkipsUsersWhoAreNotMembers() throws IOException {
    String acme = createOrg("acme");
    String user = createUser("jane");

    activateWorkflow(
        createWorkflow(
            """
            name: mark
            steps:
              - uses: ext-org-set-member-attribute
                with: { organization: acme, key: status, value: new }
            """),
        user);

    assertThat(isMember(acme, user), is(false));
  }

  private List<String> memberAttribute(String org, String user, String key) {
    return orgsRequest().get(org + "/members/" + user + "/attributes").jsonPath().getList(key);
  }
}

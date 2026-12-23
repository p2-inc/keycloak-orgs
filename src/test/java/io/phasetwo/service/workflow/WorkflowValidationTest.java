package io.phasetwo.service.workflow;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;

import io.restassured.response.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What is rejected when a workflow is saved. */
class WorkflowValidationTest extends AbstractWorkflowTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{ uses: ext-org-grant-role, with: { organization: acme } }",
        "{ uses: ext-org-grant-role, with: { organization: acme, role: ' ' } }",
        "{ uses: ext-org-revoke-role, with: { organization: acme } }",
        "{ uses: ext-org-revoke-role, with: { organization: acme, role: [r, ''] } }",
        "{ uses: ext-org-grant-role, with: { organization: '*', role: r } }",
        "{ uses: ext-org-add-member, with: { organization: '*' } }",
        "{ uses: ext-org-remove-member, with: { organization: ' ' } }",
        "{ uses: ext-org-remove-member, with: { organization: [acme, globex] } }",
        "{ uses: ext-org-remove-member, after: 1d }",
        "{ uses: ext-org-remove-member, with: { held-for: '' } }",
        "{ uses: ext-org-remove-member, with: { held-for: 0d } }",
        "{ uses: ext-org-revoke-role, with: { role: r, held-for: -1d } }",
        "{ uses: ext-org-revoke-role, with: { role: r, held-for: soon } }",
        "{ uses: ext-org-set-member-attribute, with: { value: v } }",
        "{ uses: ext-org-set-member-attribute, with: { key: k } }",
        "{ uses: ext-org-set-member-attribute, with: { key: [k, l], value: v } }",
      })
  void invalidStepIsRejected(String step) {
    Response response =
        postWorkflow("{ name: invalid, on: ext-org-member-added, steps: [" + step + "] }");

    assertStatus(response, 400);
    assertThat(response.asString(), containsString("ext-org-"));
    assertThat(
        adminRequest().accept("application/json").get("workflows").jsonPath().getList("name"),
        empty());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "steps: [ { uses: ext-org-remove-member } ]",
        "schedule: { after: 1d }, steps: [ { uses: ext-org-remove-member } ]",
        "on: ext-org-member-added, schedule: { after: 1d },"
            + " steps: [ { uses: ext-org-remove-member } ]",
        "on: ext-org-member-added,"
            + " steps: [ { uses: disable-user, after: 1d }, { uses: ext-org-remove-member } ]",
      })
  void omittedOrganizationIsRejectedWithoutTheEvent(String workflow) {
    Response response = postWorkflow("{ name: invalid, " + workflow + " }");

    assertStatus(response, 400);
    assertThat(response.asString(), containsString("requires organization"));
  }

  @Test
  void omittedOrganizationIsAcceptedBeforeTheFirstDelay() {
    createWorkflow(
        """
        name: valid
        on: ext-org-member-added
        steps:
          - uses: disable-user
          - uses: ext-org-remove-member
          - uses: disable-user
            after: 1d
        """);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ext-org-is-member( )",
        "ext-org-has-role",
        "ext-org-has-role()",
        "ext-org-has-role(acme/)",
        "ext-org-has-role(/r)",
        "not ext-org-has-role(/r)",
        "ext-org-member-for",
        "ext-org-member-for(acme)",
        "ext-org-member-for(acme=)",
        "ext-org-member-for(=30d)",
        "ext-org-member-for(acme=-30d)",
        "ext-org-role-held-for(r)",
        "ext-org-role-held-for(acme/=30d)",
        "ext-org-role-held-for(acme/r=soon)",
      })
  void malformedConditionIsRejected(String condition) {
    assertStatus(
        postWorkflow(
            """
            name: invalid
            on: ext-org-member-added
            if: %s
            steps:
              - uses: disable-user
            """
                .formatted(condition)),
        400);
  }
}

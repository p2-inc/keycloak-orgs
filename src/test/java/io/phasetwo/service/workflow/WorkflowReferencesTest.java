package io.phasetwo.service.workflow;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.service.workflow.WorkflowReferences.RoleReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.models.workflow.WorkflowInvalidStateException;

class WorkflowReferencesTest {

  @Test
  void organizationIsTrimmed() {
    assertThat(WorkflowReferences.parseOrganization(" acme inc "), is("acme inc"));
    assertThat(WorkflowReferences.parseOrganization("*"), is("*"));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void emptyOrganizationIsMalformed(String reference) {
    assertThrows(
        WorkflowInvalidStateException.class, () -> WorkflowReferences.parseOrganization(reference));
  }

  @ParameterizedTest
  @CsvSource({
    "admin, *, admin",
    "*/admin, *, admin",
    "acme/admin, acme, admin",
    "' acme / admin ', acme, admin",
    "*/a/b, *, a/b",
    "acme/a/b, acme, a/b"
  })
  void roleIsSplitAtTheFirstSlash(String reference, String organization, String role) {
    assertThat(WorkflowReferences.parseRole(reference), is(new RoleReference(organization, role)));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " ", "/", "acme/", "acme/ ", "/admin", " /admin"})
  void roleWithAnEmptyPartIsMalformed(String reference) {
    assertThrows(
        WorkflowInvalidStateException.class, () -> WorkflowReferences.parseRole(reference));
  }
}

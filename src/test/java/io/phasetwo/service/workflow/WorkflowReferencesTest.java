package io.phasetwo.service.workflow;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.service.workflow.WorkflowReferences.AttributeReference;
import io.phasetwo.service.workflow.WorkflowReferences.RoleReference;
import io.phasetwo.service.workflow.WorkflowReferences.TimedReference;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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

  @ParameterizedTest
  @CsvSource({"*=30d, *, P30D", "acme/r=14d, acme/r, P14D", "' a=b = 12h ', a=b, PT12H"})
  void timedReferenceIsSplitAtTheLastEqualsSign(String text, String reference, Duration duration) {
    assertThat(WorkflowReferences.parseTimed(text), is(new TimedReference(reference, duration)));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "acme", "=30d", "acme=", "acme=0", "acme=-1d", "acme=soon"})
  void timedReferenceWithoutAPositiveDurationIsMalformed(String text) {
    assertThrows(WorkflowInvalidStateException.class, () -> WorkflowReferences.parseTimed(text));
  }

  @ParameterizedTest
  @ValueSource(strings = {"99999999999d", "9999999999999999999999", "PT9999999999999999999H"})
  void enormousDurationIsEitherMalformedOrClamped(String text) {
    try {
      Duration duration = WorkflowReferences.parseDuration(text);
      assertThat(WorkflowReferences.startedBy(duration), is(Instant.EPOCH));
    } catch (WorkflowInvalidStateException expected) {
      // also fine, because the workflow is rejected when it is saved
    }
  }

  @Test
  void attributeIsSplitAtTheFirstEqualsSign() {
    assertThat(
        WorkflowReferences.parseAttribute("plan"),
        is(new AttributeReference("plan", Optional.empty())));
    assertThat(
        WorkflowReferences.parseAttribute(" plan = a=b "),
        is(new AttributeReference("plan", Optional.of("a=b"))));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " ", "=trial", "plan=", "plan= "})
  void attributeWithAnEmptyPartIsMalformed(String text) {
    assertThrows(
        WorkflowInvalidStateException.class, () -> WorkflowReferences.parseAttribute(text));
  }
}

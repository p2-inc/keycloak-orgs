package io.phasetwo.service.workflow;

import org.keycloak.models.workflow.WorkflowInvalidStateException;

/** Parses the parameters shared by the organization workflow events, conditions and steps. */
public final class WorkflowReferences {

  /** Refers to any organization. */
  public static final String ANY_ORGANIZATION = "*";

  private WorkflowReferences() {}

  /**
   * A role in an organization.
   *
   * @param organization an organization reference, which can be {@link #ANY_ORGANIZATION}
   * @param role the exact name of the role
   */
  public record RoleReference(String organization, String role) {}

  /**
   * Parses a reference to an organization: {@code *}, an ID, or a name.
   *
   * @param reference the text to parse
   * @return the trimmed reference
   * @throws WorkflowInvalidStateException if it is missing or blank
   */
  public static String parseOrganization(String reference) {
    return required(reference, "An organization reference must not be empty");
  }

  /**
   * Parses a reference to a role: {@code role} for any organization, or {@code
   * organization/role}, where the organization can be {@link #ANY_ORGANIZATION}. Everything after the first slash is the role name.
   *
   * @param reference the text to parse
   * @return the organization and the role
   * @throws WorkflowInvalidStateException if it is missing, or the organization or role is blank
   */
  public static RoleReference parseRole(String reference) {
    String text = required(reference, "A role reference must not be empty");
    int slash = text.indexOf('/');
    if (slash < 0) return new RoleReference(ANY_ORGANIZATION, text);
    return new RoleReference(
        required(
            text.substring(0, slash), "The organization in a role reference must not be empty"),
        required(text.substring(slash + 1), "The role in a role reference must not be empty"));
  }

  private static String required(String text, String message) {
    if (text == null || text.isBlank()) throw new WorkflowInvalidStateException(message);
    return text.strip();
  }
}

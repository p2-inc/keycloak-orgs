package io.phasetwo.service.workflow;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.keycloak.common.util.DurationConverter;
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
   * A reference with a minimum age.
   *
   * @param reference an organization or role reference, not parsed yet
   * @param heldFor the minimum age, which is positive
   */
  public record TimedReference(String reference, Duration heldFor) {}

  /**
   * An organization attribute to match.
   *
   * @param key the name of the attribute
   * @param value the value that one of its values must equal, or empty for any value
   */
  public record AttributeReference(String key, Optional<String> value) {}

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

  /**
   * Parses {@code reference=duration}. Everything before the last equals sign is the reference.
   *
   * @param text the text to parse
   * @return the reference and the duration
   * @throws WorkflowInvalidStateException if either part is missing or malformed
   */
  public static TimedReference parseTimed(String text) {
    int equals = text == null ? -1 : text.lastIndexOf('=');
    if (equals < 0) {
      throw new WorkflowInvalidStateException(
          "A duration is required after the reference, for example *=30d");
    }
    return new TimedReference(
        required(text.substring(0, equals), "The reference before the duration must not be empty"),
        parseDuration(text.substring(equals + 1)));
  }

  /**
   * Parses a positive duration, in any format that Keycloak accepts for {@code after}.
   *
   * @param text the text to parse
   * @return the duration
   * @throws WorkflowInvalidStateException if it is missing, malformed, zero or negative
   */
  public static Duration parseDuration(String text) {
    String message = "A duration must be positive, for example 30d, 12h or PT15M";
    Duration duration;
    try {
      duration = DurationConverter.parseDuration(required(text, message));
    } catch (IllegalArgumentException | ArithmeticException e) {
      throw new WorkflowInvalidStateException(message);
    }
    if (duration.isZero() || duration.isNegative()) {
      throw new WorkflowInvalidStateException(message);
    }
    return duration;
  }

  /**
   * The latest time at which something must have started to have lasted for a duration by now. Never
   * before 1970, because databases cannot represent every time that a long duration leads to.
   *
   * @param heldFor the duration
   * @return the time
   */
  public static Instant startedBy(Duration heldFor) {
    Instant now = Instant.now();
    return heldFor.compareTo(Duration.between(Instant.EPOCH, now)) >= 0
        ? Instant.EPOCH
        : now.minus(heldFor);
  }

  /**
   * Parses {@code key} or {@code key=value}. Everything after the first equals sign is the value.
   *
   * @param text the text to parse
   * @return the attribute to match
   * @throws WorkflowInvalidStateException if it is missing, or the key or value is blank
   */
  public static AttributeReference parseAttribute(String text) {
    String attribute = required(text, "An attribute key must not be empty");
    int equals = attribute.indexOf('=');
    if (equals < 0) return new AttributeReference(attribute, Optional.empty());
    return new AttributeReference(
        required(attribute.substring(0, equals), "An attribute key must not be empty"),
        Optional.of(
            required(attribute.substring(equals + 1), "An attribute value must not be empty")));
  }

  private static String required(String text, String message) {
    if (text == null || text.isBlank()) throw new WorkflowInvalidStateException(message);
    return text.strip();
  }
}

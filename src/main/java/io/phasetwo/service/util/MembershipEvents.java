package io.phasetwo.service.util;

import org.keycloak.models.KeycloakSession;

/**
 * Controls whether changes to organization membership and role grants publish model events in a
 * session.
 */
public final class MembershipEvents {

  private static final String KEY = "ext-org.suppress-membership-events";

  private MembershipEvents() {}

  /**
   * Runs {@code task} without publishing membership or role events for changes made through {@code
   * session}. Calls can be nested. Other sessions are not affected, so work done in a new session
   * inside {@code task} must be suppressed on that session.
   *
   * @param session the session that makes the changes
   * @param task the work to run
   */
  public static void runSuppressed(KeycloakSession session, Runnable task) {
    Object previous = session.getAttribute(KEY);
    session.setAttribute(KEY, Boolean.TRUE);
    try {
      task.run();
    } finally {
      if (previous == null) {
        session.removeAttribute(KEY);
      } else {
        session.setAttribute(KEY, previous);
      }
    }
  }

  /**
   * Whether membership and role events are suppressed in this session.
   *
   * @param session the session to check
   * @return true if no events should be published
   */
  public static boolean isSuppressed(KeycloakSession session) {
    return Boolean.TRUE.equals(session.getAttribute(KEY));
  }
}

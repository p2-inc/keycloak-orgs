package io.phasetwo.service.auth;

import static org.keycloak.protocol.oidc.OIDCLoginProtocol.LOGIN_HINT_PARAM;

import lombok.extern.jbosslog.JBossLog;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.authenticators.browser.AbstractUsernameFormAuthenticator;
import org.keycloak.models.UserModel;

/**
 * Selects the user of an authentication session from an identify-only step (a username form or
 * home IdP discovery).
 *
 * <p>Since Keycloak 26.8.3 the user selected in an authentication session cannot change without
 * resetting the flow: {@code setAuthenticatedUser} throws when the user changes, and {@code
 * clearUser()} restarts the whole flow. Authenticators must not clear or swap the user in place.
 */
@JBossLog
public final class AuthenticationUsers {

  private AuthenticationUsers() {}

  /**
   * Selects {@code user} for the flow if no user is selected yet.
   *
   * <p>If a different user is already selected (or the username no longer matches any user), the
   * flow is reset, which discards the selected user and all authentication progress. The entered
   * username is kept as the attempted username and login hint, so the restarted flow can continue
   * with it.
   *
   * @return {@code true} to continue the current execution, {@code false} if the flow was reset and
   *     the caller must return immediately.
   */
  public static boolean selectUser(
      AuthenticationFlowContext context, UserModel user, String username) {
    UserModel selected = context.getUser();
    if (selected == null) {
      if (user != null) {
        context.setUser(user);
      }
      return true;
    }
    if (user != null && selected.getId().equals(user.getId())) {
      return true;
    }
    log.debugf(
        "Entered username does not match the selected user %s. Restarting the flow.",
        selected.getId());
    context.resetFlow(
        () -> {
          context
              .getAuthenticationSession()
              .setAuthNote(AbstractUsernameFormAuthenticator.ATTEMPTED_USERNAME, username);
          context.getAuthenticationSession().setClientNote(LOGIN_HINT_PARAM, username);
        });
    return false;
  }
}

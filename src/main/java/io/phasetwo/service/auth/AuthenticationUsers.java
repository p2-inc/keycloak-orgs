package io.phasetwo.service.auth;

import static org.keycloak.protocol.oidc.OIDCLoginProtocol.LOGIN_HINT_PARAM;

import jakarta.ws.rs.core.Response;
import java.util.Optional;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.authenticators.browser.AbstractUsernameFormAuthenticator;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.services.managers.AuthenticationManager;
import org.keycloak.services.messages.Messages;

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
   * <ul>
   *   <li>No user selected: {@code user} is selected (if it is not {@code null}).
   *   <li>The same user is already selected: nothing changes.
   *   <li>A different user is selected because the browser is already signed in as that user (for
   *       example re-authentication with {@code prompt=login}): the entered username is refused
   *       with an error, as Keycloak's own forms do. The user has to sign out to use another
   *       account. The response is the same whether or not the entered username exists, so it
   *       does not reveal which usernames exist.
   *   <li>A different user is selected for another reason (an earlier step in the flow selected
   *       it): the flow is reset, which discards the selected user and all authentication
   *       progress. The entered username is kept as the attempted username and login hint, so the
   *       restarted flow can continue with it.
   * </ul>
   *
   * @return {@code true} to continue the current execution, {@code false} if the flow was reset or
   *     a challenge was sent and the caller must return immediately.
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

    if (isSignedInUser(context, selected)) {
      log.debugf(
          "Entered username does not match the signed-in user %s. Refusing the switch.",
          selected.getId());
      context
          .getEvent()
          .user(selected)
          .detail(Details.USERNAME, username)
          .error(Errors.DIFFERENT_USER_AUTHENTICATED);
      Response challenge =
          context
              .form()
              .setError(Messages.DIFFERENT_USER_AUTHENTICATED, selected.getUsername())
              .createLoginUsername();
      context.failureChallenge(AuthenticationFlowError.USER_CONFLICT, challenge);
      return false;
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

  private static boolean isSignedInUser(AuthenticationFlowContext context, UserModel selected) {
    return Optional.ofNullable(
            AuthenticationManager.authenticateIdentityCookie(
                context.getSession(), context.getRealm(), true))
        .map(AuthenticationManager.AuthResult::session)
        .map(UserSessionModel::getUser)
        .map(signedIn -> signedIn.getId().equals(selected.getId()))
        .orElse(false);
  }
}

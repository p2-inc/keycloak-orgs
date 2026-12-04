package io.phasetwo.service.util;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.keycloak.OAuth2Constants;
import org.keycloak.authentication.AuthenticationProcessor;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.AuthenticatedClientSessionModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ClientProvider;
import org.keycloak.models.ClientScopeModel;
import org.keycloak.models.ClientSessionContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.oidc.OIDCAdvancedConfigWrapper;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.protocol.oidc.TokenManager.AccessTokenResponseBuilder;
import org.keycloak.representations.AccessToken;
import org.keycloak.representations.AccessTokenResponse;
import org.keycloak.services.Urls;
import org.keycloak.services.managers.AuthenticationManager;
import org.keycloak.services.managers.AuthenticationSessionManager;
import org.keycloak.services.util.DefaultClientSessionContext;
import org.keycloak.services.util.MtlsHoKTokenUtil;
import org.keycloak.services.util.UserSessionUtil;
import org.keycloak.sessions.AuthenticationSessionModel;
import org.keycloak.sessions.RootAuthenticationSessionModel;

/**
 * Issues a new token set for the caller after an organization switch, on the caller's existing
 * user session. The new tokens carry the same {@code sid} as the caller's access token, so no
 * additional user session is created and signing out of the original session also ends these
 * tokens.
 */
public class TokenManager {

  private final KeycloakSession session;
  private final AccessToken accessToken;
  private final RealmModel realm;
  private final ClientModel targetClient;
  private final OIDCAdvancedConfigWrapper targetClientConfig;
  private final UserModel user;

  public TokenManager(
      KeycloakSession session, AccessToken accessToken, RealmModel realm, UserModel user) {
    this.accessToken = accessToken;
    this.realm = realm;
    this.targetClient =
        session
            .getProvider(ClientProvider.class)
            .getClientByClientId(realm, accessToken.getIssuedFor());
    if (targetClient == null) {
      throw new BadRequestException("Unknown client in access token");
    }
    this.targetClientConfig = OIDCAdvancedConfigWrapper.fromClientModel(targetClient);
    this.user = user;
    this.session = session;
    this.session.getContext().setClient(targetClient);
  }

  /**
   * Whether new tokens may be returned to this caller at all. A DPoP-bound caller (an access token
   * with {@code cnf.jkt}, or a client that requires DPoP) would otherwise receive unbound bearer
   * tokens; binding them to the caller's key needs a DPoP proof for the token endpoint, which this
   * request does not carry. Such callers get no tokens and refresh their own instead.
   */
  public static boolean canIssueTokens(RealmModel realm, AccessToken accessToken) {
    if (accessToken.getConfirmation() != null
        && accessToken.getConfirmation().getKeyThumbprint() != null) {
      return false;
    }
    ClientModel client = realm.getClientByClientId(accessToken.getIssuedFor());
    return client == null || !OIDCAdvancedConfigWrapper.fromClientModel(client).isUseDPoP();
  }

  /**
   * Find the caller's user session and check it is still usable. Call this before changing any
   * state, so a refused request leaves the user untouched.
   *
   * @return the caller's valid, persistent user session, or {@code null} when the access token is
   *     not tied to a persistent user session (for example a service account token), in which case
   *     the caller gets {@link #generateTokensOnNewSession()}
   * @throws NotAuthorizedException if the user session has ended, expired, or belongs to someone
   *     else
   */
  public UserSessionModel resolveCallerSession() {
    if (accessToken.getSessionId() == null) {
      return null;
    }
    UserSessionUtil.UserSessionValidationResult result =
        UserSessionUtil.findValidSessionForAccessToken(
            session, realm, accessToken, targetClient, invalid -> {});
    UserSessionModel userSession = result.getUserSession();
    if (userSession == null
        || userSession.getUser() == null
        || !userSession.getUser().getId().equals(user.getId())) {
      throw new NotAuthorizedException("Bearer", "User session not active");
    }
    if (userSession.getPersistenceState() == UserSessionModel.SessionPersistenceState.TRANSIENT) {
      return null;
    }
    return userSession;
  }

  /**
   * The previous behavior, kept for callers without a persistent user session (service accounts):
   * a new authentication session is attached to a new user session and a token set is issued on
   * it. Deprecated with the token response; removed in the next major version
   * (https://github.com/p2-inc/keycloak-orgs/issues/536).
   *
   * @return a {@link AccessTokenResponse}
   */
  @Deprecated
  public AccessTokenResponse generateTokensOnNewSession() {
    // Create new authSession with Default + Optional Scope matching old token
    AuthenticationSessionModel authSession = getAuthSession(getScopeIds());

    EventBuilder event =
        new EventBuilder(
            session.getContext().getRealm(), session, session.getContext().getConnection());
    ClientSessionContext clientSessionCtx =
        AuthenticationProcessor.attachSession(
            authSession, null, session, realm, session.getContext().getConnection(), event);
    UserSessionModel userSession = clientSessionCtx.getClientSession().getUserSession();

    org.keycloak.protocol.oidc.TokenManager tokenManager =
        new org.keycloak.protocol.oidc.TokenManager();
    AccessTokenResponseBuilder responseBuilder =
        tokenManager
            .responseBuilder(realm, targetClient, event, session, userSession, clientSessionCtx)
            .generateAccessToken();
    responseBuilder.getAccessToken().audience(accessToken.getAudience());
    responseBuilder.getAccessToken().setAllowedOrigins(accessToken.getAllowedOrigins());

    boolean useRefreshToken = targetClientConfig.isUseRefreshToken();
    if (useRefreshToken) {
      responseBuilder.generateRefreshToken();
    }

    String scopeParam = clientSessionCtx.getClientSession().getNote(OAuth2Constants.SCOPE);
    if (org.keycloak.util.TokenUtil.isOIDCRequest(scopeParam)) {
      responseBuilder.generateIDToken().generateAccessTokenHash();
    }

    checkAndBindMtlsHoKToken(event, responseBuilder, useRefreshToken);

    return responseBuilder.build();
  }

  /**
   * Generate a new access token, refresh token and id token with an updated state and based on the
   * previous access token, on the given (caller's) user session.
   *
   * @param userSession the caller's user session, from {@link #resolveCallerSession()}
   * @return a {@link AccessTokenResponse}
   */
  public AccessTokenResponse generateTokens(UserSessionModel userSession) {
    EventBuilder event =
        new EventBuilder(
            session.getContext().getRealm(), session, session.getContext().getConnection());
    ClientSessionContext clientSessionCtx = getClientSessionContext(userSession);

    // Generate new token
    org.keycloak.protocol.oidc.TokenManager tokenManager =
        new org.keycloak.protocol.oidc.TokenManager();
    AccessTokenResponseBuilder responseBuilder =
        tokenManager
            .responseBuilder(realm, targetClient, event, session, userSession, clientSessionCtx)
            .generateAccessToken();
    // rewrite audience and allowed origin based on previous token
    responseBuilder.getAccessToken().audience(accessToken.getAudience());
    responseBuilder.getAccessToken().setAllowedOrigins(accessToken.getAllowedOrigins());

    boolean useRefreshToken = targetClientConfig.isUseRefreshToken();
    if (useRefreshToken) {
      responseBuilder.generateRefreshToken();
    }

    if (org.keycloak.util.TokenUtil.isOIDCRequest(accessToken.getScope())) {
      responseBuilder.generateIDToken().generateAccessTokenHash();
    }

    checkAndBindMtlsHoKToken(event, responseBuilder, useRefreshToken);

    return responseBuilder.build();
  }

  /**
   * Same approach as Keycloak's refresh grant: reuse the client session the caller's token was
   * issued from, with the scopes of that token. If the user session has no valid client session for
   * the target client, attach one to it the way token exchange does, from an authentication session
   * carrying the default scopes plus the optional scopes of the caller's token.
   */
  private ClientSessionContext getClientSessionContext(UserSessionModel userSession) {
    AuthenticatedClientSessionModel clientSession =
        userSession.getAuthenticatedClientSessionByClient(targetClient.getId());
    if (clientSession != null
        && AuthenticationManager.isClientSessionValid(
            realm, targetClient, userSession, clientSession)) {
      return DefaultClientSessionContext.fromClientSessionAndScopeParameter(
          clientSession, accessToken.getScope(), session);
    }
    return org.keycloak.protocol.oidc.TokenManager.attachAuthenticationSession(
        session, userSession, getAuthSession(getScopeIds()));
  }

  // Extracted from Keycloak in TokenEndpoint
  private void checkAndBindMtlsHoKToken(
      EventBuilder event, AccessTokenResponseBuilder responseBuilder, boolean useRefreshToken) {
    // KEYCLOAK-6771 Certificate Bound Token
    // https://tools.ietf.org/html/draft-ietf-oauth-mtls-08#section-3
    if (targetClientConfig.isUseMtlsHokToken()) {
      AccessToken.Confirmation confirmation =
          MtlsHoKTokenUtil.bindTokenWithClientCertificate(
              session.getContext().getHttpRequest(), session);
      if (confirmation != null) {
        responseBuilder.getAccessToken().setConfirmation(confirmation);
        if (useRefreshToken) {
          responseBuilder.getRefreshToken().setConfirmation(confirmation);
        }
      } else {
        event.error(Errors.INVALID_REQUEST);
        throw new NotFoundException("Client Certification missing for MTLS HoK Token Binding");
      }
    }
  }

  private Set<String> getScopeIds() {
    // Get all default scopes
    Map<String, ClientScopeModel> defaultClientScopes = targetClient.getClientScopes(true);
    // Get all optional scopes
    Map<String, ClientScopeModel> optionalClientScopes = targetClient.getClientScopes(false);
    Set<String> clientScopeIds =
        defaultClientScopes.values().stream()
            .map(ClientScopeModel::getId)
            .collect(Collectors.toSet());

    // Add optional scopes only if part of previous token
    Set<String> accessTokenScopes = Set.of(accessToken.getScope().split(" "));
    optionalClientScopes.values().stream()
        .filter(cs -> accessTokenScopes.contains(cs.getName()))
        .map(ClientScopeModel::getId)
        .forEach(clientScopeIds::add);

    return clientScopeIds;
  }

  private AuthenticationSessionModel getAuthSession(Set<String> clientScopeIds) {
    RootAuthenticationSessionModel rootAuthSession =
        new AuthenticationSessionManager(session).createAuthenticationSession(realm, false);
    AuthenticationSessionModel authSession =
        rootAuthSession.createAuthenticationSession(targetClient);

    authSession.setAuthenticatedUser(user);
    authSession.setProtocol(OIDCLoginProtocol.LOGIN_PROTOCOL);
    authSession.setClientNote(
        OIDCLoginProtocol.ISSUER,
        Urls.realmIssuer(session.getContext().getUri().getBaseUri(), realm.getName()));
    authSession.setClientNote(OIDCLoginProtocol.SCOPE_PARAM, accessToken.getScope());
    authSession.setClientScopes(clientScopeIds);

    return authSession;
  }
}

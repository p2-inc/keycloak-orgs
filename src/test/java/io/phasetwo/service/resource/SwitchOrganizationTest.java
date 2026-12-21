package io.phasetwo.service.resource;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static io.phasetwo.service.Helpers.deleteUser;
import static io.phasetwo.service.Orgs.ACTIVE_ORGANIZATION;
import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalToIgnoringCase;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.phasetwo.client.openapi.model.OrganizationRepresentation;
import io.phasetwo.service.AbstractOrganizationTest;
import io.phasetwo.service.representation.OrganizationsConfig;
import io.restassured.response.Response;
import jakarta.ws.rs.core.Response.Status;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * {@code PUT /realms/{realm}/users/switch-organization}: the default response is a token set on the
 * caller's own user session, {@code tokens=false} only switches, and DPoP-bound callers get no
 * tokens.
 */
class SwitchOrganizationTest extends AbstractOrganizationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String CLIENT_ID = "switch-org-ui";
  private static final String USERNAME = "switch-org-user";
  private static final String PASSWORD = "password";

  private String memberOrgId;
  private String otherMemberOrgId;
  private String nonMemberOrgId;
  private String userId;
  private String clientUuid;

  @BeforeEach
  void setUp() throws Exception {
    memberOrgId = createOrganization(new OrganizationRepresentation().name("switch-org-a")).getId();
    otherMemberOrgId =
        createOrganization(new OrganizationRepresentation().name("switch-org-b")).getId();
    nonMemberOrgId =
        createOrganization(new OrganizationRepresentation().name("switch-org-c")).getId();

    UserRepresentation user = createUserWithCredentials(keycloak, REALM, USERNAME, PASSWORD);
    userId = user.getId();
    assertThat(
        putRequest("pass", memberOrgId, "members", userId).getStatusCode(),
        is(Status.CREATED.getStatusCode()));
    assertThat(
        putRequest("pass", otherMemberOrgId, "members", userId).getStatusCode(),
        is(Status.CREATED.getStatusCode()));

    ClientRepresentation client = new ClientRepresentation();
    client.setClientId(CLIENT_ID);
    client.setProtocol("openid-connect");
    client.setPublicClient(true);
    client.setDirectAccessGrantsEnabled(true);
    client.setStandardFlowEnabled(true);
    client.setRedirectUris(List.of("*"));
    client.setWebOrigins(List.of("*"));
    try (jakarta.ws.rs.core.Response created = keycloak.realm(REALM).clients().create(client)) {
      assertThat(created.getStatus(), is(Status.CREATED.getStatusCode()));
    }
    clientUuid = keycloak.realm(REALM).clients().findByClientId(CLIENT_ID).get(0).getId();
  }

  @AfterEach
  void tearDown() {
    if (clientUuid != null) keycloak.realm(REALM).clients().get(clientUuid).remove();
    if (userId != null) deleteUser(keycloak, REALM, userId);
    for (String id : new String[] {memberOrgId, otherMemberOrgId, nonMemberOrgId}) {
      if (id != null) deleteOrganization(id);
    }
  }

  @Test
  void tokensFalseSwitchesWithoutIssuingTokens() throws Exception {
    String accessToken = login().get("access_token").asText();
    assertThat(sessionCount(), is(1));

    Response response =
        given()
            .auth()
            .oauth2(accessToken)
            .contentType("application/json")
            .queryParam("tokens", false)
            .body(switchBody(otherMemberOrgId))
            .put(switchUrl());

    assertThat(response.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));
    assertThat(response.body().asString(), is(emptyString()));
    assertThat(activeOrganization(), is(otherMemberOrgId));
    assertThat(sessionCount(), is(1));
  }

  @Test
  void defaultResponseIssuesTokensOnCallersSession() throws Exception {
    JsonNode login = login();
    String accessToken = login.get("access_token").asText();
    String sid = claims(accessToken).get("sid").asText();
    assertThat(sessionCount(), is(1));

    Response response = bearerSwitch(accessToken, otherMemberOrgId);

    assertThat(response.getStatusCode(), is(Status.OK.getStatusCode()));
    JsonNode tokens = MAPPER.readTree(response.body().asString());
    assertThat(tokens.get("access_token"), notNullValue());
    assertThat(tokens.get("refresh_token"), notNullValue());
    assertThat(tokens.get("id_token"), notNullValue());
    assertThat(claims(tokens.get("access_token").asText()).get("sid").asText(), is(sid));
    assertThat(claims(tokens.get("refresh_token").asText()).get("sid").asText(), is(sid));
    assertThat(claims(tokens.get("id_token").asText()).get("sid").asText(), is(sid));
    assertThat(activeOrganization(), is(otherMemberOrgId));
    assertThat(sessionCount(), is(1));
    assertThat(keycloak.realm(REALM).users().get(userId).getUserSessions().get(0).getId(), is(sid));

    // the returned refresh token works, and stays on the same session
    Response refreshed = refresh(tokens.get("refresh_token").asText());
    assertThat(refreshed.getStatusCode(), is(Status.OK.getStatusCode()));
    JsonNode refreshedTokens = MAPPER.readTree(refreshed.body().asString());
    assertThat(claims(refreshedTokens.get("access_token").asText()).get("sid").asText(), is(sid));
    assertThat(sessionCount(), is(1));

    // ending the caller's session ends the tokens the switch returned
    keycloak.realm(REALM).deleteSession(sid, false);
    assertThat(sessionCount(), is(0));
    assertThat(
        refresh(refreshedTokens.get("refresh_token").asText()).getStatusCode(),
        is(Status.BAD_REQUEST.getStatusCode()));
  }

  @Test
  void endedSessionIsRefused() throws Exception {
    String accessToken = login().get("access_token").asText();
    String sid = claims(accessToken).get("sid").asText();
    keycloak.realm(REALM).deleteSession(sid, false);
    assertThat(sessionCount(), is(0));

    Response response = bearerSwitch(accessToken, otherMemberOrgId);
    assertThat(response.getStatusCode(), is(Status.UNAUTHORIZED.getStatusCode()));

    Response noTokens =
        given()
            .auth()
            .oauth2(accessToken)
            .contentType("application/json")
            .queryParam("tokens", false)
            .body(switchBody(otherMemberOrgId))
            .put(switchUrl());
    assertThat(noTokens.getStatusCode(), is(Status.UNAUTHORIZED.getStatusCode()));

    assertThat(activeOrganization(), is(nullValue()));
    assertThat(sessionCount(), is(0));
  }

  @Test
  void dpopBoundCallerGetsNoTokens() throws Exception {
    KeyPair keyPair = DPoPProofs.newKeyPair();
    String tokenUrl = tokenUrl();
    Response login =
        given()
            .header("DPoP", DPoPProofs.proof(keyPair, "POST", tokenUrl, null))
            .formParam("grant_type", "password")
            .formParam("client_id", CLIENT_ID)
            .formParam("username", USERNAME)
            .formParam("password", PASSWORD)
            .formParam("scope", "openid")
            .post(tokenUrl);
    assertThat(login.getStatusCode(), is(Status.OK.getStatusCode()));
    JsonNode body = MAPPER.readTree(login.body().asString());
    assertThat(body.get("token_type").asText(), equalToIgnoringCase("DPoP"));
    String accessToken = body.get("access_token").asText();
    assertThat(claims(accessToken).path("cnf").path("jkt").asText(null), notNullValue());
    assertThat(sessionCount(), is(1));

    String url = switchUrl();
    Response response =
        given()
            .header("Authorization", "DPoP " + accessToken)
            .header("DPoP", DPoPProofs.proof(keyPair, "PUT", url, accessToken))
            .contentType("application/json")
            .body(switchBody(otherMemberOrgId))
            .put(url);

    assertThat(response.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));
    assertThat(response.body().asString(), is(emptyString()));
    assertThat(activeOrganization(), is(otherMemberOrgId));
    assertThat(sessionCount(), is(1));
  }

  @Test
  void nonMemberIsRefused() throws Exception {
    String accessToken = login().get("access_token").asText();

    Response response = bearerSwitch(accessToken, nonMemberOrgId);
    assertThat(response.getStatusCode(), is(Status.UNAUTHORIZED.getStatusCode()));

    Response noTokens =
        given()
            .auth()
            .oauth2(accessToken)
            .contentType("application/json")
            .queryParam("tokens", false)
            .body(switchBody(nonMemberOrgId))
            .put(switchUrl());
    assertThat(noTokens.getStatusCode(), is(Status.UNAUTHORIZED.getStatusCode()));

    assertThat(activeOrganization(), is(nullValue()));
    assertThat(sessionCount(), is(1));
  }

  @Test
  void tokenWithoutUserSessionKeepsThePreviousBehavior() throws Exception {
    // a service account token is not tied to a user session (no sid): tokens on a new session, as
    // before this change (deprecated, https://github.com/p2-inc/keycloak-orgs/issues/536)
    String saClientId = "switch-org-sa";
    ClientRepresentation sa = new ClientRepresentation();
    sa.setClientId(saClientId);
    sa.setProtocol("openid-connect");
    sa.setPublicClient(false);
    sa.setSecret("switch-org-secret");
    sa.setServiceAccountsEnabled(true);
    sa.setStandardFlowEnabled(false);
    try (jakarta.ws.rs.core.Response created = keycloak.realm(REALM).clients().create(sa)) {
      assertThat(created.getStatus(), is(Status.CREATED.getStatusCode()));
    }
    String saUuid = keycloak.realm(REALM).clients().findByClientId(saClientId).get(0).getId();
    try {
      String saUserId = keycloak.realm(REALM).clients().get(saUuid).getServiceAccountUser().getId();
      assertThat(
          putRequest("pass", memberOrgId, "members", saUserId).getStatusCode(),
          is(Status.CREATED.getStatusCode()));

      Response login =
          given()
              .formParam("grant_type", "client_credentials")
              .formParam("client_id", saClientId)
              .formParam("client_secret", "switch-org-secret")
              .post(tokenUrl());
      assertThat(login.getStatusCode(), is(Status.OK.getStatusCode()));
      String accessToken = MAPPER.readTree(login.body().asString()).get("access_token").asText();
      assertThat(claims(accessToken).get("sid"), is(nullValue()));

      Response response = bearerSwitch(accessToken, memberOrgId);
      assertThat(response.getStatusCode(), is(Status.OK.getStatusCode()));
      assertThat(
          MAPPER.readTree(response.body().asString()).get("access_token").asText().isEmpty(),
          is(false));
      assertThat(activeOrganizationOf(saUserId), is(memberOrgId));

      Response noTokens =
          given()
              .auth()
              .oauth2(accessToken)
              .contentType("application/json")
              .queryParam("tokens", false)
              .body(switchBody(memberOrgId))
              .put(switchUrl());
      assertThat(noTokens.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));
      assertThat(activeOrganizationOf(saUserId), is(memberOrgId));
    } finally {
      keycloak.realm(REALM).clients().get(saUuid).remove();
    }
  }

  @Test
  void realmSettingStopsTokenResponse() throws Exception {
    assertThat(orgsConfig().getSwitchOrganizationTokens(), is(true));
    String accessToken = login().get("access_token").asText();
    try {
      setSwitchOrganizationTokens(false);
      assertThat(orgsConfig().getSwitchOrganizationTokens(), is(false));

      // without tokens=false, the realm setting still makes it a plain switch
      Response response = bearerSwitch(accessToken, otherMemberOrgId);
      assertThat(response.getStatusCode(), is(Status.NO_CONTENT.getStatusCode()));
      assertThat(response.body().asString(), is(emptyString()));
      assertThat(activeOrganization(), is(otherMemberOrgId));
      assertThat(sessionCount(), is(1));

      // a config update that leaves the field out keeps the setting
      OrganizationsConfig unrelated = orgsConfig();
      unrelated.setSwitchOrganizationTokens(null);
      assertThat(
          putRequest(unrelated, orgsConfigUrl()).getStatusCode(), is(Status.OK.getStatusCode()));
      assertThat(orgsConfig().getSwitchOrganizationTokens(), is(false));
      assertThat(
          bearerSwitch(accessToken, memberOrgId).getStatusCode(),
          is(Status.NO_CONTENT.getStatusCode()));
    } finally {
      setSwitchOrganizationTokens(true);
    }
    assertThat(
        bearerSwitch(accessToken, otherMemberOrgId).getStatusCode(), is(Status.OK.getStatusCode()));
  }

  private void setSwitchOrganizationTokens(boolean enabled) throws Exception {
    OrganizationsConfig config = orgsConfig();
    config.setSwitchOrganizationTokens(enabled);
    assertThat(putRequest(config, orgsConfigUrl()).getStatusCode(), is(Status.OK.getStatusCode()));
  }

  private OrganizationsConfig orgsConfig() throws Exception {
    Response response = getRequest(keycloak, orgsConfigUrl());
    assertThat(response.getStatusCode(), is(Status.OK.getStatusCode()));
    return MAPPER.readValue(response.body().asString(), OrganizationsConfig.class);
  }

  private static String orgsConfigUrl() {
    return getAuthUrl() + "/realms/" + REALM + "/orgs/config";
  }

  private JsonNode login() throws Exception {
    Response response =
        given()
            .formParam("grant_type", "password")
            .formParam("client_id", CLIENT_ID)
            .formParam("username", USERNAME)
            .formParam("password", PASSWORD)
            .formParam("scope", "openid")
            .post(tokenUrl());
    assertThat(response.getStatusCode(), is(Status.OK.getStatusCode()));
    return MAPPER.readTree(response.body().asString());
  }

  private Response refresh(String refreshToken) {
    return given()
        .formParam("grant_type", "refresh_token")
        .formParam("client_id", CLIENT_ID)
        .formParam("refresh_token", refreshToken)
        .post(tokenUrl());
  }

  private Response bearerSwitch(String accessToken, String orgId) {
    return given()
        .auth()
        .oauth2(accessToken)
        .contentType("application/json")
        .body(switchBody(orgId))
        .put(switchUrl());
  }

  private static Map<String, String> switchBody(String orgId) {
    return Map.of("id", orgId);
  }

  private static String switchUrl() {
    return getAuthUrl() + "/realms/" + REALM + "/users/switch-organization";
  }

  private static String tokenUrl() {
    return getAuthUrl() + "/realms/" + REALM + "/protocol/openid-connect/token";
  }

  private int sessionCount() {
    return keycloak.realm(REALM).users().get(userId).getUserSessions().size();
  }

  private String activeOrganization() {
    return activeOrganizationOf(userId);
  }

  private String activeOrganizationOf(String id) {
    UserResource user = keycloak.realm(REALM).users().get(id);
    Map<String, List<String>> attributes = user.toRepresentation().getAttributes();
    if (attributes == null || !attributes.containsKey(ACTIVE_ORGANIZATION)) return null;
    List<String> values = attributes.get(ACTIVE_ORGANIZATION);
    assertThat(values, hasSize(1));
    return values.get(0);
  }

  private static JsonNode claims(String jwt) throws Exception {
    return MAPPER.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
  }
}

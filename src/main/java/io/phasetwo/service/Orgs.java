package io.phasetwo.service;

public class Orgs {

  public static final String ORG_DOMAIN_CONFIG_KEY =
      "home.idp.discovery.domains"; // also the default in sven-torben impl
  public static final String ORG_OWNER_CONFIG_KEY = "home.idp.discovery.org";
  public static final String FIELD_ORG_ID = "org_id";
  public static final String ORG_AUTH_FLOW_ALIAS = "post org broker login";
  // Keycloak's built-in first broker login flow
  // (DefaultAuthenticationFlows.FIRST_BROKER_LOGIN_FLOW)
  public static final String FIRST_BROKER_LOGIN_FLOW_ALIAS = "first broker login";
  public static final String ORG_DEFAULT_POST_BROKER_FLOW_KEY =
      "_providerConfig.orgs.defaults.postBrokerFlow";
  public static final String ORG_DEFAULT_SYNC_MODE_KEY = "_providerConfig.orgs.defaults.syncMode";
  public static final String ACTIVE_ORGANIZATION = "org.ro.active";
  public static final String KC_ORGS_SKIP_MIGRATION = System.getenv("KC_ORGS_SKIP_MIGRATION");
  public static final int KC_ORGS_MIGRATION_BATCH_SIZE =
      Integer.parseInt(System.getenv().getOrDefault("KC_ORGS_MIGRATION_BATCH_SIZE", "500"));
  public static final String ORG_BROWSER_AUTH_FLOW_ALIAS = "Org Browser Flow";
  public static final String ORG_DIRECT_GRANT_AUTH_FLOW_ALIAS = "Org Direct Grant Flow";
  public static final String IDP_VALIDATE_FLOW_ALIAS = "idp validate";
  public static final String ORG_CONFIG_CREATE_ADMIN_USER_KEY =
      "_providerConfig.orgs.config.createAdminUser";
  public static final String ORG_CONFIG_SHARED_IDPS_KEY = "_providerConfig.orgs.config.sharedIdps";
  public static final String ORG_CONFIG_MULTIPLE_IDPS_KEY =
      "_providerConfig.orgs.config.multipleIdps";
  public static final String ORG_CONFIG_VALIDATE_IDP_KEY =
      "_providerConfig.orgs.config.validateIdp";
  public static final String ORG_CONFIG_PORTAL_LINK_EXPIRATION_KEY =
      "_providerConfig.orgs.portalLink.expirationInSecs";
  public static final String ORG_CONFIG_DEFAULT_APPLICATION_URI =
      "_providerConfig.orgs.config.defaultApplicationUri";
  public static final String ORG_CONFIG_SCIM_ENABLED_KEY =
      "_providerConfig.orgs.config.scimEnabled";
  public static final String ORG_CONFIG_SWITCH_ORGANIZATION_TOKENS_KEY =
      "_providerConfig.orgs.config.switchOrganizationTokens";
  public static final String ORG_VALIDATION_PENDING_CONFIG_KEY =
      "home.idp.discovery.validationPending";
  public static final String ORG_SHARED_IDP_KEY = "home.idp.discovery.shared";
  public static final String ORG_DNS_RECORD_KEY = "_providerConfig.orgs.dnsRecordKey";

  public static final String REQUIRE_VERIFIED_DOMAIN = "requireVerifiedDomain";
  public static final String REQUIRE_VALID_EMAIL = "requireValidEmail";
  public static final String SET_USER_IN_CONTEXT = "setUserInContext";
}

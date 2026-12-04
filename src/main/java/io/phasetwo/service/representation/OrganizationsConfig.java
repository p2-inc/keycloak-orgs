package io.phasetwo.service.representation;

import com.fasterxml.jackson.annotation.JsonProperty;

public class OrganizationsConfig {
  @JsonProperty("createAdminUserEnabled")
  private boolean createAdminUser = true;

  @JsonProperty("sharedIdpsEnabled")
  private boolean sharedIdps = false;

  @JsonProperty("multipleIdpsEnabled")
  private boolean multipleIdps = false;

  @JsonProperty("validateIdpEnabled")
  private boolean validateIdp = false;

  @JsonProperty("expirationInSecs")
  private int expirationInSecs = 86400; // 1 day

  @JsonProperty("defaultApplicationUri")
  private String defaultApplicationUri = null;

  @JsonProperty("scimEnabled")
  private boolean scimEnabled = false;

  /**
   * Whether {@code PUT /users/switch-organization} may return tokens. Deprecated behavior: set to
   * {@code false} to opt into the next major version's behavior now (always {@code 204}). Nullable
   * so that a config update that leaves the field out keeps the realm's current setting.
   */
  @JsonProperty("switchOrganizationTokensEnabled")
  private Boolean switchOrganizationTokens = null;

  public boolean isCreateAdminUser() {
    return createAdminUser;
  }

  public void setCreateAdminUser(boolean createAdminUser) {
    this.createAdminUser = createAdminUser;
  }

  public boolean isSharedIdps() {
    return sharedIdps;
  }

  public void setSharedIdps(boolean sharedIdps) {
    this.sharedIdps = sharedIdps;
  }

  public boolean isMultipleIdps() {
    return multipleIdps;
  }

  public void setMultipleIdps(boolean multipleIdps) {
    this.multipleIdps = multipleIdps;
  }

  public boolean isValidateIdp() {
    return validateIdp;
  }

  public void setValidateIdp(boolean validateIdp) {
    this.validateIdp = validateIdp;
  }

  public int getExpirationInSecs() {
    return expirationInSecs;
  }

  public void setExpirationInSecs(int expirationInSecs) {
    this.expirationInSecs = expirationInSecs;
  }

  public String getDefaultApplicationUri() {
    return defaultApplicationUri;
  }

  public void setDefaultApplicationUri(String defaultApplicationUri) {
    this.defaultApplicationUri = defaultApplicationUri;
  }

  public boolean isScimEnabled() {
    return scimEnabled;
  }

  public void setScimEnabled(boolean scimEnabled) {
    this.scimEnabled = scimEnabled;
  }

  public Boolean getSwitchOrganizationTokens() {
    return switchOrganizationTokens;
  }

  public void setSwitchOrganizationTokens(Boolean switchOrganizationTokens) {
    this.switchOrganizationTokens = switchOrganizationTokens;
  }
}

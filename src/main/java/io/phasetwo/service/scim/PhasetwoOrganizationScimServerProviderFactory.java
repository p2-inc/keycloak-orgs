package io.phasetwo.service.scim;

import com.google.auto.service.AutoService;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProvider;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProviderFactory;
import org.keycloak.Config.Scope;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

@AutoService(OrganizationScimServerProviderFactory.class)
public class PhasetwoOrganizationScimServerProviderFactory
    implements OrganizationScimServerProviderFactory {

  /**
   * keycloak-scim-server registers its own provider for Keycloak organizations as "default". This
   * factory used to share that id, so only one of the two survived and which one depended on the
   * order the provider jars were loaded. When the Keycloak organizations provider won, every
   * organization SCIM request answered 404 "Organization not found".
   */
  public static final String PROVIDER_ID = "phasetwo";

  @Override
  public String getId() {
    return PROVIDER_ID;
  }

  /**
   * Makes this the default organization SCIM provider. With more than one provider and none
   * configured, Keycloak chooses the one with the highest order above 0.
   */
  @Override
  public int order() {
    return 100;
  }

  @Override
  public OrganizationScimServerProvider create(KeycloakSession session) {
    return new PhasetwoOrganizationScimServerProvider(session);
  }

  @Override
  public void init(Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public void close() {}
}

package io.phasetwo.service.storage.ldap;

import static org.keycloak.provider.ProviderConfigProperty.LIST_TYPE;
import static org.keycloak.provider.ProviderConfigProperty.STRING_TYPE;

import com.google.auto.service.AutoService;
import java.util.List;
import org.keycloak.component.ComponentModel;
import org.keycloak.component.ComponentValidationException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.storage.UserStorageProviderModel;
import org.keycloak.storage.ldap.LDAPStorageProvider;
import org.keycloak.storage.ldap.mappers.AbstractLDAPStorageMapperFactory;
import org.keycloak.storage.ldap.mappers.LDAPStorageMapperFactory;

@AutoService(LDAPStorageMapperFactory.class)
public class OrganizationMembershipMapperFactory extends AbstractLDAPStorageMapperFactory {
  public static final String PROVIDER_ID = "phasetwo-organization-membership-ldap-mapper";
  public static final String LDAP_ATTRIBUTE = "ldap.attribute";
  public static final String MATCH_BY = "organization.match.by";
  public static final String ORGANIZATION_ROLES = "organization.roles";
  public static final String MANAGED_ORGANIZATION_IDS = "managed.organization.ids";

  private static final String LDAP_ATTRIBUTE_LABEL = "LDAP attribute";
  private static final String NAME = "name";
  private static final String ID = "id";
  private static final List<String> MATCH_OPTIONS = List.of(NAME, ID);

  @Override
  public String getId() {
    return PROVIDER_ID;
  }

  @Override
  public String getHelpText() {
    return "Map LDAP attribute values to Phase Two organization memberships on user import and"
               + " sync.";
  }

  @Override
  public List<ProviderConfigProperty> getConfigProperties() {
    ProviderConfigProperty matchBy =
        createConfigProperty(
            MATCH_BY,
            "Match organization by",
            "Match each LDAP attribute value to an existing organization name or ID in this realm.",
            LIST_TYPE,
            MATCH_OPTIONS);
    matchBy.setDefaultValue(NAME);
    return List.of(
        createConfigProperty(
            LDAP_ATTRIBUTE,
            LDAP_ATTRIBUTE_LABEL,
            "LDAP user attribute containing organization names or IDs. Use an attribute controlled"
                + " by directory administrators.",
            STRING_TYPE,
            null,
            true),
        matchBy,
        createConfigProperty(
            ORGANIZATION_ROLES,
            "Organization roles",
            "Optional comma-separated names of existing roles to grant in each matched"
                + " organization.",
            STRING_TYPE,
            null),
        createConfigProperty(
            MANAGED_ORGANIZATION_IDS,
            "LDAP-managed organization IDs",
            "Optional comma-separated IDs of organizations whose memberships, including manual"
                + " grants, LDAP can remove on user sync. Leave empty to preserve memberships.",
            STRING_TYPE,
            null));
  }

  @Override
  public void validateConfiguration(
      KeycloakSession session, RealmModel realm, ComponentModel model) {
    checkMandatoryConfigAttribute(LDAP_ATTRIBUTE, LDAP_ATTRIBUTE_LABEL, model);
    if (!MATCH_OPTIONS.contains(model.get(MATCH_BY, NAME))) {
      throw new ComponentValidationException("Match organization by must be name or id.");
    }
    ComponentModel parent = realm.getComponent(model.getParentId());
    if (parent == null || !new UserStorageProviderModel(parent).isImportEnabled()) {
      throw new ComponentValidationException("Enable Import Users on the LDAP provider.");
    }
  }

  @Override
  protected OrganizationMembershipMapper createMapper(
      ComponentModel model, LDAPStorageProvider ldapProvider) {
    return new OrganizationMembershipMapper(
        model, ldapProvider, ID.equals(model.get(MATCH_BY, NAME)));
  }
}

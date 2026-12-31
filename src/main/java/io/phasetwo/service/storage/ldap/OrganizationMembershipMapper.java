package io.phasetwo.service.storage.ldap;

import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.LDAP_ATTRIBUTE;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.MANAGED_ORGANIZATION_IDS;
import static io.phasetwo.service.storage.ldap.OrganizationMembershipMapperFactory.ORGANIZATION_ROLES;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.model.OrganizationRoleModel;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.storage.ldap.LDAPStorageProvider;
import org.keycloak.storage.ldap.idm.model.LDAPObject;
import org.keycloak.storage.ldap.idm.query.internal.LDAPQuery;
import org.keycloak.storage.ldap.mappers.AbstractLDAPStorageMapper;

@JBossLog
class OrganizationMembershipMapper extends AbstractLDAPStorageMapper {
  private final String ldapAttribute;
  private final boolean matchById;
  private final Set<String> roleNames;
  private final Set<String> managedOrganizationIds;

  OrganizationMembershipMapper(
      ComponentModel model, LDAPStorageProvider ldapProvider, boolean matchById) {
    super(model, ldapProvider);
    this.ldapAttribute = model.get(LDAP_ATTRIBUTE, "").strip();
    this.matchById = matchById;
    this.roleNames = commaSeparatedValues(model.get(ORGANIZATION_ROLES, ""));
    this.managedOrganizationIds = commaSeparatedValues(model.get(MANAGED_ORGANIZATION_IDS, ""));
  }

  @Override
  public void beforeLDAPQuery(LDAPQuery query) {
    if (!ldapAttribute.isEmpty()) {
      query.addReturningLdapAttribute(ldapAttribute);
    }
  }

  @Override
  public void onImportUserFromLDAP(
      LDAPObject ldapUser, UserModel user, RealmModel realm, boolean isCreate) {
    if (!ldapProvider.getModel().isImportEnabled() || ldapAttribute.isEmpty()) {
      return;
    }
    Set<String> values = ldapUser.getAttributeAsSet(ldapAttribute);
    if (values == null || values.isEmpty()) {
      return;
    }

    OrganizationProvider organizations =
        ldapProvider.getSession().getProvider(OrganizationProvider.class);
    Set<String> matchedIds = new HashSet<>();
    for (String value : values) {
      OrganizationModel organization =
          matchById
              ? organizations.getOrganizationById(realm, value)
              : organizations.getOrganizationByName(realm, value);
      if (organization == null) {
        log.warnf(
            "LDAP mapper '%s' skipped an unmatched organization value in realm '%s'",
            mapperModel.getName(), realm.getName());
        continue;
      }
      if (matchedIds.add(organization.getId())) {
        organization.grantMembership(user);
        grantRoles(organization, user);
      }
    }

    if (!isCreate && ldapUser.isRangeCompleteForAllAttributes()) {
      for (String id : managedOrganizationIds) {
        if (!matchedIds.contains(id)) {
          OrganizationModel organization = organizations.getOrganizationById(realm, id);
          if (organization != null) {
            organization.revokeMembership(user);
          }
        }
      }
    }
  }

  private void grantRoles(OrganizationModel organization, UserModel user) {
    for (String roleName : roleNames) {
      OrganizationRoleModel role = organization.getRoleByName(roleName);
      if (role == null) {
        log.warnf("Organization '%s' has no LDAP-mapped role '%s'", organization.getId(), roleName);
      } else {
        role.grantRole(user);
      }
    }
  }

  @Override
  public UserModel proxy(LDAPObject ldapUser, UserModel delegate, RealmModel realm) {
    return delegate;
  }

  @Override
  public void onRegisterUserToLDAP(LDAPObject ldapUser, UserModel user, RealmModel realm) {}

  private static Set<String> commaSeparatedValues(String value) {
    return Arrays.stream(value.split(","))
        .map(String::strip)
        .filter(part -> !part.isEmpty())
        .collect(Collectors.toSet());
  }
}

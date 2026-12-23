package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.KC_ORGS_MIGRATION_BATCH_SIZE;
import static io.phasetwo.service.Orgs.KC_ORGS_SKIP_MIGRATION;
import static io.phasetwo.service.Orgs.ORG_CONFIG_CREATE_ADMIN_USER_KEY;
import static io.phasetwo.service.resource.OrganizationAdminAuth.DEFAULT_ORG_ROLES;
import static io.phasetwo.service.resource.OrganizationAdminAuth.DEFAULT_ORG_ROLES_DESC;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ORG_ROLE_DELETE_ORGANIZATION;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ROLE_CREATE_ORGANIZATION;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ROLE_MANAGE_ORGANIZATION;
import static io.phasetwo.service.resource.OrganizationAdminAuth.ROLE_VIEW_ORGANIZATION;

import com.google.auto.service.AutoService;
import com.google.common.base.Strings;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.util.IdentityProviders;
import io.phasetwo.service.util.IdpInitiatedClientPairing;
import io.phasetwo.service.util.MembershipEvents;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.AdminRoles;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.provider.ProviderEvent;
import org.keycloak.services.managers.RealmManager;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/** */
@JBossLog
@AutoService(RealmResourceProviderFactory.class)
public class OrganizationResourceProviderFactory implements RealmResourceProviderFactory {

  public static final String ID = "orgs";

  /** Followed by the ID of the organization, in lowercase. */
  public static final String DEFAULT_ADMIN_USERNAME_PREFIX = "org-admin-";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public void close() {}

  @Override
  public OrganizationResourceProvider create(KeycloakSession session) {
    log.debug("OrganizationResourceProviderFactory::create");
    return new OrganizationResourceProvider(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {

    log.debug("OrganizationResourceProviderFactory::postInit");

    factory.register(
        (ProviderEvent event) -> {
          if (event instanceof RealmModel.RealmPostCreateEvent) {
            log.debug("RealmPostCreateEvent");
            realmPostCreate((RealmModel.RealmPostCreateEvent) event);
          } else if (event instanceof PostMigrationEvent) {
            log.debug("PostMigrationEvent");
            if (KC_ORGS_SKIP_MIGRATION == null) {
              log.info("initializing organization roles following migration");
              KeycloakModelUtils.runJobInTransaction(factory, this::initRoles);
              migrateOrganizationWithNewDefaultRolesBatched(factory, ORG_ROLE_DELETE_ORGANIZATION);
            }
          } else if (event instanceof RealmModel.RealmRemovedEvent) {
            log.debug("RealmRemovedEvent");
            realmRemoved((RealmModel.RealmRemovedEvent) event);
          } else if (event instanceof UserModel.UserRemovedEvent) {
            log.debug("UserRemovedEvent");
            userRemoved((UserModel.UserRemovedEvent) event);
          } else if (event instanceof OrganizationModel.OrganizationCreationEvent) {
            log.debug("OrganizationCreationEvent");
            organizationCreation((OrganizationModel.OrganizationCreationEvent) event);
          } else if (event instanceof OrganizationModel.OrganizationRemovedEvent) {
            log.debug("OrganizationRemovedEvent");
            organizationRemoved((OrganizationModel.OrganizationRemovedEvent) event);
          } else if (event instanceof RealmModel.IdentityProviderRemovedEvent idpRemoved) {
            log.debug("IdentityProviderRemovedEvent");
            IdpInitiatedClientPairing.identityProviderRemoved(
                idpRemoved.getKeycloakSession(),
                idpRemoved.getRealm(),
                idpRemoved.getRemovedIdentityProvider());
          } else if (event instanceof ClientModel.ClientRemovedEvent clientRemoved) {
            log.debug("ClientRemovedEvent");
            IdpInitiatedClientPairing.clientRemoved(
                clientRemoved.getKeycloakSession(), clientRemoved.getClient());
          }
        });
  }

  private void initRoles(KeycloakSession session) {
    log.debug("OrganizationResourceProviderFactory::initRoles");

    RealmManager manager = new RealmManager(session);
    session
        .realms()
        .getRealmsStream()
        .forEach(
            realm -> {
              ClientModel client = realm.getMasterAdminClient();
              if (client.getRole(ROLE_VIEW_ORGANIZATION) == null
                  || client.getRole(ROLE_MANAGE_ORGANIZATION) == null
                  || client.getRole(ROLE_CREATE_ORGANIZATION) == null) {
                addMasterAdminRoles(manager, realm);
              }
              if (!realm.getName().equals(Config.getAdminRealm())) {
                client = realm.getClientByClientId(manager.getRealmAdminClientId(realm));
                if (client.getRole(ROLE_VIEW_ORGANIZATION) == null
                    || client.getRole(ROLE_MANAGE_ORGANIZATION) == null
                    || client.getRole(ROLE_CREATE_ORGANIZATION) == null) {
                  addRealmAdminRoles(manager, realm);
                }
              }
            });
  }

  private void migrateOrganizationWithNewDefaultRolesBatched(
      KeycloakSessionFactory factory, String roleName) {
    KeycloakModelUtils.runJobInTransaction(
        factory,
        session -> {
          // https://github.com/p2-inc/keycloak-orgs/issues/454
          long orphanCount =
              session.getProvider(OrganizationProvider.class).countOrphanedOrganizations();
          if (orphanCount > 0) {
            log.warnf(
                "%d organization(s) reference a realm that no longer exists and will be skipped during migration."
                    + " Consider cleaning up orphaned rows in the ORGANIZATION table.",
                orphanCount);
          }
        });
    log.infof(
        "Migrating missing org roles across all realms (batch size: %d)",
        KC_ORGS_MIGRATION_BATCH_SIZE);
    int[] batchCount = {KC_ORGS_MIGRATION_BATCH_SIZE};
    while (batchCount[0] == KC_ORGS_MIGRATION_BATCH_SIZE) {
      KeycloakModelUtils.runJobInTransaction(
          factory, session -> batchCount[0] = processOrgRoleMigrationBatch(session, roleName));
      log.infof("Migrated %d organizations with the added role %s...", batchCount[0], roleName);
    }
    log.info("Organization role migration complete");
  }

  private int processOrgRoleMigrationBatch(KeycloakSession session, String roleName) {
    final var orgs =
        session
            .getProvider(OrganizationProvider.class)
            .getOrganizationsMissingRole(roleName, KC_ORGS_MIGRATION_BATCH_SIZE);

    for (final var org : orgs) {
      OrganizationRoleModel role = org.addRole(roleName);
      role.setDescription(DEFAULT_ORG_ROLES_DESC.get(roleName));
      log.debugf("Added %s role to organization %s", roleName, org.getId());
    }
    return orgs.size();
  }

  private void realmPostCreate(RealmModel.RealmPostCreateEvent event) {
    RealmModel realm = event.getCreatedRealm();
    RealmManager manager = new RealmManager(event.getKeycloakSession());
    addMasterAdminRoles(manager, realm);
    if (!realm.getName().equals(Config.getAdminRealm())) addRealmAdminRoles(manager, realm);
  }

  private void addMasterAdminRoles(RealmManager manager, RealmModel realm) {

    RealmModel master = manager.getRealmByName(Config.getAdminRealm());
    RoleModel admin = master.getRole(AdminRoles.ADMIN);
    ClientModel client = realm.getMasterAdminClient();

    addRoles(client, admin);
  }

  private void addRealmAdminRoles(RealmManager manager, RealmModel realm) {

    ClientModel client = realm.getClientByClientId(manager.getRealmAdminClientId(realm));
    RoleModel admin = client.getRole(AdminRoles.REALM_ADMIN);

    addRoles(client, admin);
  }

  private void addRoles(ClientModel client, RoleModel parent) {

    String[] names = new String[] {ROLE_VIEW_ORGANIZATION, ROLE_MANAGE_ORGANIZATION};

    for (String name : names) {
      addRole(name, client, parent, true);
    }

    addRole(ROLE_CREATE_ORGANIZATION, client, parent, false);
  }

  private void addRole(String name, ClientModel client, RoleModel parent, boolean composite) {
    if (client.getRole(name) == null) {
      RoleModel role = client.addRole(name);
      role.setDescription("${role_" + name + "}");
      if (composite) parent.addCompositeRole(role);
    }
  }

  private void realmRemoved(RealmModel.RealmRemovedEvent event) {
    event
        .getKeycloakSession()
        .getProvider(OrganizationProvider.class)
        .removeOrganizations(event.getRealm());
  }

  private void userRemoved(UserModel.UserRemovedEvent event) {
    OrganizationProvider orgs = event.getKeycloakSession().getProvider(OrganizationProvider.class);
    // Without this, the workflow engine could create state for a user who no longer exists.
    MembershipEvents.runSuppressed(
        event.getKeycloakSession(),
        () ->
            orgs.getUserOrganizationsStream(event.getRealm(), event.getUser())
                .forEach(
                    org -> {
                      try {
                        org.revokeMembership(event.getUser());
                        org.getRolesByUserStream(event.getUser())
                            .forEach(r -> r.revokeRole(event.getUser()));
                      } catch (Exception e) {
                        log.warn("error removing user from org", e);
                      }
                    }));
  }

  private void organizationCreation(OrganizationModel.OrganizationCreationEvent event) {
    OrganizationModel org = event.getOrganization();

    // setup default roles
    for (Map.Entry<String, String> role : OrganizationAdminAuth.DEFAULT_ORG_ROLES_DESC.entrySet()) {
      OrganizationRoleModel r = org.addRole(role.getKey());
      r.setDescription(role.getValue());
    }

    var isCreateAdminUserConfigEnabled =
        event.getRealm().getAttribute(ORG_CONFIG_CREATE_ADMIN_USER_KEY, true);
    if (isCreateAdminUserConfigEnabled) {
      // create default admin user
      String adminUsername = getDefaultAdminUsername(org);
      UserModel user =
          event
              .getKeycloakSession()
              .users()
              .addUser(
                  event.getRealm(), KeycloakModelUtils.generateId(), adminUsername, true, false);
      user.setEnabled(true);
      user.setEmail(String.format("%s@noreply.phasetwo.io", adminUsername)); // todo dynamic email?
      user.setEmailVerified(true);
      user.setFirstName(getDisplayName(org));
      user.setLastName("Org Admin User");
      org.grantMembership(user);
      for (String role : DEFAULT_ORG_ROLES) {
        OrganizationRoleModel roleModel = org.getRoleByName(role);
        roleModel.grantRole(user);
      }
    }
  }

  private static String getDisplayName(OrganizationModel org) {
    return Strings.isNullOrEmpty(org.getDisplayName()) ? org.getName() : org.getDisplayName();
  }

  private void organizationRemoved(OrganizationModel.OrganizationRemovedEvent event) {
    // TODO anything else to do? does cascade take care of it?

    // remove the idp associations for this org
    OrganizationModel org = event.getOrganization();
    try {
      org.getIdentityProvidersStream()
          .forEach(
              idp -> {
                IdentityProviders.removeOrganization(org.getId(), idp);
                event.getKeycloakSession().identityProviders().update(idp);
              });
    } catch (Exception e) {
      log.warnf(
          "Couldn't remove identity providers on organizationRemoved. Likely because this follows a realmRemoved event. %s",
          e.getMessage());
    }

    // delete default admin user
    try {
      UserModel user =
          event
              .getKeycloakSession()
              .users()
              .getUserByUsername(
                  event.getRealm(), getDefaultAdminUsername(event.getOrganization()));
      if (user != null) {
        boolean removed = event.getKeycloakSession().users().removeUser(event.getRealm(), user);
        log.debugf(
            "User removed on deletion of org %s? %b", event.getOrganization().getId(), removed);
      } else {
        log.warnf(
            "Default org admin %s for org %s doesn't exist. Skipping deletion on org removal.",
            getDefaultAdminUsername(event.getOrganization()), event.getOrganization().getId());
      }
    } catch (Exception e) {
      log.warnf(
          "Couldn't remove default org admin user on organizationRemoved. Likely because this follows a realmRemoved event. %s",
          e.getMessage());
    }
  }

  /**
   * The username of the default admin of an organization. In lowercase, because Keycloak stores
   * usernames in lowercase and an organization can have a custom ID with uppercase letters.
   *
   * @param org the organization
   * @return the username, as Keycloak stores it
   */
  public static String getDefaultAdminUsername(OrganizationModel org) {
    return DEFAULT_ADMIN_USERNAME_PREFIX + org.getId().toLowerCase();
  }
}

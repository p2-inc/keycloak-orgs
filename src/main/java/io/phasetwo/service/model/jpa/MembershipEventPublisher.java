package io.phasetwo.service.model.jpa;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.util.MembershipEvents;
import io.phasetwo.service.util.Memberships;
import java.util.function.Supplier;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

/**
 * Builds and publishes the events for membership and role changes. Nothing is published while events
 * are suppressed on the session, for service accounts, or for the default admin of the
 * organization.
 */
final class MembershipEventPublisher {

  private MembershipEventPublisher() {}

  static void memberAdded(
      KeycloakSession session, RealmModel realm, OrganizationModel org, UserModel user) {
    publish(session, org, user, () -> new MemberAdded(session, realm, org, user));
  }

  static void memberRemoved(
      KeycloakSession session, RealmModel realm, OrganizationModel org, UserModel user) {
    publish(session, org, user, () -> new MemberRemoved(session, realm, org, user));
  }

  static void roleGranted(
      KeycloakSession session,
      RealmModel realm,
      OrganizationModel org,
      UserModel user,
      String roleName) {
    publish(session, org, user, () -> new RoleGranted(session, realm, org, user, roleName));
  }

  static void roleRevoked(
      KeycloakSession session,
      RealmModel realm,
      OrganizationModel org,
      UserModel user,
      String roleName) {
    publish(session, org, user, () -> new RoleRevoked(session, realm, org, user, roleName));
  }

  private static void publish(
      KeycloakSession session,
      OrganizationModel org,
      UserModel user,
      Supplier<OrganizationMembershipEvent> event) {
    if (MembershipEvents.isSuppressed(session)
        || user.getServiceAccountClientLink() != null
        || Memberships.isDefaultAdmin(org, user)) {
      return;
    }
    session.getKeycloakSessionFactory().publish(event.get());
  }

  private abstract static class MembershipEvent implements OrganizationMembershipEvent {
    private final KeycloakSession session;
    private final RealmModel realm;
    private final OrganizationModel organization;
    private final String organizationId;
    private final String userId;

    MembershipEvent(
        KeycloakSession session, RealmModel realm, OrganizationModel organization, UserModel user) {
      this.session = session;
      this.realm = realm;
      this.organization = organization;
      this.organizationId = organization.getId();
      this.userId = user.getId();
    }

    @Override
    public KeycloakSession getKeycloakSession() {
      return session;
    }

    @Override
    public RealmModel getRealm() {
      return realm;
    }

    @Override
    public OrganizationModel getOrganization() {
      return organization;
    }

    @Override
    public String getOrganizationId() {
      return organizationId;
    }

    @Override
    public String getUserId() {
      return userId;
    }
  }

  private abstract static class RoleEvent extends MembershipEvent
      implements OrganizationModel.OrganizationRoleEvent {
    private final String roleName;

    RoleEvent(
        KeycloakSession session,
        RealmModel realm,
        OrganizationModel org,
        UserModel user,
        String roleName) {
      super(session, realm, org, user);
      this.roleName = roleName;
    }

    @Override
    public String getRoleName() {
      return roleName;
    }
  }

  private static final class MemberAdded extends MembershipEvent
      implements OrganizationModel.MemberAddedEvent {
    MemberAdded(KeycloakSession session, RealmModel realm, OrganizationModel org, UserModel user) {
      super(session, realm, org, user);
    }
  }

  private static final class MemberRemoved extends MembershipEvent
      implements OrganizationModel.MemberRemovedEvent {
    MemberRemoved(
        KeycloakSession session, RealmModel realm, OrganizationModel org, UserModel user) {
      super(session, realm, org, user);
    }
  }

  private static final class RoleGranted extends RoleEvent
      implements OrganizationModel.RoleGrantedEvent {
    RoleGranted(
        KeycloakSession session,
        RealmModel realm,
        OrganizationModel org,
        UserModel user,
        String roleName) {
      super(session, realm, org, user, roleName);
    }
  }

  private static final class RoleRevoked extends RoleEvent
      implements OrganizationModel.RoleRevokedEvent {
    RoleRevoked(
        KeycloakSession session,
        RealmModel realm,
        OrganizationModel org,
        UserModel user,
        String roleName) {
      super(session, realm, org, user, roleName);
    }
  }
}

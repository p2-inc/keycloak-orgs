package io.phasetwo.service.model;

import com.google.common.collect.MoreCollectors;
import java.util.Set;
import java.util.stream.Stream;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.provider.ProviderEvent;

public interface OrganizationModel extends WithAttributes {

  String getId();

  String getName();

  void setName(String name);

  String getDisplayName();

  void setDisplayName(String displayName);

  Set<String> getDomains();

  void setDomains(Set<String> domain);

  DomainModel getDomain(String name);

  String getUrl();

  void setUrl(String url);

  RealmModel getRealm();

  UserModel getCreatedBy();

  default Long getMembersCount() {
    return getMembersCount(false);
  }

  default Stream<UserModel> getMembersStream() {
    return getMembersStream(false);
  }

  default Stream<UserModel> searchForMembersStream(
      String search, Integer firstResult, Integer maxResults) {
    return searchForMembersStream(search, firstResult, maxResults, false);
  }

  Long getMembersCount(boolean excludeAdminAccounts);

  Stream<UserModel> getMembersStream(boolean excludeAdminAccounts);

  Stream<UserModel> searchForMembersStream(
      String search, Integer firstResult, Integer maxResults, boolean excludeAdminAccounts);

  Stream<OrganizationMemberModel> getOrganizationMembersStream();

  Stream<OrganizationMemberModel> searchForOrganizationMembersStream(
      String search, Integer firstResult, Integer maxResults);

  boolean hasMembership(UserModel user);

  void grantMembership(UserModel user);

  void revokeMembership(UserModel user);

  Long getInvitationsCount();

  Stream<InvitationModel> getInvitationsStream();

  default Stream<InvitationModel> getInvitationsByEmail(String email) {
    return getInvitationsStream().filter(i -> i.getEmail().equals(email));
  }

  InvitationModel getInvitation(String id);

  void revokeInvitation(String id);

  void revokeInvitations(String email);

  InvitationModel addInvitation(String email, UserModel inviter);

  Stream<OrganizationRoleModel> getRolesStream();

  Stream<OrganizationRoleModel> getRolesByUserStream(UserModel user);

  default OrganizationRoleModel getRoleByName(String name) {
    return getRolesStream()
        .filter(r -> name.equals(r.getName()))
        .collect(MoreCollectors.toOptional())
        .orElse(null);
  }

  OrganizationMemberModel getMembershipDetails(UserModel user);

  void removeRole(String name);

  OrganizationRoleModel addRole(String name);

  Stream<IdentityProviderModel> getIdentityProvidersStream();

  interface OrganizationEvent extends ProviderEvent {
    OrganizationModel getOrganization();

    KeycloakSession getKeycloakSession();

    RealmModel getRealm();
  }

  interface OrganizationCreationEvent extends OrganizationEvent {}

  interface OrganizationRemovedEvent extends OrganizationEvent {}

  /**
   * A change to what one user holds in one organization. Published synchronously, in the session and
   * transaction that made the change.
   *
   * <p>{@link #getOrganizationId()} and {@link #getUserId()} are captured when the event is built and
   * can be kept. {@link #getOrganization()}, {@link #getRealm()} and {@link #getKeycloakSession()}
   * belong to the publishing session and are valid only while the event is being handled
   * synchronously. Code that runs later, such as a workflow step, must load what it needs by ID in
   * its own session.
   *
   * <p>Not published for service accounts, for the default admin of an organization, when a user, an
   * organization or an organization role is deleted, or by an import that did not ask for it.
   */
  interface OrganizationMembershipEvent extends OrganizationEvent {
    String getOrganizationId();

    String getUserId();
  }

  /** A user became a member of an organization. */
  interface MemberAddedEvent extends OrganizationMembershipEvent {}

  /**
   * A user is no longer a member of an organization. Follows one {@link RoleRevokedEvent} for each
   * role the user held there.
   */
  interface MemberRemovedEvent extends OrganizationMembershipEvent {}

  /**
   * A change to one role of one user in one organization. The role name is captured when the event is
   * built and can be kept. See {@link OrganizationMembershipEvent} for how long the other values are
   * valid.
   */
  interface OrganizationRoleEvent extends OrganizationMembershipEvent {
    String getRoleName();
  }

  /** A user was granted an organization role. */
  interface RoleGrantedEvent extends OrganizationRoleEvent {}

  /** A user lost an organization role. */
  interface RoleRevokedEvent extends OrganizationRoleEvent {}
}

package io.phasetwo.service.util;

import static io.phasetwo.service.Orgs.ACTIVE_ORGANIZATION;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.resource.OrganizationResourceProviderFactory;
import java.util.ArrayList;
import java.util.Optional;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

/** Membership operations shared by the REST resources and the workflow steps. */
public final class Memberships {

  private Memberships() {}

  /**
   * The outcome of {@link #removeMember}.
   *
   * @param removed whether the user was a member and has been removed
   * @param clearedActiveOrganizationId the ID of the active organization that was cleared from the
   *     user, if any
   */
  public record RemovalResult(boolean removed, Optional<String> clearedActiveOrganizationId) {}

  /**
   * Whether the user is the default admin account that was created with the organization.
   *
   * @param org the organization
   * @param user the user to check
   * @return true if the user is the default admin of that organization
   */
  public static boolean isDefaultAdmin(OrganizationModel org, UserModel user) {
    return OrganizationResourceProviderFactory.getDefaultAdminUsername(org)
        .equals(user.getUsername());
  }

  /**
   * Removes a user from an organization, and clears the active organization attribute of the user if
   * it refers to that organization. Does not check permissions, does not protect the default admin,
   * and does not send user or admin events.
   *
   * @param session the current session
   * @param realm the realm of the organization
   * @param org the organization to remove the user from
   * @param user the user to remove
   * @return what was changed
   */
  public static RemovalResult removeMember(
      KeycloakSession session, RealmModel realm, OrganizationModel org, UserModel user) {
    if (!org.hasMembership(user)) return new RemovalResult(false, Optional.empty());

    Optional<String> cleared = Optional.empty();
    ActiveOrganization activeOrganization = ActiveOrganization.fromContext(session, realm, user);
    if (activeOrganization.isValid()
        && activeOrganization.isCurrentActiveOrganization(org.getId())) {
      user.setAttribute(ACTIVE_ORGANIZATION, new ArrayList<>());
      cleared = Optional.of(activeOrganization.getOrganization().getId());
    }

    org.revokeMembership(user);
    return new RemovalResult(true, cleared);
  }
}

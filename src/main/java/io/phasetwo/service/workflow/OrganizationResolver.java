package io.phasetwo.service.workflow;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import java.util.Optional;
import java.util.regex.Pattern;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/** Finds the organization that a workflow refers to. */
public final class OrganizationResolver {

  private static final Pattern UUID =
      Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);

  private OrganizationResolver() {}

  /**
   * Finds an organization by ID, and only then by name. A UUID is never looked up as a name.
   *
   * <p>This is a security requirement. Organization admins can rename their own organization. If a
   * UUID could match a name, one could name theirs after the ID of another organization and match
   * the workflows of that organization. For the same reason, callers must resolve a reference and
   * then compare IDs, and never compare a reference with the name of an organization.
   *
   * <p>This only protects IDs that are in use, and unused IDs in UUID format. A custom ID that is
   * not a UUID can match a name once it is unused, and any unused ID can be given to a new
   * organization.
   *
   * @param session the current session
   * @param realm the realm to search
   * @param reference an ID or a name
   * @return the organization, or empty if there is none
   */
  public static Optional<OrganizationModel> resolve(
      KeycloakSession session, RealmModel realm, String reference) {
    OrganizationProvider orgs = session.getProvider(OrganizationProvider.class);
    OrganizationModel byId = orgs.getOrganizationById(realm, reference);
    if (byId != null) return Optional.of(byId);
    if (UUID.matcher(reference).matches()) return Optional.empty();
    return Optional.ofNullable(orgs.getOrganizationByName(realm, reference));
  }
}

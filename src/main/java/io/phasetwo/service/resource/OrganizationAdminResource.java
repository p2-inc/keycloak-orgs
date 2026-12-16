package io.phasetwo.service.resource;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;

/** */
@JBossLog
public class OrganizationAdminResource extends AbstractAdminResource<OrganizationAdminAuth> {

  protected OrganizationProvider orgs;
  protected EntityManager em;

  protected OrganizationAdminResource(KeycloakSession session) {
    super(session);
    init();
  }

  protected OrganizationAdminResource(OrganizationAdminResource parent) {
    super(parent);
    init();
  }

  protected final String getServerUrl() {
    URI u = session.getContext().getUri().getRequestUri();
    try {
      return new URI(u.getScheme(), null, u.getHost(), u.getPort(), "/", null, null).toString();
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Keeps a domain with the organization that registered it, unless the caller can manage all
   * organizations. Home IdP discovery routes the users of a domain by the organizations that hold
   * it, so a domain should only be shared between organizations by a realm admin with
   * manage-organizations. Domains the organization already holds are always accepted, so a shared
   * domain does not block an update.
   *
   * @param domains the requested domains
   * @param organization the organization being updated, or null when it is being created
   * @throws ClientErrorException 409 Conflict when another organization holds one of the domains
   *     and the caller cannot manage all organizations
   */
  protected final void rejectDomainsHeldByOtherOrganizations(
      Set<String> domains, OrganizationModel organization) {
    if (domains == null || auth.hasManageOrgs()) return;
    Set<String> held = organization == null ? Set.of() : organization.getDomains();
    for (String domain : domains) {
      if (domain == null) continue;
      String requested = domain.toLowerCase(Locale.ROOT);
      if (held.contains(requested)) continue;
      boolean heldByAnother =
          orgs.getOrganizationsStreamForDomain(realm, requested, false)
              .anyMatch(o -> organization == null || !o.getId().equals(organization.getId()));
      if (heldByAnother) {
        throw new ClientErrorException(
            String.format("Domain %s is already used by another organization.", requested),
            Response.Status.CONFLICT);
      }
    }
  }

  protected final void init() {
    this.em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    this.orgs = session.getProvider(OrganizationProvider.class);
  }
}

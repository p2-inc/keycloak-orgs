package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.ORG_CONFIG_PORTAL_LINK_EXPIRATION_KEY;
import static io.phasetwo.service.resource.Converters.convertOrganizationModelToOrganization;
import static io.phasetwo.service.resource.OrganizationAdminAuth.DEFAULT_ORG_ROLES;
import static io.phasetwo.service.resource.OrganizationResourceType.ORGANIZATION;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableMap;
import io.phasetwo.service.auth.action.PortalLinkActionToken;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.representation.Organization;
import io.phasetwo.service.util.Domains;
import jakarta.validation.Valid;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.core.UriInfo;
import java.io.IOException;
import java.net.URI;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.common.util.Time;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.ClientModel;
import org.keycloak.models.Constants;
import org.keycloak.models.UserModel;
import org.keycloak.services.Urls;
import org.keycloak.services.resources.LoginActionsService;
import org.keycloak.services.resources.RealmsResource;
import org.keycloak.theme.Theme;

@JBossLog
public class OrganizationResource extends OrganizationAdminResource {

  protected final OrganizationModel organization;
  protected final String orgId;

  public OrganizationResource(OrganizationAdminResource parent, OrganizationModel organization) {
    super(parent);
    this.organization = organization;
    this.orgId = organization.getId();
  }

  @Path("idps")
  public IdentityProvidersResource identityProviders() {
    if (auth.hasViewOrgs() || auth.hasOrgViewIdentityProviders(organization)) {
      return new IdentityProvidersResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to access identity providers for %s", organization.getId()));
    }
  }

  @Path("roles")
  public RolesResource roles() {
    if (auth.hasViewOrgs() || auth.hasOrgViewRoles(organization)) {
      return new RolesResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format("Insufficient permission to access role for %s", organization.getId()));
    }
  }

  @Path("invitations")
  public InvitationsResource invitations() {
    if (auth.hasViewOrgs() || auth.hasOrgViewInvitations(organization)) {
      return new InvitationsResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to access invitation for %s", organization.getId()));
    }
  }

  @Path("members")
  public MembersResource members() {
    if (auth.hasViewOrgs() || auth.hasOrgViewMembers(organization)) {
      return new MembersResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format("Insufficient permission to access members for %s", organization.getId()));
    }
  }

  @Path("scim")
  public ScimProviderResource scim() {
    if (auth.hasViewOrgs() || auth.hasOrgViewIdentityProviders(organization)) {
      return new ScimProviderResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to access SCIM config for %s", organization.getId()));
    }
  }

  @Path("domains")
  public DomainsResource domains() {
    if (auth.hasViewOrgs() || auth.hasOrgViewOrg(organization)) {
      return new DomainsResource(this, organization);
    } else {
      throw new NotAuthorizedException(
          String.format("Insufficient permission to access domains for %s", organization.getId()));
    }
  }

  @GET
  @Path("")
  @Produces(MediaType.APPLICATION_JSON)
  public Response getOrg() {
    log.debugf("Get org for %s %s", realm.getName(), orgId);
    return Response.ok().entity(convertOrganizationModelToOrganization(organization)).build();
  }

  @DELETE
  @Path("")
  @Produces(MediaType.APPLICATION_JSON)
  public Response deleteOrg() {
    log.debugf("Delete org for %s %s", realm.getName(), orgId);

    if (auth.hasManageOrgs() || auth.hasOrgDeleteOrg(organization)) {
      if (orgs.removeOrganization(realm, orgId)) {
        adminEvent
            .resource(ORGANIZATION.name())
            .operation(OperationType.DELETE)
            .resourcePath(session.getContext().getUri())
            .representation(orgId)
            .success();
      }
      return Response.status(204).build();
    } else {
      throw new NotAuthorizedException(
          String.format("Insufficient permission to delete %s", organization.getId()));
    }
  }

  @PUT
  @Path("")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response updateOrg(@Valid Organization body) {
    log.debugf("Update org for %s", realm.getName());

    if (auth.hasManageOrgs() || auth.hasOrgManageOrg(organization)) {
      rejectDomainsHeldByOtherOrganizations(body.getDomains(), organization);

      organization.setName(body.getName());
      organization.setDisplayName(body.getDisplayName());
      organization.setUrl(body.getUrl());
      organization.removeAttributes();
      if (body.getAttributes() != null)
        body.getAttributes().forEach((k, v) -> organization.setAttribute(k, v));
      if (body.getDomains() != null) organization.setDomains(body.getDomains());

      Organization o = convertOrganizationModelToOrganization(organization);

      adminEvent
          .resource(ORGANIZATION.name())
          .operation(OperationType.UPDATE)
          .resourcePath(session.getContext().getUri(), o.getId())
          .representation(o)
          .success();

      return Response.noContent().build();
    } else {
      throw new NotAuthorizedException(
          String.format("Insufficient permission to modify %s", organization.getId()));
    }
  }

  /////////////////////////////////////////////////////
  // phasetwo internal code
  /////////////////////////////////////////////////////

  private static final String IDP_WIZARD_CLIENT = "idp-wizard";
  private static final String WIZARD_THEME = "wizard";

  private Theme getTheme(String name) {
    try {
      return session.theme().getTheme(name, Theme.Type.LOGIN);
    } catch (IOException e) {
      return null;
    }
  }

  @POST
  @Path("portal-link")
  @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
  @Produces(MediaType.APPLICATION_JSON)
  public Response getPortalLink(
      @DefaultValue("") @FormParam("userId") String userId,
      @DefaultValue("") @FormParam("baseUri") String baseUri) {
    log.debugf("requesting portal-link for user %s, org %s", userId, organization.getId());

    // check for existence of idp-wizard client and wizard theme
    ClientModel idpWizardClient = session.clients().getClientByClientId(realm, IDP_WIZARD_CLIENT);
    Theme wizardTheme = getTheme(WIZARD_THEME);
    if (idpWizardClient == null || wizardTheme == null) {
      throw new BadRequestException(
          "portal-link is only supported in paid Phase Two distributions");
    }

    if (!auth.hasManageOrgs() && !auth.hasOrgManageOrg(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to create portal link for %s", organization.getId()));
    }
    try {
      UriInfo uriInfo = session.getContext().getUri();
      URI base = "".equals(baseUri) ? uriInfo.getBaseUri() : newUri(baseUri);
      // The baseUri is reflected into the post-authentication redirect baked into the portal-link
      // action token. A delegated org admin does not control where that redirect points, so require
      // a supplied baseUri to share the request's own origin (scheme/host/port). A full realm admin
      // is unrestricted.
      if (!auth.hasManageOrgs() && !"".equals(baseUri) && !sameOrigin(base, uriInfo.getBaseUri())) {
        throw new BadRequestException("baseUri must match the request origin");
      }
      String redirectUri =
          Urls.realmBase(base).path(realm.getName()).path("wizard").build().toString();
      log.debugf("%s redirectUri %s", IDP_WIZARD_CLIENT, redirectUri);

      UserModel user = null;
      if (userId != null && !"".equals(userId)) {
        user = session.users().getUserById(realm, userId);
      }
      if (user == null) {
        // auth'd user can't grant default org-admin unless they have all roles or global manage
        if (!auth.hasManageOrgs() && !auth.hasOrgAll(organization)) {
          throw new NotAuthorizedException(
              String.format(
                  "Insufficient permission to create portal link for %s", organization.getId()));
        }
        user =
            session
                .users()
                .getUserByUsername(realm, String.format("org-admin-%s", organization.getId()));
        // try by email. In case the EmailAsUsername setting is enabled
        if (user == null) {
          user =
              session
                  .users()
                  .getUserByEmail(
                      realm,
                      String.format("org-admin-%s@noreply.phasetwo.io", organization.getId()));
        }
      }
      if (user == null) {
        throw new BadRequestException(String.format("User %s not found", userId));
      }
      log.debugf("Using user %s (%s) for portal-link", user.getUsername(), user.getId());

      // A delegated organization admin (without realm manage-organizations) may mint a portal
      // login link only for the organization's own admin service user or for a user whose verified
      // email is on one of the organization's verified domains. Membership and the default roles
      // are not a sufficient guard on their own: an org admin can force-add an arbitrary realm user
      // as a member and self-grant those roles, so without this check they could open a browser
      // session as that user (account takeover). A realm admin keeps the unrestricted path.
      if (!auth.hasManageOrgs() && !isPortalLinkTargetAllowed(user)) {
        throw new ForbiddenException(
            String.format(
                "Insufficient permission to create a portal link as user %s for organization %s",
                user.getId(), organization.getId()));
      }

      // check membership and roles
      if (!organization.hasMembership(user)) {
        throw new BadRequestException(
            String.format("User %s is not a member of this organization", userId));
      }
      for (String role : DEFAULT_ORG_ROLES) {
        OrganizationRoleModel roleModel = organization.getRoleByName(role);
        if (!roleModel.hasRole(user)) {
          throw new BadRequestException(
              String.format("User has insufficient permissions. Needs %s.", role));
        }
      }

      // build the action token
      int validityInSecs =
          realm.getAttribute(ORG_CONFIG_PORTAL_LINK_EXPIRATION_KEY, 86400); // 1 day
      int absoluteExpirationInSecs = Time.currentTime() + validityInSecs;
      PortalLinkActionToken token =
          new PortalLinkActionToken(
              user.getId(),
              absoluteExpirationInSecs,
              organization.getId(),
              IDP_WIZARD_CLIENT,
              redirectUri);
      UriBuilder builder =
          actionTokenBuilder(
              uriInfo.getBaseUri(), token.serialize(session, realm, uriInfo), IDP_WIZARD_CLIENT);
      String link = builder.build(realm.getName()).toString();
      log.debugf("Created portal link for %s: %s", user.getUsername(), link);
      return Response.ok()
          .entity(ImmutableMap.of("user", user.getId(), "link", link, "redirect", redirectUri))
          .build();
    } catch (Exception e) {
      if (e instanceof WebApplicationException) throw e;
      log.warn("Error creating portal link", e);
    }
    return Response.serverError().build();
  }

  /**
   * Whether a delegated organization admin may mint a portal login link as {@code user}: either the
   * organization's own admin service user ({@code org-admin-<orgId>}) or a user whose verified email
   * is on one of the organization's verified domains. This is the non-forgeable tie an org admin
   * cannot manufacture, unlike membership and the default org roles.
   */
  private boolean isPortalLinkTargetAllowed(UserModel user) {
    if (String.format("org-admin-%s", organization.getId()).equals(user.getUsername())) {
      return true;
    }
    if (Strings.isNullOrEmpty(user.getEmail()) || !user.isEmailVerified()) {
      return false;
    }
    return Domains.extract(user.getEmail())
        .map(organization::getDomain)
        .map(DomainModel::isVerified)
        .orElse(false);
  }

  private UriBuilder actionTokenBuilder(URI baseUri, String tokenString, String clientId) {
    log.debugf("baseUri: %s, tokenString: %s, clientId: %s", baseUri, tokenString, clientId);
    return Urls.realmBase(baseUri)
        .path(RealmsResource.class, "getLoginActionsService")
        .path(LoginActionsService.class, "executeActionToken")
        .queryParam(Constants.KEY, tokenString)
        .queryParam(Constants.CLIENT_ID, clientId);
  }

  private URI newUri(String u) {
    try {
      return new URI(u);
    } catch (Exception e) {
      log.warnf(e, "Error creating URI from %s", u);
    }
    return null;
  }

  /** True when both URIs have the same scheme, host and effective port. A null URI is not a match. */
  private static boolean sameOrigin(URI a, URI b) {
    if (a == null || b == null) {
      return false;
    }
    return eqIgnoreCase(a.getScheme(), b.getScheme())
        && eqIgnoreCase(a.getHost(), b.getHost())
        && effectivePort(a) == effectivePort(b);
  }

  private static boolean eqIgnoreCase(String a, String b) {
    return a == null ? b == null : a.equalsIgnoreCase(b);
  }

  private static int effectivePort(URI u) {
    if (u.getPort() != -1) {
      return u.getPort();
    }
    if ("https".equalsIgnoreCase(u.getScheme())) {
      return 443;
    }
    if ("http".equalsIgnoreCase(u.getScheme())) {
      return 80;
    }
    return -1;
  }
}

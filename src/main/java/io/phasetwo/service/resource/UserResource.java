package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.ACTIVE_ORGANIZATION;
import static io.phasetwo.service.Orgs.ORG_CONFIG_SWITCH_ORGANIZATION_TOKENS_KEY;
import static io.phasetwo.service.resource.Converters.convertInvitationModelToInvitation;
import static io.phasetwo.service.resource.Converters.convertOrganizationModelToOrganization;
import static io.phasetwo.service.resource.Converters.convertOrganizationRole;
import static io.phasetwo.service.resource.OrganizationResourceType.ORGANIZATION_ROLE_MAPPING;
import static org.keycloak.events.EventType.UPDATE_PROFILE;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.representation.BulkResponseItem;
import io.phasetwo.service.representation.Invitation;
import io.phasetwo.service.representation.Organization;
import io.phasetwo.service.representation.OrganizationRole;
import io.phasetwo.service.representation.SwitchOrganization;
import io.phasetwo.service.util.ActiveOrganization;
import io.phasetwo.service.util.TokenManager;
import jakarta.validation.Valid;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.representations.AccessToken;

/** */
@JBossLog
public class UserResource extends OrganizationAdminResource {

  public UserResource(KeycloakSession session) {
    super(session);
  }

  ////////
  // Users
  ////////

  @GET
  @Path("/{userId}/orgs")
  @Produces(MediaType.APPLICATION_JSON)
  public Stream<Organization> listUserOrgs(@PathParam("userId") String userId) {
    log.debugv("Get org memberships for %s %s", realm.getName(), userId);

    UserModel user = session.users().getUserById(realm, userId);
    if (user == null) {
      throw new NotFoundException(String.format("User with id %s not found", userId));
    }

    // Resolve the realm-wide permission once instead of per organization.
    boolean canViewAllOrgs = auth.hasViewOrgs();
    return orgs.getUserOrganizationsStream(realm, user)
        .filter(m -> canViewAllOrgs || auth.hasOrgViewOrg(m))
        .map(Converters::convertOrganizationModelToOrganization);
  }

  @GET
  @Path("/{userId}/orgs/{orgId}/roles")
  @Produces(MediaType.APPLICATION_JSON)
  public Stream<OrganizationRole> listUserOrgRoles(
      @PathParam("userId") String userId, @PathParam("orgId") String orgId) {
    log.debugv("Get org roles for %s %s %s", realm.getName(), userId, orgId);

    UserModel user = session.users().getUserById(realm, userId);
    OrganizationModel org = orgs.getOrganizationById(realm, orgId);

    if (org == null) {
      throw new NotFoundException(String.format("%s not found", orgId));
    }

    if (auth.hasViewOrgs() || auth.hasOrgViewRoles(org)) {
      if (org.hasMembership(user)) {
        return org.getRolesByUserStream(user).map(r -> convertOrganizationRole(r));
      } else {
        throw new NotFoundException("User is not a member of the organization");
      }
    } else {
      throw new NotAuthorizedException("Insufficient permissions");
    }
  }

  @GET
  @Path("/{userId}/invitations")
  @Produces(MediaType.APPLICATION_JSON)
  public Stream<Invitation> listUserInvitations(@PathParam("userId") String userId) {
    log.debugv("Get invitations for user %s in realm %s", userId, realm.getName());

    // Authorization check - a user may view their own invitations; a realm admin
    // (view-organizations or manage-organizations) may view any user's. canManageInvitations only
    // asserts the caller's own email is verified, so it must NOT gate reads of another user's
    // invitations (that was a cross-user disclosure). manage-organizations and view-organizations
    // are independent composites of realm-admin (neither implies the other), so both are checked.
    boolean isSelf = auth.getUser() != null && userId.equals(auth.getUser().getId());
    if (!(isSelf || auth.hasViewOrgs() || auth.hasManageOrgs())) {
      throw new NotAuthorizedException("Insufficient permissions to view user invitations");
    }

    // Validate user exists
    UserModel user = session.users().getUserById(realm, userId);
    if (user == null) {
      throw new NotFoundException(String.format("User %s doesn't exist", userId));
    }

    // Get all invitations for this user across all organizations
    return orgs.getUserInvitationsStream(realm, user)
        .map(i -> convertInvitationModelToInvitation(i));
  }

  /**
   * Switch the caller's active organization.
   *
   * <p>By default the response is a new token set (as from the token endpoint) issued on the
   * caller's existing user session, so it carries the same {@code sid}. With {@code tokens=false}
   * only the active organization is changed and the response is {@code 204 No Content}; the caller
   * picks up the new organization on its next refresh. A DPoP-bound caller always gets {@code 204},
   * because tokens returned here could not be bound to its key. A caller without a persistent
   * user session (a service account) keeps the previous behavior: tokens on a new session.
   *
   * <p>The token response is deprecated and goes away in the next major version. A realm can opt
   * into that behavior now by setting {@code switchOrganizationTokensEnabled=false} in the
   * organizations config, which makes every call return {@code 204} whatever {@code tokens} says.
   */
  @PUT
  @Path("/switch-organization")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response switchActiveOrganization(
      @Valid SwitchOrganization body, @QueryParam("tokens") @DefaultValue("true") boolean tokens) {

    OrganizationModel organization = orgs.getOrganizationById(realm, body.getId());

    if (organization == null) {
      throw new NotFoundException(String.format("%s not found", body.getId()));
    }

    if (!organization.hasMembership(user)) {
      throw new NotAuthorizedException("Not a member of this organization.");
    }

    AccessToken token = auth.getToken();
    boolean issueTokens =
        tokens
            && realm.getAttribute(ORG_CONFIG_SWITCH_ORGANIZATION_TOKENS_KEY, true)
            && TokenManager.canIssueTokens(realm, token);

    // Resolve the caller's session before changing anything, so a refused request has no effect.
    TokenManager tokenManager = null;
    UserSessionModel userSession = null;
    if (issueTokens) {
      tokenManager = new TokenManager(session, token, realm, user);
      userSession = tokenManager.resolveCallerSession();
    }

    // attribute based active organization
    var currentActiveOrganization = user.getFirstAttribute(ACTIVE_ORGANIZATION);
    user.setAttribute(ACTIVE_ORGANIZATION, Collections.singletonList(body.getId()));
    EventBuilder event = new EventBuilder(realm, session, connection);

    event
        .event(UPDATE_PROFILE)
        .user(user)
        .detail("new_active_organization_id", body.getId())
        .detail("previous_active_organization_id", currentActiveOrganization)
        .success();

    if (!issueTokens) {
      return Response.noContent().build();
    }
    if (userSession == null) {
      // No persistent user session to reuse (service accounts): the previous behavior, deprecated.
      return Response.ok(tokenManager.generateTokensOnNewSession()).build();
    }
    return Response.ok(tokenManager.generateTokens(userSession)).build();
  }

  @GET
  @Path("/active-organization")
  @Produces(MediaType.APPLICATION_JSON)
  public Response getActiveOrganization() {
    ActiveOrganization activeOrganizationUtil =
        ActiveOrganization.fromContext(session, realm, auth.getUser());

    // A user who belongs to no organization has nothing active. That is not an
    // authorization failure, so report it as an empty result.
    if (!activeOrganizationUtil.isValid()) {
      return Response.noContent().build();
    }

    return Response.ok(
            convertOrganizationModelToOrganization(activeOrganizationUtil.getOrganization()))
        .build();
  }

  @PUT
  @Path("/{userId}/orgs/{orgId}/roles")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response grantUserOrgRoles(
      @PathParam("userId") String userId,
      @PathParam("orgId") String orgId,
      List<OrganizationRole> rolesRep) {
    log.debugf("Grant user organization roles for %s %s %s", realm.getName(), userId, orgId);
    UserModel user = session.users().getUserById(realm, userId);
    OrganizationModel org = orgs.getOrganizationById(realm, orgId);
    canManage(userId, orgId, user, org);

    List<BulkResponseItem> responseItems = new ArrayList<>();

    rolesRep.forEach(
        roleRep -> {
          BulkResponseItem item =
              new BulkResponseItem().status(Response.Status.CREATED.getStatusCode());
          try {
            OrganizationRoleModel role = org.getRoleByName(roleRep.getName());
            if (role == null) {
              throw new NotFoundException(
                  String.format(
                      "Organization %s doesn't contain role %s", orgId, roleRep.getName()));
            }
            if (!role.hasRole(user)) {
              role.grantRole(user);

              adminEvent
                  .resource(ORGANIZATION_ROLE_MAPPING.name())
                  .operation(OperationType.CREATE)
                  .resourcePath(session.getContext().getUri())
                  .representation(userId)
                  .success();
            }
            item.setItem(convertOrganizationRole(role));
          } catch (Exception ex) {
            item.setStatus(Response.Status.BAD_REQUEST.getStatusCode());
            item.setError(ex.getMessage());
          }
          responseItems.add(item);
        });

    return Response.status(207) // <-Multi-Status
        .location(session.getContext().getUri().getAbsolutePathBuilder().build())
        .entity(responseItems)
        .build();
  }

  @PATCH
  @Path("/{userId}/orgs/{orgId}/roles")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response revokeUserOrgRoles(
      @PathParam("userId") String userId,
      @PathParam("orgId") String orgId,
      List<OrganizationRole> rolesRep) {
    log.debugf("Revoke user organization roles for %s %s %s", realm.getName(), userId, orgId);
    UserModel user = session.users().getUserById(realm, userId);
    OrganizationModel org = orgs.getOrganizationById(realm, orgId);
    canManage(userId, orgId, user, org);

    List<BulkResponseItem> responseItems = new ArrayList<>();

    rolesRep.forEach(
        roleRep -> {
          BulkResponseItem item =
              new BulkResponseItem().status(Response.Status.NO_CONTENT.getStatusCode());
          OrganizationRoleModel role = org.getRoleByName(roleRep.getName());
          try {
            if (role == null) {
              throw new NotFoundException(
                  String.format(
                      "Organization %s doesn't contain role %s", orgId, roleRep.getName()));
            }
            if (role.hasRole(user)) {
              role.revokeRole(user);
              adminEvent
                  .resource(ORGANIZATION_ROLE_MAPPING.name())
                  .operation(OperationType.DELETE)
                  .resourcePath(session.getContext().getUri())
                  .representation(userId)
                  .success();
            }
            item.setItem(convertOrganizationRole(role));
          } catch (Exception ex) {
            item.setStatus(Response.Status.BAD_REQUEST.getStatusCode());
            item.setError(ex.getMessage());
          }
          responseItems.add(item);
        });
    return Response.status(207) // <-Multi-Status
        .location(session.getContext().getUri().getAbsolutePathBuilder().build())
        .entity(responseItems)
        .build();
  }

  private void canManage(String userId, String orgId, UserModel user, OrganizationModel org) {
    if (user == null) {
      throw new NotFoundException(String.format("User %s doesn't exist", userId));
    }
    if (org == null) {
      throw new NotFoundException(String.format("Organization %s doesn't exist", orgId));
    }
    if (!org.hasMembership(user)) {
      throw new BadRequestException(
          String.format(
              "User %s must be a member of %s to be granted roles.", userId, org.getName()));
    }
    if (!auth.hasManageOrgs() && !auth.hasOrgManageRoles(org)) {
      throw new NotAuthorizedException("Insufficient permissions");
    }
  }
  /*
  teams is on hold for now

    @GET
    @Path("/{userId}/teams")
    @Produces(MediaType.APPLICATION_JSON)
    public Response listUserTeams(@PathParam("userId") String userId) {
      log.debugv("Get team memberships for %s %s", realm.getName(), userId);
      Teams teams =
          mgr.getTeamsByUserId(userId).stream()
              .map(e -> convertTeamEntityToTeam(e))
              .collect(Collectors.toCollection(() -> new Teams()));
      return Response.ok().entity(teams).build();
    }
    */
}

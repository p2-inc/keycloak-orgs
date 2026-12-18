package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.ORG_CONFIG_SCIM_ENABLED_KEY;
import static io.phasetwo.service.resource.Converters.convertRepresentationToScimConfig;
import static io.phasetwo.service.resource.Converters.convertScimConfigToRepresentation;
import static io.phasetwo.service.resource.OrganizationResourceType.ORGANIZATION;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.representation.JwtScimAuth;
import io.phasetwo.service.representation.OrganizationScimRepresentation;
import io.phasetwo.service.scim.ComponentScimConfig;
import io.phasetwo.service.scim.spi.ScimConfigurationProvider;
import io.phasetwo.service.util.OutboundTargets;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.admin.OperationType;

@JBossLog
public class ScimProviderResource extends OrganizationAdminResource {

  private final OrganizationModel organization;

  public ScimProviderResource(OrganizationAdminResource parent, OrganizationModel organization) {
    super(parent);
    this.organization = organization;
  }

  private ScimConfigurationProvider getConfigProvider() {
    return session.getProvider(ScimConfigurationProvider.class);
  }

  /**
   * A delegated org admin must not store a SCIM external JWKS URL that points at internal
   * infrastructure: Keycloak fetches {@code externalJwksUri} server-side when validating an inbound
   * SCIM JWT, so an internal URL here is an SSRF primitive. A full realm admin is trusted.
   */
  private void requirePublicJwksForDelegatedAdmin(OrganizationScimRepresentation rep) {
    if (auth.hasManageOrgs() || rep == null) {
      return;
    }
    if (rep.getAuth() instanceof JwtScimAuth jwt
        && jwt.getJwksUri() != null
        && !jwt.getJwksUri().isBlank()) {
      OutboundTargets.requirePublicTarget(jwt.getJwksUri(), Set.of("https"));
    }
  }

  /**
   * If the realm-level SCIM feature flag is disabled, the entire resource pretends not to exist
   * (404). The flag defaults to false; flip it on via the Organization Settings UI or {@code
   * /realms/{realm}/orgs/config}.
   */
  private void requireScimEnabled() {
    if (!session.getContext().getRealm().getAttribute(ORG_CONFIG_SCIM_ENABLED_KEY, false)) {
      throw new NotFoundException();
    }
  }

  @GET
  @Path("")
  @Produces(MediaType.APPLICATION_JSON)
  public Response getScimConfig() {
    requireScimEnabled();
    if (!auth.hasViewOrgs() && !auth.hasOrgViewIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to view SCIM config for %s", organization.getId()));
    }

    ComponentScimConfig config = getConfigProvider().getConfiguration(organization.getId());
    if (config == null) {
      throw new NotFoundException("No SCIM configuration found for organization");
    }

    OrganizationScimRepresentation rep = convertScimConfigToRepresentation(config);
    return Response.ok(rep).build();
  }

  @POST
  @Path("")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response createScimConfig(OrganizationScimRepresentation rep) {
    requireScimEnabled();
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to manage SCIM config for %s", organization.getId()));
    }

    requirePublicJwksForDelegatedAdmin(rep);

    ScimConfigurationProvider configProvider = getConfigProvider();
    if (configProvider.hasConfiguration(organization.getId())) {
      return Response.status(Response.Status.CONFLICT)
          .entity("SCIM configuration already exists for this organization")
          .build();
    }

    ComponentScimConfig newConfig = convertRepresentationToScimConfig(rep);
    ComponentScimConfig created =
        configProvider.createConfiguration(organization.getId(), newConfig);

    OrganizationScimRepresentation createdRep = convertScimConfigToRepresentation(created);

    adminEvent
        .resource(ORGANIZATION.name())
        .operation(OperationType.CREATE)
        .resourcePath(session.getContext().getUri())
        .representation(createdRep)
        .success();

    return Response.status(Response.Status.CREATED).entity(createdRep).build();
  }

  @PUT
  @Path("")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response updateScimConfig(OrganizationScimRepresentation rep) {
    requireScimEnabled();
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to manage SCIM config for %s", organization.getId()));
    }

    requirePublicJwksForDelegatedAdmin(rep);

    ScimConfigurationProvider configProvider = getConfigProvider();
    if (!configProvider.hasConfiguration(organization.getId())) {
      throw new NotFoundException("No SCIM configuration found for organization");
    }

    ComponentScimConfig updateConfig = convertRepresentationToScimConfig(rep);
    ComponentScimConfig updated =
        configProvider.updateConfiguration(organization.getId(), updateConfig);

    OrganizationScimRepresentation updatedRep = convertScimConfigToRepresentation(updated);

    adminEvent
        .resource(ORGANIZATION.name())
        .operation(OperationType.UPDATE)
        .resourcePath(session.getContext().getUri())
        .representation(updatedRep)
        .success();

    return Response.ok(updatedRep).build();
  }

  @DELETE
  @Path("")
  public Response deleteScimConfig() {
    requireScimEnabled();
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to manage SCIM config for %s", organization.getId()));
    }

    ScimConfigurationProvider configProvider = getConfigProvider();
    if (!configProvider.hasConfiguration(organization.getId())) {
      throw new NotFoundException("No SCIM configuration found for organization");
    }

    configProvider.deleteConfiguration(organization.getId());

    adminEvent
        .resource(ORGANIZATION.name())
        .operation(OperationType.DELETE)
        .resourcePath(session.getContext().getUri())
        .representation(organization.getId())
        .success();

    return Response.noContent().build();
  }
}

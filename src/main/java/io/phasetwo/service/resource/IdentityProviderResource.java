package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.ORG_OWNER_CONFIG_KEY;
import static io.phasetwo.service.Orgs.ORG_SHARED_IDP_KEY;
import static io.phasetwo.service.Orgs.ORG_VALIDATION_PENDING_CONFIG_KEY;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.util.IdentityProviders;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.stream.Stream;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.representations.idm.IdentityProviderMapperRepresentation;
import org.keycloak.representations.idm.IdentityProviderRepresentation;

@JBossLog
public class IdentityProviderResource extends OrganizationAdminResource {

  private final OrganizationModel organization;
  private final String alias;
  private final org.keycloak.services.resources.admin.IdentityProviderResource kcResource;

  public IdentityProviderResource(
      OrganizationAdminResource parent,
      OrganizationModel organization,
      String alias,
      org.keycloak.services.resources.admin.IdentityProviderResource kcResource) {
    super(parent);
    this.organization = organization;
    this.alias = alias;
    this.kcResource = kcResource;
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  public IdentityProviderRepresentation getIdentityProvider() {
    return kcResource.getIdentityProvider();
  }

  @DELETE
  public Response delete() {
    requireManage();
    return kcResource.delete();
  }

  @POST
  @Path("unlink")
  public Response unlinkIdp() {
    // authz
    if (!auth.hasManageOrgs()) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to unlink identity provider for %s", organization.getId()));
    }

    // get an idp with the same alias
    IdentityProviderModel idp = session.identityProviders().getByAlias(alias);
    if (idp == null) {
      throw new NotFoundException(String.format("No IdP found with alias %s", alias));
    }
    IdentityProviders.removeOrganization(organization.getId(), idp);

    session.identityProviders().update(idp);
    return Response.noContent().build();
  }

  @PUT
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(IdentityProviderRepresentation providerRep) {
    requireManage();
    IdentityProviderModel idp = session.identityProviders().getByAlias(alias);
    if (idp == null) {
      throw new NotFoundException(String.format("No IdP found with alias %s", alias));
    }
    var orgs = IdentityProviders.getAttributeMultivalued(idp.getConfig(), ORG_OWNER_CONFIG_KEY);

    // don't allow override of ownership and other conf vars
    providerRep.getConfig().put("hideOnLoginPage", "true");
    IdentityProviders.setAttributeMultivalued(providerRep.getConfig(), ORG_OWNER_CONFIG_KEY, orgs);
    providerRep.getConfig().put(ORG_SHARED_IDP_KEY, idp.getConfig().get(ORG_SHARED_IDP_KEY));

    // The validation-pending flag is cleared only by a validation login (ValidateIdpAuthenticator).
    // Keycloak replaces the stored config with the request's, so keep the stored value for a
    // delegated organization admin; a realm admin (manage-organizations) may still change it.
    if (!auth.hasManageOrgs()) {
      String pending = idp.getConfig().get(ORG_VALIDATION_PENDING_CONFIG_KEY);
      if (pending == null) {
        providerRep.getConfig().remove(ORG_VALIDATION_PENDING_CONFIG_KEY);
      } else {
        providerRep.getConfig().put(ORG_VALIDATION_PENDING_CONFIG_KEY, pending);
      }
    }

    // force alias
    providerRep.setAlias(alias);

    // A delegated organization admin may not repoint the broker login flows. Changing them would
    // drop the organization post-broker login flow (which enforces membership and IdP validation)
    // or point first-broker login at an arbitrary realm flow. Keep the persisted flows; a realm
    // admin (manage-organizations) may still change them.
    if (!auth.hasManageOrgs()) {
      IdentityProviderRepresentation current =
          org.keycloak.models.utils.ModelToRepresentation.toRepresentation(session, realm, idp);
      providerRep.setFirstBrokerLoginFlowAlias(current.getFirstBrokerLoginFlowAlias());
      providerRep.setPostBrokerLoginFlowAlias(current.getPostBrokerLoginFlowAlias());
    }

    return kcResource.update(providerRep);
  }

  @GET
  @Path("mappers")
  @Produces(MediaType.APPLICATION_JSON)
  public Stream<IdentityProviderMapperRepresentation> getMappers() {
    return kcResource.getMappers();
  }

  @POST
  @Path("mappers")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response addMapper(IdentityProviderMapperRepresentation mapper) {
    requireManage();
    requireSafeMapper(mapper);
    return kcResource.addMapper(mapper);
  }

  @GET
  @Path("mappers/{id}")
  @Produces(MediaType.APPLICATION_JSON)
  public IdentityProviderMapperRepresentation getMapperById(@PathParam("id") String id) {
    return kcResource.getMapperById(id);
  }

  @PUT
  @Path("mappers/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public void update(@PathParam("id") String id, IdentityProviderMapperRepresentation rep) {
    requireManage();
    requireSafeMapper(rep);
    kcResource.update(id, rep);
  }

  @DELETE
  @Path("mappers/{id}")
  public void delete(@PathParam("id") String id) {
    requireManage();
    kcResource.delete(id);
  }

  private void requireManage() {
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to manage identity providers for %s", organization.getId()));
    }
  }

  /**
   * Restrict a delegated organization admin
   */
  private void requireSafeMapper(IdentityProviderMapperRepresentation mapper) {
    if (!auth.hasManageOrgs() && !IdentityProviders.isMapperAllowedForOrgAdmin(mapper)) {
      String type = mapper == null ? null : mapper.getIdentityProviderMapper();
      throw new ForbiddenException(
          String.format(
              "Identity provider mapper type '%s' is not permitted for organization-scoped identity"
                  + " provider management of %s. Only attribute and username mappers are allowed.",
              type, organization.getId()));
    }
  }
}

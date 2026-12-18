package io.phasetwo.service.resource;

import static io.phasetwo.service.Orgs.ORG_AUTH_FLOW_ALIAS;
import static io.phasetwo.service.Orgs.ORG_CONFIG_SHARED_IDPS_KEY;
import static io.phasetwo.service.Orgs.ORG_CONFIG_VALIDATE_IDP_KEY;
import static io.phasetwo.service.Orgs.ORG_DEFAULT_POST_BROKER_FLOW_KEY;
import static io.phasetwo.service.Orgs.ORG_DEFAULT_SYNC_MODE_KEY;
import static io.phasetwo.service.Orgs.ORG_DOMAIN_CONFIG_KEY;
import static io.phasetwo.service.Orgs.ORG_OWNER_CONFIG_KEY;
import static io.phasetwo.service.Orgs.ORG_SHARED_IDP_KEY;
import static io.phasetwo.service.Orgs.ORG_VALIDATION_PENDING_CONFIG_KEY;

import com.google.common.base.Strings;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.representation.LinkIdp;
import io.phasetwo.service.util.IdentityProviders;
import io.phasetwo.service.util.IdpInitiatedClients;
import io.phasetwo.service.util.OutboundTargets;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.client.clienttype.ClientTypeException;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.AuthenticationFlowModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.ModelDuplicateException;
import org.keycloak.models.ModelValidationException;
import org.keycloak.models.utils.ModelToRepresentation;
import org.keycloak.models.utils.RepresentationToModel;
import org.keycloak.models.utils.StripSecretsUtils;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ComponentRepresentation;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.keycloak.representations.idm.TestLdapConnectionRepresentation;
import org.keycloak.services.ErrorResponse;
import org.keycloak.services.ErrorResponseException;
import org.keycloak.services.clientpolicy.ClientPolicyException;
import org.keycloak.services.clientpolicy.context.AdminClientRegisterContext;
import org.keycloak.services.clientpolicy.context.AdminClientRegisteredContext;
import org.keycloak.services.managers.ClientManager;
import org.keycloak.services.managers.LDAPServerCapabilitiesManager;
import org.keycloak.services.resources.admin.AdminRoot;
import org.keycloak.validation.ValidationUtil;

@JBossLog
public class IdentityProvidersResource extends OrganizationAdminResource {

  private final OrganizationModel organization;

  public IdentityProvidersResource(
      OrganizationAdminResource parent, OrganizationModel organization) {
    super(parent);
    this.organization = organization;
  }

  @Path("{alias}")
  public IdentityProviderResource identityProvider(@PathParam("alias") String alias) {
    org.keycloak.services.resources.admin.IdentityProviderResource kcResource =
        getIdpResource().getIdentityProvider(alias);
    if (!canManageIdp()) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to manage identity provider %s for %s",
              alias, organization.getId()));
    }

    IdentityProviderRepresentation provider = kcResource.getIdentityProvider();
    var orgs =
        IdentityProviders.getAttributeMultivalued(provider.getConfig(), ORG_OWNER_CONFIG_KEY);
    if (!orgs.contains(organization.getId())) {
      throw new NotFoundException(String.format("%s not found", alias));
    }
    return new IdentityProviderResource(this, organization, alias, kcResource);
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  public Stream<IdentityProviderRepresentation> getIdentityProviders() {
    Stream<IdentityProviderModel> owned =
        orgs.getIdentityProvidersStream(realm, ORG_OWNER_CONFIG_KEY, organization.getId(), false);

    return owned
        .filter(provider -> canViewIdp())
        .filter(this::idpInOrg)
        .map(
            provider ->
                StripSecretsUtils.stripSecrets(
                    session, ModelToRepresentation.toRepresentation(session, realm, provider)));
  }

  protected void idpDefaults(
      IdentityProviderRepresentation representation, Optional<LinkIdp> linkIdp) {
    String syncMode =
        linkIdp
            .map(LinkIdp::getSyncMode)
            .orElse(
                Optional.ofNullable(realm.getAttribute(ORG_DEFAULT_SYNC_MODE_KEY)).orElse("FORCE"));
    String postBrokerFlow =
        linkIdp
            .map(LinkIdp::getPostBrokerFlow)
            .orElse(
                Optional.ofNullable(realm.getAttribute(ORG_DEFAULT_POST_BROKER_FLOW_KEY))
                    .orElse(ORG_AUTH_FLOW_ALIAS));
    log.debugf(
        "using syncMode %s, postBrokerFlow %s for idp %s",
        syncMode, postBrokerFlow, representation.getAlias());
    representation.setHideOnLogin(true);
    representation.getConfig().put(IdentityProviderModel.SYNC_MODE, syncMode);
    representation.setPostBrokerLoginFlowAlias(postBrokerFlow);

    var isSharedIdpsConfigEnabled = realm.getAttribute(ORG_CONFIG_SHARED_IDPS_KEY, false);

    if (isSharedIdpsConfigEnabled) {
      IdentityProviders.addMultiOrganization(organization, representation);
    } else {
      representation.getConfig().put(ORG_SHARED_IDP_KEY, "false");
      IdentityProviders.setAttributeMultivalued(
          representation.getConfig(), ORG_OWNER_CONFIG_KEY, Set.of(organization.getId()));
    }

    // add the domains, if present in the link rep
    linkIdp.ifPresent(
        link -> {
          Set<String> domains = link.getDomains();
          if (domains != null && domains.size() > 0) {
            IdentityProviders.setAttributeMultivalued(
                representation.getConfig(), ORG_DOMAIN_CONFIG_KEY, domains);
          }
        });
  }

  private void deactivateOtherIdps(
      IdentityProviderRepresentation representation, boolean unlink, String orgId) {
    if (!unlink) return; // nothing to do
    if (representation.isEnabled()) {
      orgs.getIdentityProvidersStream(realm, ORG_OWNER_CONFIG_KEY, organization.getId(), false)
          .forEach(
              provider -> {
                IdentityProviders.removeOrganization(orgId, provider);
                session.identityProviders().update(provider); // weird that this is necessary
              });
    }
  }

  private Response createdResponse(IdentityProviderRepresentation representation) {
    return Response.created(
            session
                .getContext()
                .getUri()
                .getAbsolutePathBuilder()
                .path(representation.getAlias())
                .build())
        .build();
  }

  private LinkIdp linkFromRep(IdentityProviderRepresentation representation) {
    LinkIdp link = new LinkIdp();
    link.setAlias(representation.getAlias());
    link.setPostBrokerFlow(representation.getPostBrokerLoginFlowAlias());
    Map<String, String> config = representation.getConfig();
    if (config != null) {
      link.setSyncMode(config.get(IdentityProviderModel.SYNC_MODE));
    }
    return link;
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createIdentityProvider(IdentityProviderRepresentation representation) {
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to create identity providers for %s", organization.getId()));
    }

    // The owning organization(s) are assigned server-side from the caller's organization (see
    // idpDefaults). Ignore any home.idp.discovery.org / .shared supplied in the request body so
    // ownership cannot be set to another organization: with shared IdPs enabled,
    // addMultiOrganization would otherwise keep a client-supplied owner id and only append the
    // caller's org.
    if (representation.getConfig() != null) {
      representation.getConfig().remove(ORG_OWNER_CONFIG_KEY);
      representation.getConfig().remove(ORG_SHARED_IDP_KEY);
    }

    // A delegated organization admin does not control the broker login flows. Pin first-broker
    // login to the realm default (or none, when the realm has no default), so a delegated admin
    // cannot supply an arbitrary (e.g. auto-link) first-broker flow. Drop any requested post-broker
    // flow: idpDefaults only falls back to the organization flow when none is given, and keeps any
    // other value (including a blank one, which removes the post-broker flow). A realm admin
    // (manage-organizations) keeps control of both.
    if (!auth.hasManageOrgs()) {
      AuthenticationFlowModel realmFirstBrokerFlow = realm.getFirstBrokerLoginFlow();
      representation.setFirstBrokerLoginFlowAlias(
          realmFirstBrokerFlow != null ? realmFirstBrokerFlow.getAlias() : null);
      representation.setPostBrokerLoginFlowAlias(null);
    }

    idpDefaults(representation, Optional.of(linkFromRep(representation)));
    if (realm.getAttribute(ORG_CONFIG_VALIDATE_IDP_KEY, false)) {
      representation.getConfig().put(ORG_VALIDATION_PENDING_CONFIG_KEY, "true");
    }
    deactivateOtherIdps(
        representation,
        !IdentityProviders.isMultipleIdpsConfigEnabled(realm),
        organization.getId());

    Response resp = getIdpResource().create(representation);
    if (resp.getStatus() == Response.Status.CREATED.getStatusCode()) {
      return createdResponse(representation);
    } else {
      return resp;
    }
  }

  /**
   * Creates the SAML client used for IdP-initiated SSO with one of this organization's identity
   * providers. Only the IdP-initiated client shape is accepted (see {@link IdpInitiatedClients});
   * the identity provider does not have to exist yet, because the IdP wizard creates the client
   * first. The organization is recorded on the client server-side.
   */
  @POST
  @Path("clients")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response createIdentityProviderClient(Map<String, Object> body) {
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to create identity providers for %s", organization.getId()));
    }

    ClientRepresentation representation;
    try {
      representation = IdpInitiatedClients.toClientRepresentation(body, organization.getId());
    } catch (IdpInitiatedClients.InvalidClientException e) {
      throw ErrorResponse.error(e.getMessage(), Response.Status.BAD_REQUEST);
    }

    // If the paired identity provider already exists, it must belong to this organization.
    String alias = representation.getAttributes().get(IdpInitiatedClients.ATTR_IDP_ALIAS);
    IdentityProviderModel existing = session.identityProviders().getByAlias(alias);
    if (existing != null && !idpInOrg(existing)) {
      throw ErrorResponse.error(
          String.format(
              "Identity provider %s does not belong to organization %s",
              alias, organization.getId()),
          Response.Status.BAD_REQUEST);
    }

    ClientModel clientModel;
    try {
      session.clientPolicy().triggerOnEvent(new AdminClientRegisterContext(representation, auth));

      clientModel = ClientManager.createClient(session, realm, representation);

      adminEvent
          .operation(OperationType.CREATE)
          .resourcePath(session.getContext().getUri(), clientModel.getId())
          .representation(representation)
          .success();

      ValidationUtil.validateClient(
          session,
          clientModel,
          true,
          (r) -> {
            session.getTransactionManager().setRollbackOnly();
            throw new ErrorResponseException(
                "invalid_input",
                r.getAllLocalizedErrorsAsString(
                    AdminRoot.getMessages(session, realm, auth.getToken().getLocale())),
                Response.Status.BAD_REQUEST);
          });

      session.clientPolicy().triggerOnEvent(new AdminClientRegisteredContext(clientModel, auth));
    } catch (ModelDuplicateException e) {
      throw ErrorResponse.exists("Client " + representation.getClientId() + " already exists");
    } catch (ClientPolicyException cpe) {
      throw new ErrorResponseException(
          cpe.getError(), cpe.getErrorDetail(), Response.Status.BAD_REQUEST);
    } catch (ModelValidationException e) {
      throw new ErrorResponseException(
          "validation error", e.getMessage(), Response.Status.BAD_REQUEST);
    } catch (ClientTypeException cte) {
      throw ErrorResponse.error(cte.getMessage(), cte.getParameters(), Response.Status.BAD_REQUEST);
    }
    return Response.created(
            session
                .getContext()
                .getUri()
                .getAbsolutePathBuilder()
                .path(clientModel.getId())
                .build())
        .build();
  }

  @POST
  @Path("link")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response linkIdp(LinkIdp linkIdp) {
    // authz
    if (!auth.hasManageOrgs()) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to link identity providers for %s", organization.getId()));
    }

    // get an idp with the same alias
    IdentityProviderModel idp = session.identityProviders().getByAlias(linkIdp.getAlias());
    if (idp == null) {
      throw new NotFoundException(String.format("No IdP found with alias %s", linkIdp.getAlias()));
    }
    if (!idp.isEnabled()) {
      throw new BadRequestException(
          String.format("Cannot link disabled IdP %s", linkIdp.getAlias()));
    }

    IdentityProviderRepresentation representation =
        ModelToRepresentation.toRepresentation(session, realm, idp);
    idpDefaults(representation, Optional.of(linkIdp));
    if (!Strings.isNullOrEmpty(linkIdp.getSyncMode())) {
      representation.getConfig().put("syncMode", linkIdp.getSyncMode());
    }
    if (!Strings.isNullOrEmpty(linkIdp.getPostBrokerFlow())) {
      representation.setPostBrokerLoginFlowAlias(linkIdp.getPostBrokerFlow());
    }

    deactivateOtherIdps(
        representation,
        !IdentityProviders.isMultipleIdpsConfigEnabled(realm),
        organization.getId());

    try {
      IdentityProviderModel updated = RepresentationToModel.toModel(realm, representation, session);
      session.identityProviders().update(updated);
      return createdResponse(representation);
    } catch (Exception e) {
      throw new InternalServerErrorException(
          String.format("Error updating IdP %s", representation.getAlias()), e);
    }
  }

  // xxx

  @POST
  @Path("import-config")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, String> importConfig(Map<String, Object> data) throws IOException {
    // A delegated org admin must not be able to make the server fetch an arbitrary internal URL
    // (SSRF). A full realm admin is trusted. Only the from-url import path makes an outbound
    // request.
    if (!auth.hasManageOrgs()
        && data != null
        && data.get("fromUrl") instanceof String fromUrl
        && !fromUrl.isBlank()) {
      OutboundTargets.requirePublicTarget(fromUrl, Set.of("http", "https"));
    }
    return getIdpResource().importFrom(data);
  }

  @POST
  @Path("import-config")
  @Consumes(MediaType.MULTIPART_FORM_DATA)
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, String> importConfig() throws IOException {
    return getIdpResource().importFrom();
  }

  private boolean idpInOrg(IdentityProviderModel provider) {
    var orgs =
        IdentityProviders.getAttributeMultivalued(provider.getConfig(), ORG_OWNER_CONFIG_KEY);
    return orgs.contains(organization.getId());
  }

  private org.keycloak.services.resources.admin.IdentityProvidersResource getIdpResource() {
    OrganizationAdminPermissionEvaluator authEval =
        new OrganizationAdminPermissionEvaluator(organization, auth, permissions);
    return new org.keycloak.services.resources.admin.IdentityProvidersResource(
        realm, session, authEval, adminEvent);
  }

  @Path("test-ldap-connection")
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response testLDAPConnection(TestLdapConnectionRepresentation config) {
    // Testing an LDAP connection makes the server open a caller-chosen socket; it must require
    // manage-identity-providers, not merely view, and a delegated org admin must not be able to aim
    // it at internal hosts (SSRF / port scan).
    if (!auth.hasManageOrgs() && !auth.hasOrgManageIdentityProviders(organization)) {
      throw new NotAuthorizedException(
          String.format(
              "Insufficient permission to test LDAP connections for %s", organization.getId()));
    }
    if (!auth.hasManageOrgs()
        && config != null
        && !Strings.isNullOrEmpty(config.getConnectionUrl())) {
      OutboundTargets.requirePublicTarget(config.getConnectionUrl(), Set.of("ldap", "ldaps"));
    }
    try {
      LDAPServerCapabilitiesManager.testLDAP(config, session, realm);
      return Response.noContent().build();
    } catch (Exception e) {
      throw new BadRequestException("LDAP test error");
    }
  }

  @POST
  @Path("ldap")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(ComponentRepresentation rep) {
    // make a realm
    // set generic login theme
    // create a client for the core realm
    // create an idp in the core realm
    return null;
  }

  private boolean canViewIdp() {
    var isSharedIdpsConfigEnabled = realm.getAttribute(ORG_CONFIG_SHARED_IDPS_KEY, false);

    if (!isSharedIdpsConfigEnabled) {
      return true;
    }

    return auth.hasOrgViewIdentityProviders(organization) || auth.hasViewOrgs();
  }

  private boolean canManageIdp() {
    var isSharedIdpsConfigEnabled = realm.getAttribute(ORG_CONFIG_SHARED_IDPS_KEY, false);

    if (!isSharedIdpsConfigEnabled) {
      return true;
    }

    return auth.hasManageOrgs() || auth.hasOrgManageIdentityProviders(organization);
  }
}

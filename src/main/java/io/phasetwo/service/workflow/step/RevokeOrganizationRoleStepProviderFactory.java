package io.phasetwo.service.workflow.step;

import com.google.auto.service.AutoService;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;

/** Creates {@link RevokeOrganizationRoleStepProvider}. */
@AutoService(WorkflowStepProviderFactory.class)
public class RevokeOrganizationRoleStepProviderFactory
    extends AbstractOrganizationStepProviderFactory<RevokeOrganizationRoleStepProvider> {

  public static final String ID = "ext-org-revoke-role";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RevokeOrganizationRoleStepProvider create(KeycloakSession session, ComponentModel model) {
    return new RevokeOrganizationRoleStepProvider(session, model);
  }

  @Override
  public String getHelpText() {
    return "Revokes one or more organization roles from the user";
  }

  @Override
  boolean allowsAnyOrganization() {
    return true;
  }

  @Override
  void validateSettings(ComponentModel step) {
    requireRole(step);
    validateHeldFor(step);
  }
}

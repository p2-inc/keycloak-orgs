package io.phasetwo.service.workflow.step;

import com.google.auto.service.AutoService;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;

/** Creates {@link GrantOrganizationRoleStepProvider}. */
@AutoService(WorkflowStepProviderFactory.class)
public class GrantOrganizationRoleStepProviderFactory
    extends AbstractOrganizationStepProviderFactory<GrantOrganizationRoleStepProvider> {

  public static final String ID = "ext-org-grant-role";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public GrantOrganizationRoleStepProvider create(KeycloakSession session, ComponentModel model) {
    return new GrantOrganizationRoleStepProvider(session, model);
  }

  @Override
  public String getHelpText() {
    return "Grants one or more organization roles to the user";
  }

  @Override
  boolean allowsAnyOrganization() {
    return false;
  }

  @Override
  void validateSettings(ComponentModel step) {
    requireRole(step);
  }
}

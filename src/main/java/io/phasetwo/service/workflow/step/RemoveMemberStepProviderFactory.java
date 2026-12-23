package io.phasetwo.service.workflow.step;

import com.google.auto.service.AutoService;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;

/** Creates {@link RemoveMemberStepProvider}. */
@AutoService(WorkflowStepProviderFactory.class)
public class RemoveMemberStepProviderFactory
    extends AbstractOrganizationStepProviderFactory<RemoveMemberStepProvider> {

  public static final String ID = "ext-org-remove-member";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RemoveMemberStepProvider create(KeycloakSession session, ComponentModel model) {
    return new RemoveMemberStepProvider(session, model);
  }

  @Override
  public String getHelpText() {
    return "Removes the user from an organization";
  }

  @Override
  boolean allowsAnyOrganization() {
    return true;
  }

  @Override
  void validateSettings(ComponentModel step) {
    validateHeldFor(step);
  }
}

package io.phasetwo.service.workflow.step;

import com.google.auto.service.AutoService;
import org.keycloak.component.ComponentModel;
import org.keycloak.component.ComponentValidationException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;

/** Creates {@link SetMemberAttributeStepProvider}. */
@AutoService(WorkflowStepProviderFactory.class)
public class SetMemberAttributeStepProviderFactory
    extends AbstractOrganizationStepProviderFactory<SetMemberAttributeStepProvider> {

  public static final String ID = "ext-org-set-member-attribute";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public SetMemberAttributeStepProvider create(KeycloakSession session, ComponentModel model) {
    return new SetMemberAttributeStepProvider(session, model);
  }

  @Override
  public String getHelpText() {
    return "Sets an attribute on the membership of the user in an organization";
  }

  @Override
  boolean allowsAnyOrganization() {
    return true;
  }

  @Override
  void validateSettings(ComponentModel step) {
    requireValues(step, SetMemberAttributeStepProvider.CONFIG_KEY);
    requireValues(step, SetMemberAttributeStepProvider.CONFIG_VALUE);
    if (step.getConfig().getList(SetMemberAttributeStepProvider.CONFIG_KEY).size() > 1) {
      throw new ComponentValidationException(ID + " accepts exactly one key");
    }
  }
}

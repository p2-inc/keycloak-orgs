package io.phasetwo.service.workflow.step;

import com.google.auto.service.AutoService;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;

/** Creates {@link AddMemberStepProvider}. */
@AutoService(WorkflowStepProviderFactory.class)
public class AddMemberStepProviderFactory
    extends AbstractOrganizationStepProviderFactory<AddMemberStepProvider> {

  public static final String ID = "ext-org-add-member";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public AddMemberStepProvider create(KeycloakSession session, ComponentModel model) {
    return new AddMemberStepProvider(session, model);
  }

  @Override
  public String getHelpText() {
    return "Adds the user to an organization";
  }

  @Override
  boolean allowsAnyOrganization() {
    return false;
  }
}

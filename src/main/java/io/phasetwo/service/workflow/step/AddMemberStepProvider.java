package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationModel;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Adds the user to the organization. */
public class AddMemberStepProvider extends AbstractOrganizationStepProvider {

  AddMemberStepProvider(KeycloakSession session, ComponentModel model) {
    super(session, model);
  }

  @Override
  void run(OrganizationModel org, UserModel user) {
    org.grantMembership(user);
  }
}

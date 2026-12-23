package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.util.Memberships;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Removes the user from the organization, along with their roles there. */
public class RemoveMemberStepProvider extends AbstractOrganizationStepProvider {

  RemoveMemberStepProvider(KeycloakSession session, ComponentModel model) {
    super(session, model);
  }

  @Override
  void run(OrganizationModel org, UserModel user) {
    Memberships.removeMember(session, realm(), org, user);
  }
}

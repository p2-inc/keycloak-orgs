package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationModel;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Grants organization roles to the user, who must be a member or be added as one. */
public class GrantOrganizationRoleStepProvider extends AbstractOrganizationStepProvider {

  static final String CONFIG_ADD_MEMBER = "add-member";

  GrantOrganizationRoleStepProvider(KeycloakSession session, ComponentModel model) {
    super(session, model);
  }

  @Override
  void run(OrganizationModel org, UserModel user) {
    // Granting a role to a user who is not a member does nothing, without an error.
    if (!org.hasMembership(user)) {
      if (!model.get(CONFIG_ADD_MEMBER, false)) {
        warn(org.getId(), user, "cannot grant roles to a user who is not a member");
        return;
      }
      org.grantMembership(user);
    }
    forEachRole(org, user, role -> role.grantRole(user));
  }
}

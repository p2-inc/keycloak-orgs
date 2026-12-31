package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationModel;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Revokes organization roles from the user. */
public class RevokeOrganizationRoleStepProvider extends AbstractOrganizationStepProvider {

  RevokeOrganizationRoleStepProvider(KeycloakSession session, ComponentModel model) {
    super(session, model);
  }

  @Override
  void run(OrganizationModel org, UserModel user) {
    forEachRole(
        org,
        user,
        role -> {
          if (isHeldLongEnough(role.getGrantedAt(user))) role.revokeRole(user);
        });
  }
}

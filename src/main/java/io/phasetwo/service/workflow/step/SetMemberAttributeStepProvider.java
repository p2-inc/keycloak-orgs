package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationMemberModel;
import io.phasetwo.service.model.OrganizationModel;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Sets an attribute on the membership of the user, replacing the values it had. */
public class SetMemberAttributeStepProvider extends AbstractOrganizationStepProvider {

  static final String CONFIG_KEY = "key";
  static final String CONFIG_VALUE = "value";

  SetMemberAttributeStepProvider(KeycloakSession session, ComponentModel model) {
    super(session, model);
  }

  @Override
  void run(OrganizationModel org, UserModel user) {
    OrganizationMemberModel membership = org.getMembershipDetails(user);
    if (membership == null) {
      warn(org.getId(), user, "cannot set an attribute for a user who is not a member");
      return;
    }
    membership.setAttribute(model.get(CONFIG_KEY).strip(), model.getConfig().getList(CONFIG_VALUE));
  }
}

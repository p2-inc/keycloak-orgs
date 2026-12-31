package io.phasetwo.service.workflow.event;

import io.phasetwo.service.model.OrganizationModel.OrganizationRoleEvent;
import io.phasetwo.service.workflow.WorkflowReferences;
import io.phasetwo.service.workflow.WorkflowReferences.RoleReference;
import org.keycloak.models.KeycloakSession;

/**
 * Matches a role event by role name and organization.
 *
 * @param <E> the type of event
 */
public class RoleEventProvider<E extends OrganizationRoleEvent>
    extends AbstractOrganizationEventProvider<E> {

  RoleEventProvider(
      KeycloakSession session, String parameter, String providerId, Class<E> eventType) {
    super(session, parameter, providerId, eventType);
  }

  @Override
  boolean matches(E event, String parameter) {
    RoleReference reference = WorkflowReferences.parseRole(parameter);
    return reference.role().equals(event.getRoleName())
        && isInOrganization(event, reference.organization());
  }
}

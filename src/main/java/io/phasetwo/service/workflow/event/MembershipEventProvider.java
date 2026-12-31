package io.phasetwo.service.workflow.event;

import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.workflow.WorkflowReferences;
import org.keycloak.models.KeycloakSession;

/**
 * Matches a membership event by organization.
 *
 * @param <E> the type of event
 */
public class MembershipEventProvider<E extends OrganizationMembershipEvent>
    extends AbstractOrganizationEventProvider<E> {

  MembershipEventProvider(
      KeycloakSession session, String parameter, String providerId, Class<E> eventType) {
    super(session, parameter, providerId, eventType);
  }

  @Override
  boolean matches(E event, String parameter) {
    return isInOrganization(event, WorkflowReferences.parseOrganization(parameter));
  }
}

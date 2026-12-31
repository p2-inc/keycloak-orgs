package io.phasetwo.service.workflow.event;

import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.workflow.OrganizationResolver;
import io.phasetwo.service.workflow.WorkflowReferences;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.AbstractWorkflowEventProvider;
import org.keycloak.models.workflow.ResourceType;
import org.keycloak.models.workflow.WorkflowExecutionContext;
import org.keycloak.provider.ProviderEvent;

/**
 * Starts workflows on one type of organization event. The workflow runs on the user of the event.
 *
 * <p>Keycloak creates every event provider, without a parameter, for every event in the realm, so
 * the constructor does no work and the parameter is parsed only when it is evaluated.
 *
 * @param <E> the type of event
 */
abstract class AbstractOrganizationEventProvider<E extends OrganizationMembershipEvent>
    extends AbstractWorkflowEventProvider {

  private final Class<E> eventType;

  AbstractOrganizationEventProvider(
      KeycloakSession session, String parameter, String providerId, Class<E> eventType) {
    super(session, parameter, providerId);
    this.eventType = eventType;
  }

  /** Whether the event matches the parameter, which is not null. */
  abstract boolean matches(E event, String parameter);

  @Override
  public ResourceType getSupportedResourceType() {
    return ResourceType.USERS;
  }

  @Override
  public boolean supports(ProviderEvent event) {
    return eventType.isInstance(event);
  }

  @Override
  protected String resolveResourceId(ProviderEvent event) {
    return eventType.cast(event).getUserId();
  }

  @Override
  public boolean evaluate(WorkflowExecutionContext context) {
    if (!super.evaluate(context)) return false;
    Object event = context.getEvent().getEvent();
    return eventType.isInstance(event)
        && (configParameter == null || matches(eventType.cast(event), configParameter));
  }

  boolean isInOrganization(E event, String reference) {
    return WorkflowReferences.ANY_ORGANIZATION.equals(reference)
        || OrganizationResolver.resolve(session, session.getContext().getRealm(), reference)
            .filter(org -> org.getId().equals(event.getOrganizationId()))
            .isPresent();
  }
}

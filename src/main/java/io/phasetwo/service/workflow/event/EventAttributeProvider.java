package io.phasetwo.service.workflow.event;

import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.workflow.WorkflowReferences;
import io.phasetwo.service.workflow.WorkflowReferences.AttributeReference;
import java.util.List;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.AbstractWorkflowEventProvider;
import org.keycloak.models.workflow.ResourceType;
import org.keycloak.models.workflow.WorkflowEvent;
import org.keycloak.models.workflow.WorkflowExecutionContext;

/**
 * Filters the organization events of the other providers by an attribute of the organization. It
 * never starts a workflow by itself, because it supports no events of its own.
 */
public class EventAttributeProvider extends AbstractWorkflowEventProvider {

  EventAttributeProvider(KeycloakSession session, String parameter, String providerId) {
    super(session, parameter, providerId);
  }

  @Override
  public ResourceType getSupportedResourceType() {
    return ResourceType.USERS;
  }

  /** Does not call the inherited method, which only accepts events that this provider created. */
  @Override
  public boolean evaluate(WorkflowExecutionContext context) {
    AttributeReference attribute = WorkflowReferences.parseAttribute(configParameter);
    WorkflowEvent event = context.getEvent();
    if (event == null || !(event.getEvent() instanceof OrganizationMembershipEvent trigger)) {
      return false;
    }
    List<String> values = trigger.getOrganization().getAttributes().get(attribute.key());
    if (values == null) return false;
    return attribute.value().map(values::contains).orElse(!values.isEmpty());
  }
}

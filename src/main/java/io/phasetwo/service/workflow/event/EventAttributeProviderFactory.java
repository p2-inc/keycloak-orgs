package io.phasetwo.service.workflow.event;

import com.google.auto.service.AutoService;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowEventProviderFactory;

/** Filters organization events by an attribute of the organization. */
@AutoService(WorkflowEventProviderFactory.class)
public class EventAttributeProviderFactory
    implements WorkflowEventProviderFactory<EventAttributeProvider> {

  public static final String ID = "ext-org-event-attribute";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public EventAttributeProvider create(KeycloakSession session, String parameter) {
    return new EventAttributeProvider(session, parameter, ID);
  }
}

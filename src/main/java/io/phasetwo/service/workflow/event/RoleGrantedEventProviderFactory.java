package io.phasetwo.service.workflow.event;

import com.google.auto.service.AutoService;
import io.phasetwo.service.model.OrganizationModel.RoleGrantedEvent;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowEventProvider;
import org.keycloak.models.workflow.WorkflowEventProviderFactory;

/** Starts a workflow when a user is granted an organization role. */
@AutoService(WorkflowEventProviderFactory.class)
public class RoleGrantedEventProviderFactory
    implements WorkflowEventProviderFactory<WorkflowEventProvider> {

  public static final String ID = "ext-org-role-granted";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public WorkflowEventProvider create(KeycloakSession session, String parameter) {
    return new RoleEventProvider<>(session, parameter, ID, RoleGrantedEvent.class);
  }
}

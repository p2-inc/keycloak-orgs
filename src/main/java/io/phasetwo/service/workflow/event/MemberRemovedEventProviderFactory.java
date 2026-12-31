package io.phasetwo.service.workflow.event;

import com.google.auto.service.AutoService;
import io.phasetwo.service.model.OrganizationModel.MemberRemovedEvent;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowEventProvider;
import org.keycloak.models.workflow.WorkflowEventProviderFactory;

/** Starts a workflow when a user is removed from an organization. */
@AutoService(WorkflowEventProviderFactory.class)
public class MemberRemovedEventProviderFactory
    implements WorkflowEventProviderFactory<WorkflowEventProvider> {

  public static final String ID = "ext-org-member-removed";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public WorkflowEventProvider create(KeycloakSession session, String parameter) {
    return new MembershipEventProvider<>(session, parameter, ID, MemberRemovedEvent.class);
  }
}

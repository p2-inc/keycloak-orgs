package io.phasetwo.service.workflow.condition;

import com.google.auto.service.AutoService;
import io.phasetwo.service.workflow.WorkflowReferences;
import io.phasetwo.service.workflow.WorkflowReferences.TimedReference;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowConditionProviderFactory;

/** Checks whether the user has had an organization role for at least some time. */
@AutoService(WorkflowConditionProviderFactory.class)
public class RoleHeldForConditionProviderFactory
    implements WorkflowConditionProviderFactory<RoleConditionProvider> {

  public static final String ID = "ext-org-role-held-for";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RoleConditionProvider create(KeycloakSession session, String parameter) {
    TimedReference timed = WorkflowReferences.parseTimed(parameter);
    return new RoleConditionProvider(
        session, WorkflowReferences.parseRole(timed.reference()), timed.heldFor());
  }
}

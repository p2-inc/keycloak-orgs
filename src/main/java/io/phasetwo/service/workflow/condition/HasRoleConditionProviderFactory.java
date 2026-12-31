package io.phasetwo.service.workflow.condition;

import com.google.auto.service.AutoService;
import io.phasetwo.service.workflow.WorkflowReferences;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowConditionProviderFactory;

/** Checks whether the user has a role in an organization, or in any organization. */
@AutoService(WorkflowConditionProviderFactory.class)
public class HasRoleConditionProviderFactory
    implements WorkflowConditionProviderFactory<RoleConditionProvider> {

  public static final String ID = "ext-org-has-role";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RoleConditionProvider create(KeycloakSession session, String parameter) {
    return new RoleConditionProvider(session, WorkflowReferences.parseRole(parameter), null);
  }
}

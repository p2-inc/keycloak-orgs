package io.phasetwo.service.workflow.condition;

import com.google.auto.service.AutoService;
import io.phasetwo.service.workflow.WorkflowReferences;
import io.phasetwo.service.workflow.WorkflowReferences.TimedReference;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowConditionProviderFactory;

/** Checks whether the user has been a member of an organization for at least some time. */
@AutoService(WorkflowConditionProviderFactory.class)
public class MemberForConditionProviderFactory
    implements WorkflowConditionProviderFactory<MembershipConditionProvider> {

  public static final String ID = "ext-org-member-for";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public MembershipConditionProvider create(KeycloakSession session, String parameter) {
    TimedReference timed = WorkflowReferences.parseTimed(parameter);
    return new MembershipConditionProvider(
        session, WorkflowReferences.parseOrganization(timed.reference()), timed.heldFor());
  }
}

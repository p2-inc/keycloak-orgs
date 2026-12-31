package io.phasetwo.service.workflow.condition;

import com.google.auto.service.AutoService;
import io.phasetwo.service.workflow.WorkflowReferences;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.workflow.WorkflowConditionProviderFactory;

/** Checks whether the user is a member of an organization, or of any organization. */
@AutoService(WorkflowConditionProviderFactory.class)
public class IsMemberConditionProviderFactory
    implements WorkflowConditionProviderFactory<MembershipConditionProvider> {

  public static final String ID = "ext-org-is-member";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public MembershipConditionProvider create(KeycloakSession session, String parameter) {
    return new MembershipConditionProvider(
        session,
        parameter == null
            ? WorkflowReferences.ANY_ORGANIZATION
            : WorkflowReferences.parseOrganization(parameter),
        null);
  }
}

package io.phasetwo.service.workflow.step;

import static io.phasetwo.service.workflow.step.AbstractOrganizationStepProvider.CONFIG_HELD_FOR;
import static io.phasetwo.service.workflow.step.AbstractOrganizationStepProvider.CONFIG_ORGANIZATION;
import static io.phasetwo.service.workflow.step.AbstractOrganizationStepProvider.CONFIG_ROLE;

import io.phasetwo.service.workflow.WorkflowReferences;
import java.util.List;
import java.util.Set;
import org.keycloak.common.util.DurationConverter;
import org.keycloak.component.ComponentModel;
import org.keycloak.component.ComponentValidationException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.workflow.ResourceType;
import org.keycloak.models.workflow.WorkflowInvalidStateException;
import org.keycloak.models.workflow.WorkflowStepProvider;
import org.keycloak.models.workflow.WorkflowStepProviderFactory;
import org.keycloak.representations.workflows.WorkflowConstants;

/**
 * Validates the configuration of a step when its workflow is saved. Whether the organization and
 * roles exist is not checked, because a realm import can create workflows before organizations.
 *
 * @param <P> the type of step
 */
abstract class AbstractOrganizationStepProviderFactory<P extends AbstractOrganizationStepProvider>
    implements WorkflowStepProviderFactory<P> {

  /** Whether {@code organization: "*"} is allowed, for every organization the user belongs to. */
  abstract boolean allowsAnyOrganization();

  /** Checks the settings that are specific to the step. */
  void validateSettings(ComponentModel step) throws ComponentValidationException {}

  @Override
  public Set<ResourceType> getSupportedResourceTypes() {
    return Set.of(ResourceType.USERS);
  }

  @Override
  public void validateConfiguration(KeycloakSession session, RealmModel realm, ComponentModel step)
      throws ComponentValidationException {
    validateOrganization(realm, step);
    validateSettings(step);
  }

  static void validateHeldFor(ComponentModel step) {
    String heldFor = step.get(CONFIG_HELD_FOR);
    if (heldFor == null) return;
    try {
      WorkflowReferences.parseDuration(heldFor);
    } catch (WorkflowInvalidStateException e) {
      throw new ComponentValidationException(
          "Invalid held-for in " + step.getProviderId() + ". " + e.getMessage());
    }
  }

  static void requireRole(ComponentModel step) {
    requireValues(step, CONFIG_ROLE);
  }

  static void requireValues(ComponentModel step, String key) {
    List<String> values = step.getConfig().getList(key);
    if (values.isEmpty() || values.stream().anyMatch(v -> v == null || v.isBlank())) {
      throw new ComponentValidationException(
          step.getProviderId() + " requires " + key + ", and it must not be blank");
    }
  }

  private void validateOrganization(RealmModel realm, ComponentModel step) {
    List<String> organizations = step.getConfig().getList(CONFIG_ORGANIZATION);
    if (organizations.isEmpty()) {
      if (isEventUnavailable(realm, step)) {
        throw new ComponentValidationException(
            step.getProviderId()
                + " requires organization here, because the triggering event is only available to"
                + " steps that run immediately in a workflow that starts on an event");
      }
      return;
    }
    if (organizations.size() > 1
        || organizations.getFirst() == null
        || organizations.getFirst().isBlank()) {
      throw new ComponentValidationException(
          step.getProviderId() + " accepts exactly one organization, and it must not be blank");
    }
    if (!allowsAnyOrganization()
        && WorkflowReferences.ANY_ORGANIZATION.equals(organizations.getFirst().strip())) {
      throw new ComponentValidationException(
          step.getProviderId() + " requires a specific organization, not *");
    }
  }

  /**
   * Whether the step is certain to run without the event that started the workflow. A restart, a
   * retry or a manual activation also loses the event, which can only be handled when the step runs.
   */
  private static boolean isEventUnavailable(RealmModel realm, ComponentModel step) {
    if (isDelayed(step)) return true;
    ComponentModel workflow =
        step.getParentId() == null ? null : realm.getComponent(step.getParentId());
    if (workflow == null) return false;
    if (workflow.get(WorkflowConstants.CONFIG_SCHEDULE_AFTER) != null
        || workflow.get(WorkflowConstants.CONFIG_ON_EVENT) == null) {
      return true;
    }
    int priority = priority(step);
    return realm
        .getComponentsStream(workflow.getId(), WorkflowStepProvider.class.getName())
        .filter(other -> priority(other) < priority)
        .anyMatch(AbstractOrganizationStepProviderFactory::isDelayed);
  }

  private static boolean isDelayed(ComponentModel step) {
    return DurationConverter.isPositiveDuration(step.get(WorkflowConstants.CONFIG_AFTER));
  }

  private static int priority(ComponentModel step) {
    return step.get(WorkflowConstants.CONFIG_PRIORITY, Integer.MAX_VALUE);
  }
}

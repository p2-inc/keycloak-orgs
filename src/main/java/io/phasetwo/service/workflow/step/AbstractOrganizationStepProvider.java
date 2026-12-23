package io.phasetwo.service.workflow.step;

import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.util.Memberships;
import io.phasetwo.service.workflow.OrganizationResolver;
import io.phasetwo.service.workflow.WorkflowReferences;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import org.jboss.logging.Logger;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.workflow.WorkflowEvent;
import org.keycloak.models.workflow.WorkflowExecutionContext;
import org.keycloak.models.workflow.WorkflowStepProvider;

/**
 * Finds the user and the organizations that a step applies to. Service accounts and the default
 * admin of an organization are always skipped.
 *
 * <p>Keycloak retries a step that throws on every pass, without a limit. So anything that a retry
 * cannot fix is logged and skipped, only unexpected exceptions propagate, and every step can safely
 * run more than once.
 */
abstract class AbstractOrganizationStepProvider implements WorkflowStepProvider {

  static final String CONFIG_ORGANIZATION = "organization";
  static final String CONFIG_ROLE = "role";
  static final String CONFIG_HELD_FOR = "held-for";

  private static final Logger log = Logger.getLogger(AbstractOrganizationStepProvider.class);

  protected final KeycloakSession session;
  protected final ComponentModel model;

  AbstractOrganizationStepProvider(KeycloakSession session, ComponentModel model) {
    this.session = session;
    this.model = model;
  }

  /** Applies the step to one user in one organization. */
  abstract void run(OrganizationModel org, UserModel user);

  @Override
  public void run(WorkflowExecutionContext context) {
    UserModel user = session.users().getUserById(realm(), context.getResourceId());
    if (user == null) return;
    if (user.getServiceAccountClientLink() != null) {
      log.debugf("%s: skipping service account %s", describeStep(), user.getId());
      return;
    }
    for (OrganizationModel org : findOrganizations(context, user)) {
      if (Memberships.isDefaultAdmin(org, user)) {
        log.debugf("%s: skipping default admin of organization %s", describeStep(), org.getId());
      } else {
        run(org, user);
      }
    }
  }

  @Override
  public void close() {}

  /** Runs the action for each configured role, and logs a warning for those that do not exist. */
  void forEachRole(OrganizationModel org, UserModel user, Consumer<OrganizationRoleModel> action) {
    for (String name : model.getConfig().getList(CONFIG_ROLE)) {
      OrganizationRoleModel role = org.getRoleByName(name.strip());
      if (role == null) {
        warn(org.getId(), user, "role " + name + " not found");
      } else {
        action.accept(role);
      }
    }
  }

  /**
   * Whether a membership or role is old enough for the {@code held-for} setting of the step. Always
   * true without that setting. With it, never true if the start is not known.
   */
  boolean isHeldLongEnough(Date start) {
    String configured = model.get(CONFIG_HELD_FOR);
    if (configured == null) return true;
    Duration heldFor = WorkflowReferences.parseDuration(configured);
    return start != null && !start.toInstant().isAfter(WorkflowReferences.startedBy(heldFor));
  }

  void warn(String organization, UserModel user, String problem) {
    log.warnf(
        "%s: %s, organization %s, user %s. Skipping.",
        describeStep(), problem, organization, user.getId());
  }

  RealmModel realm() {
    return session.getContext().getRealm();
  }

  private List<OrganizationModel> findOrganizations(
      WorkflowExecutionContext context, UserModel user) {
    OrganizationProvider orgs = session.getProvider(OrganizationProvider.class);
    String configured = model.get(CONFIG_ORGANIZATION);

    if (configured != null) {
      String reference = WorkflowReferences.parseOrganization(configured);
      if (WorkflowReferences.ANY_ORGANIZATION.equals(reference)) {
        return orgs.getUserOrganizationsStream(realm(), user).toList();
      }
      List<OrganizationModel> found =
          OrganizationResolver.resolve(session, realm(), reference).stream().toList();
      if (found.isEmpty()) warn(reference, user, "organization not found");
      return found;
    }

    // The event is not stored. It is gone after a delay, after a retry, and when the workflow was
    // not started by an event. Its organization must be loaded again in this session.
    WorkflowEvent event = context.getEvent();
    if (event != null && event.getEvent() instanceof OrganizationMembershipEvent trigger) {
      OrganizationModel org = orgs.getOrganizationById(realm(), trigger.getOrganizationId());
      if (org != null) return List.of(org);
      warn(trigger.getOrganizationId(), user, "organization not found");
    } else {
      warn("(not set)", user, "no organization is set and the triggering event is not available");
    }
    return List.of();
  }

  private String describeStep() {
    return "Workflow step " + model.getProviderId() + " (" + model.getId() + ")";
  }
}

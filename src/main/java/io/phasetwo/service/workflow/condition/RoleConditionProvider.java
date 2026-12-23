package io.phasetwo.service.workflow.condition;

import io.phasetwo.service.model.jpa.entity.UserOrganizationRoleMappingEntity;
import io.phasetwo.service.workflow.WorkflowReferences.RoleReference;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Duration;
import java.util.List;
import org.keycloak.models.KeycloakSession;

/** True when the user has the role in the organization, optionally for a minimum time. */
public class RoleConditionProvider
    extends AbstractOrganizationConditionProvider<UserOrganizationRoleMappingEntity> {

  private final String role;

  RoleConditionProvider(KeycloakSession session, RoleReference reference, Duration heldFor) {
    super(session, UserOrganizationRoleMappingEntity.class, reference.organization(), heldFor);
    this.role = reference.role();
  }

  @Override
  Path<?> organization(Root<UserOrganizationRoleMappingEntity> row) {
    return row.get("role").get("organization");
  }

  @Override
  void restrict(
      CriteriaBuilder cb, Root<UserOrganizationRoleMappingEntity> row, List<Predicate> where) {
    where.add(cb.equal(row.get("role").get("name"), role));
  }
}

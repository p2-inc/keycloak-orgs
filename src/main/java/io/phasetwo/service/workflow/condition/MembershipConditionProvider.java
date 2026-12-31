package io.phasetwo.service.workflow.condition;

import io.phasetwo.service.model.jpa.entity.OrganizationMemberEntity;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Duration;
import java.util.List;
import org.keycloak.models.KeycloakSession;

/** True when the user is a member of the organization, optionally for a minimum time. */
public class MembershipConditionProvider
    extends AbstractOrganizationConditionProvider<OrganizationMemberEntity> {

  MembershipConditionProvider(KeycloakSession session, String organization, Duration heldFor) {
    super(session, OrganizationMemberEntity.class, organization, heldFor);
  }

  @Override
  Path<?> organization(Root<OrganizationMemberEntity> row) {
    return row.get("organization");
  }

  @Override
  void restrict(CriteriaBuilder cb, Root<OrganizationMemberEntity> row, List<Predicate> where) {}
}

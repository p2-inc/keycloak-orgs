package io.phasetwo.service.workflow.condition;

import static io.phasetwo.service.resource.OrganizationResourceProviderFactory.DEFAULT_ADMIN_USERNAME_PREFIX;

import io.phasetwo.service.workflow.OrganizationResolver;
import io.phasetwo.service.workflow.WorkflowReferences;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.workflow.ResourceType;
import org.keycloak.models.workflow.WorkflowConditionProvider;
import org.keycloak.models.workflow.WorkflowExecutionContext;
import org.keycloak.models.workflow.WorkflowInvalidStateException;

/**
 * A condition that is true when the user has at least one matching row, either a membership or a
 * role mapping. Evaluating one user and selecting users for a scheduled workflow share the same
 * criteria, so that both give the same answer.
 *
 * <p>With a minimum age, service accounts and the default admin of an organization never match.
 * Steps skip those users, so a schedule would otherwise select them on every pass and could leave no
 * room in the batch for anyone else. Without a minimum age they do match, because excluding them
 * would make the negated condition true for them.
 *
 * @param <E> the entity that holds the rows
 */
abstract class AbstractOrganizationConditionProvider<E> implements WorkflowConditionProvider {

  private final KeycloakSession session;
  private final Class<E> entity;
  private final String organization;
  private final Duration heldFor;

  AbstractOrganizationConditionProvider(
      KeycloakSession session, Class<E> entity, String organization, Duration heldFor) {
    this.session = session;
    this.entity = entity;
    this.organization = organization;
    this.heldFor = heldFor;
  }

  /** The path from a row to its organization. */
  abstract Path<?> organization(Root<E> row);

  /** Adds the criteria that are specific to the condition. */
  abstract void restrict(CriteriaBuilder cb, Root<E> row, List<Predicate> where);

  @Override
  public ResourceType getSupportedResourceType() {
    return ResourceType.USERS;
  }

  @Override
  public boolean evaluate(WorkflowExecutionContext context) {
    String organizationId = resolveOrganizationId();
    UserModel user = session.users().getUserById(realm(), context.getResourceId());
    if (user == null) return false;
    if (heldFor != null && user.getServiceAccountClientLink() != null) return false;

    EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    CriteriaBuilder cb = em.getCriteriaBuilder();
    CriteriaQuery<Long> query = cb.createQuery(Long.class);
    Root<E> row = query.from(entity);
    query
        .select(cb.count(row))
        .where(
            criteria(
                cb, row, organizationId, cb.literal(user.getId()), cb.literal(user.getUsername())));
    return em.createQuery(query).getSingleResult() > 0;
  }

  @Override
  public Predicate toPredicate(CriteriaBuilder cb, CriteriaQuery<String> query, Root<?> user) {
    String organizationId = resolveOrganizationId();
    Subquery<Integer> subquery = query.subquery(Integer.class);
    Root<E> row = subquery.from(entity);
    subquery
        .select(cb.literal(1))
        .where(criteria(cb, row, organizationId, user.get("id"), user.get("username")));
    Predicate exists = cb.exists(subquery);
    return heldFor == null
        ? exists
        : cb.and(cb.isNull(user.get("serviceAccountClientLink")), exists);
  }

  @Override
  public void validate() throws WorkflowInvalidStateException {
    resolveOrganizationId();
  }

  @Override
  public void close() {}

  private Predicate[] criteria(
      CriteriaBuilder cb,
      Root<E> row,
      String organizationId,
      Expression<String> userId,
      Expression<String> username) {
    List<Predicate> where = new ArrayList<>();
    where.add(cb.equal(row.get("userId"), userId));
    where.add(cb.equal(organization(row).get("realmId"), realm().getId()));
    if (organizationId != null) {
      where.add(cb.equal(organization(row).get("id"), organizationId));
    }
    if (heldFor != null) {
      where.add(
          cb.lessThanOrEqualTo(
              row.<Date>get("createdAt"), Date.from(WorkflowReferences.startedBy(heldFor))));
      where.add(
          cb.notEqual(
              username,
              cb.concat(
                  DEFAULT_ADMIN_USERNAME_PREFIX, cb.lower(organization(row).<String>get("id")))));
    }
    restrict(cb, row, where);
    return where.toArray(Predicate[]::new);
  }

  /**
   * The ID of the organization to match, or null for any. Throws if there is no such organization:
   * if a mistyped name made the condition false, then negating it would match every user.
   */
  private String resolveOrganizationId() {
    if (WorkflowReferences.ANY_ORGANIZATION.equals(organization)) return null;
    return OrganizationResolver.resolve(session, realm(), organization)
        .orElseThrow(
            () -> new WorkflowInvalidStateException("Organization not found: " + organization))
        .getId();
  }

  private RealmModel realm() {
    return session.getContext().getRealm();
  }
}

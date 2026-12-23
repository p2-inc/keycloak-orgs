package io.phasetwo.service.workflow;

import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.model.OrganizationModel.OrganizationRoleEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;
import org.keycloak.Config;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.jpa.entities.UserEntity;
import org.keycloak.models.workflow.WorkflowConditionProvider;
import org.keycloak.models.workflow.WorkflowEvent;
import org.keycloak.models.workflow.WorkflowExecutionContext;
import org.keycloak.models.workflow.WorkflowStep;
import org.keycloak.models.workflow.Workflows;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/**
 * Runs inside the test container. Records the membership and role events of each realm in the order
 * they were published, so that tests can read them over REST, and evaluates conditions. {@link AbstractWorkflowTest} packages
 * it as a separate provider jar.
 */
public class WorkflowProbeProviderFactory implements RealmResourceProviderFactory {

  static final String ID = "workflow-probe";

  private static final Map<String, Queue<String>> EVENTS = new ConcurrentHashMap<>();

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RealmResourceProvider create(KeycloakSession session) {
    return new Provider(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    factory.register(
        event -> {
          if (event instanceof OrganizationMembershipEvent membershipEvent) {
            events(membershipEvent.getRealm().getId()).add(describe(membershipEvent));
          }
        });
  }

  @Override
  public void close() {}

  private static Queue<String> events(String realmId) {
    return EVENTS.computeIfAbsent(realmId, id -> new ConcurrentLinkedQueue<>());
  }

  private static String describe(OrganizationMembershipEvent event) {
    if (event.getKeycloakSession() == null) return "event without a session";
    String type =
        Stream.of(event.getClass().getInterfaces()).findFirst().orElseThrow().getSimpleName();
    String description =
        String.join(" ", type, event.getOrganization().getName(), event.getUserId());
    return event instanceof OrganizationRoleEvent roleEvent
        ? description + " " + roleEvent.getRoleName()
        : description;
  }

  private record Provider(KeycloakSession session) implements RealmResourceProvider {
    @Override
    public Object getResource() {
      return new Probe(session);
    }

    @Override
    public void close() {}
  }

  /** The REST resource, at {@code /realms/{realm}/workflow-probe}. */
  public static class Probe {
    private final KeycloakSession session;

    Probe(KeycloakSession session) {
      this.session = session;
    }

    @GET
    @Path("events")
    @Produces(MediaType.APPLICATION_JSON)
    public List<String> getEvents() {
      return List.copyOf(events(session.getContext().getRealm().getId()));
    }

    /**
     * The IDs of the users for whom a condition is true: "evaluate" when it is evaluated for each
     * user, and "predicate" when it is used to select users for a schedule.
     */
    @GET
    @Path("condition")
    @Produces(MediaType.APPLICATION_JSON)
    public Map<String, List<String>> condition(
        @QueryParam("id") String id, @QueryParam("parameter") String parameter) {
      RealmModel realm = session.getContext().getRealm();
      WorkflowConditionProvider condition = Workflows.getConditionProvider(session, id, parameter);
      List<String> evaluated =
          session
              .users()
              .searchForUserStream(realm, Map.of(UserModel.INCLUDE_SERVICE_ACCOUNT, "true"))
              .map(UserModel::getId)
              .filter(userId -> condition.evaluate(new Context(userId)))
              .toList();

      EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
      CriteriaBuilder cb = em.getCriteriaBuilder();
      CriteriaQuery<String> query = cb.createQuery(String.class);
      Root<UserEntity> user = query.from(UserEntity.class);
      query
          .select(user.get("id"))
          .where(
              cb.equal(user.get("realmId"), realm.getId()), condition.toPredicate(cb, query, user));
      return Map.of("evaluate", evaluated, "predicate", em.createQuery(query).getResultList());
    }

    @DELETE
    @Path("events")
    public void clearEvents() {
      events(session.getContext().getRealm().getId()).clear();
    }
  }

  private record Context(String userId) implements WorkflowExecutionContext {
    @Override
    public String getResourceId() {
      return userId;
    }

    @Override
    public WorkflowEvent getEvent() {
      return null;
    }

    @Override
    public WorkflowStep getNextStep() {
      return null;
    }
  }
}

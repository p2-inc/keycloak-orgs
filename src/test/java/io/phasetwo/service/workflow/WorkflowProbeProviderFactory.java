package io.phasetwo.service.workflow;

import io.phasetwo.service.model.OrganizationModel.OrganizationMembershipEvent;
import io.phasetwo.service.model.OrganizationModel.OrganizationRoleEvent;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/**
 * Runs inside the test container. Records the membership and role events of each realm in the order
 * they were published, so that tests can read them over REST. {@link AbstractWorkflowTest} packages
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

    @DELETE
    @Path("events")
    public void clearEvents() {
      events(session.getContext().getRealm().getId()).clear();
    }
  }
}

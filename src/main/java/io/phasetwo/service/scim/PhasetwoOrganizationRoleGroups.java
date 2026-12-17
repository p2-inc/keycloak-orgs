package io.phasetwo.service.scim;

import fi.metatavu.keycloak.scim.server.ScimErrors;
import fi.metatavu.keycloak.scim.server.ScimPagination;
import fi.metatavu.keycloak.scim.server.attributes.AttributeSelection;
import fi.metatavu.keycloak.scim.server.consts.Schemas;
import fi.metatavu.keycloak.scim.server.consts.ScimRoles;
import fi.metatavu.keycloak.scim.server.filter.ComparisonFilter;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.metadata.GroupAttribute;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.GroupMembersInner;
import fi.metatavu.keycloak.scim.server.model.GroupsList;
import fi.metatavu.keycloak.scim.server.model.Meta;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.PatchRequestOperationsInner;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.patch.PatchOperation;
import fi.metatavu.keycloak.scim.server.users.ScimManagedUsers;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.resource.OrganizationAdminAuth;
import io.phasetwo.service.resource.OrganizationResourceType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jboss.logging.Logger;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.events.EventStoreProvider;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.AuthDetails;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.util.JsonSerialization;

/**
 * SCIM Groups for a Phase Two organization, backed by its organization roles. A SCIM group is an
 * organization role: the group id is the role id, displayName is the role name, and members are
 * the users granted the role.
 *
 * <p>This follows keycloak-scim-server's own group handling (filters, paging, PATCH rules and
 * errors), but grants and revokes organization roles instead of joining Keycloak groups.
 *
 * <p>The default organization roles ({@link OrganizationAdminAuth#DEFAULT_ORG_ROLES}) control who
 * can administer the organization. They are not exposed through SCIM, so a group push can neither
 * grant them nor rename or delete them.
 *
 * <p>Members must be organization members that SCIM manages (the scim-managed role, or every
 * member when manage-all-users is on). Members outside that set are never listed, added or
 * removed through SCIM.
 */
final class PhasetwoOrganizationRoleGroups {

  private static final Logger logger = Logger.getLogger(PhasetwoOrganizationRoleGroups.class);

  private static final Set<String> DEFAULT_ROLES = Set.of(OrganizationAdminAuth.DEFAULT_ORG_ROLES);
  private static final String LIST_RESPONSE_SCHEMA =
      "urn:ietf:params:scim:api:messages:2.0:ListResponse";
  private static final Date META_DATE =
      Date.from(OffsetDateTime.of(2025, 3, 26, 0, 0, 0, 0, ZoneOffset.UTC).toInstant());

  private final OrganizationScimContext scimContext;
  private final OrganizationModel organization;

  PhasetwoOrganizationRoleGroups(OrganizationScimContext scimContext) {
    this.scimContext = scimContext;
    this.organization = ((PhasetwoOrganizationScimContext) scimContext).getOrganization();
  }

  Response create(Group request) {
    String displayName = request.getDisplayName();
    if (displayName == null || displayName.isBlank()) {
      return ScimErrors.invalidValue("Missing displayName");
    }
    if (organization.getRoleByName(displayName) != null) {
      return ScimErrors.conflict("Group already exists");
    }

    OrganizationRoleModel role = organization.addRole(displayName);
    sendRoleEvent(OperationType.CREATE, role);

    Predicate<UserModel> assignable = assignable();
    if (request.getMembers() != null) {
      for (GroupMembersInner member : request.getMembers()) {
        // Users outside the assignable set are dropped like unknown ids, as upstream does
        UserModel user = findUser(member.getValue());
        if (user != null && assignable.test(user)) {
          grant(role, user);
        }
      }
    }

    Group created = toGroup(role, AttributeSelection.DEFAULT);
    return Response.created(created.getMeta().getLocation()).entity(created).build();
  }

  Response list(
      ScimFilter filter, int firstResult, int maxResults, AttributeSelection attributeSelection) {
    // Like upstream, only `displayName eq` is supported; any other filter lists every group
    List<OrganizationRoleModel> roles;
    if (filter
            instanceof
            ComparisonFilter(String attribute, ScimFilter.Operator operator, String value)
        && operator == ScimFilter.Operator.EQ
        && attribute.equals(GroupAttribute.DISPLAY_NAME.getScimPath())) {
      roles = roles().filter(r -> r.getName().equals(value)).toList();
    } else {
      roles = roles().toList();
    }

    List<Group> page =
        roles.stream()
            .skip(firstResult)
            .limit(maxResults)
            .map(role -> toGroup(role, attributeSelection))
            .collect(Collectors.toList());

    GroupsList result = new GroupsList();
    result.setSchemas(Collections.singletonList(LIST_RESPONSE_SCHEMA));
    result.setTotalResults(roles.size());
    result.setStartIndex(ScimPagination.startIndex(firstResult));
    result.setItemsPerPage(page.size());
    result.setResources(page);
    return Response.ok(result).build();
  }

  Response find(String id, AttributeSelection attributeSelection) {
    OrganizationRoleModel role = findRole(id);
    if (role == null) {
      return ScimErrors.notFound("Group not found");
    }
    return Response.ok(toGroup(role, attributeSelection)).build();
  }

  Response update(String id, Group request) {
    OrganizationRoleModel role = findRole(id);
    if (role == null) {
      return ScimErrors.notFound("Group not found");
    }

    if (request.getDisplayName() != null) {
      Response conflict = rename(role, request.getDisplayName());
      if (conflict != null) {
        return conflict;
      }
    }

    if (request.getMembers() != null) {
      Set<String> desired =
          request.getMembers().stream()
              .map(GroupMembersInner::getValue)
              .filter(Objects::nonNull)
              .collect(Collectors.toSet());
      Predicate<UserModel> assignable = assignable();
      List<UserModel> current = role.getUserMappingsStream().filter(assignable).toList();
      Set<String> currentIds = current.stream().map(UserModel::getId).collect(Collectors.toSet());

      for (UserModel user : current) {
        if (!desired.contains(user.getId())) {
          revoke(role, user);
        }
      }
      for (String userId : desired) {
        if (currentIds.contains(userId)) {
          continue;
        }
        UserModel user = findUser(userId);
        if (user != null && assignable.test(user)) {
          grant(role, user);
        }
      }
    }

    return Response.ok(toGroup(role, AttributeSelection.DEFAULT)).build();
  }

  Response patch(String id, PatchRequest request, AttributeSelection attributeSelection) {
    OrganizationRoleModel role = findRole(id);
    if (role == null) {
      return ScimErrors.notFound("Group not found");
    }

    // Role changes are applied as each operation is read, but their events are only sent once
    // every operation has succeeded. A failed PATCH is rolled back and sends none.
    List<Runnable> pendingEvents = new ArrayList<>();
    try {
      for (PatchRequestOperationsInner operation : request.getOperations()) {
        applyOperation(role, operation, pendingEvents);
      }
    } catch (PatchFailure failure) {
      scimContext.getSession().getTransactionManager().setRollbackOnly();
      return failure.response;
    }
    pendingEvents.forEach(Runnable::run);

    // RFC 7644 §3.5.2: 204 unless the client named the attributes it wants back
    if (!attributeSelection.isExplicit()) {
      return Response.noContent().build();
    }
    return Response.ok(toGroup(role, attributeSelection)).build();
  }

  Response delete(String id) {
    OrganizationRoleModel role = findRole(id);
    if (role == null) {
      return ScimErrors.notFound("Group not found");
    }
    String name = role.getName();
    organization.removeRole(name);
    sendEvent(
        OperationType.DELETE,
        OrganizationResourceType.ORGANIZATION_ROLE,
        rolePath(name),
        name,
        null);
    return Response.noContent().build();
  }

  private void applyOperation(
      OrganizationRoleModel role, PatchRequestOperationsInner operation, List<Runnable> events)
      throws PatchFailure {
    PatchOperation op = PatchOperation.fromString(operation.getOp());
    if (op == null) {
      throw new PatchFailure(ScimErrors.invalidSyntax("Unsupported patch operation"));
    }
    String path = operation.getPath();
    Object value = operation.getValue();

    // RFC 7644 §3.5.2: without a path, value is a map of attribute to value (Okta group push)
    if (path == null) {
      if (!(value instanceof Map<?, ?> valueMap)) {
        throw new PatchFailure(
            ScimErrors.invalidPath("PatchOp without 'path' requires a map-valued 'value'"));
      }
      for (Map.Entry<?, ?> entry : valueMap.entrySet()) {
        String attributePath = String.valueOf(entry.getKey());
        if (isReadOnlyOrStructural(attributePath)) {
          continue;
        }
        apply(role, op, attribute(attributePath), entry.getValue(), events);
      }
      return;
    }

    String attributePath = path.contains("[") ? path.substring(0, path.indexOf('[')) : path;
    if (isReadOnlyOrStructural(attributePath)) {
      return;
    }
    GroupAttribute attribute = attribute(attributePath);

    if (value == null && op != PatchOperation.REMOVE) {
      throw new PatchFailure(
          ScimErrors.invalidValue(
              "Missing value for '" + operation.getOp() + "' operation on path: " + path));
    }

    // members[value eq "id"] on REMOVE names the member in the path instead of the value
    Object effectiveValue = value;
    if (op == PatchOperation.REMOVE && attribute == GroupAttribute.MEMBERS && path.contains("[")) {
      String memberId = valueFromFilter(path);
      if (memberId == null) {
        throw new PatchFailure(ScimErrors.invalidPath("Unsupported members filter: " + path));
      }
      effectiveValue = List.of(Map.of("value", memberId));
    }

    apply(role, op, attribute, effectiveValue, events);
  }

  private void apply(
      OrganizationRoleModel role,
      PatchOperation op,
      GroupAttribute attribute,
      Object value,
      List<Runnable> events)
      throws PatchFailure {
    if (attribute == GroupAttribute.DISPLAY_NAME) {
      if (op == PatchOperation.REMOVE) {
        throw new PatchFailure(ScimErrors.mutability("displayName cannot be removed"));
      }
      if (!(value instanceof String displayName) || displayName.isBlank()) {
        throw new PatchFailure(ScimErrors.invalidPath("displayName requires a string value"));
      }
      Response conflict = rename(role, displayName);
      if (conflict != null) {
        throw new PatchFailure(conflict);
      }
      return;
    }

    if (attribute != GroupAttribute.MEMBERS) {
      throw new PatchFailure(ScimErrors.invalidPath("Unsupported attribute: " + attribute));
    }

    Predicate<UserModel> assignable = assignable();
    List<UserModel> resolved = resolveMembers(value, assignable);
    if (op == PatchOperation.REMOVE) {
      for (UserModel user : resolved) {
        if (role.hasRole(user)) {
          role.revokeRole(user);
          events.add(() -> sendMappingEvent(OperationType.DELETE, role, user));
        }
      }
      return;
    }

    if (op == PatchOperation.REPLACE) {
      Set<String> keep = resolved.stream().map(UserModel::getId).collect(Collectors.toSet());
      for (UserModel user : role.getUserMappingsStream().filter(assignable).toList()) {
        if (!keep.contains(user.getId())) {
          role.revokeRole(user);
          events.add(() -> sendMappingEvent(OperationType.DELETE, role, user));
        }
      }
    }
    for (UserModel user : resolved) {
      if (!role.hasRole(user)) {
        role.grantRole(user);
        events.add(() -> sendMappingEvent(OperationType.CREATE, role, user));
      }
    }
  }

  /**
   * Resolves the member references of a PATCH value. As upstream does, an id that is unknown or
   * not assignable fails the whole PATCH, so a client with stale state gets an error instead of a
   * success for a change that was not made.
   */
  private List<UserModel> resolveMembers(Object value, Predicate<UserModel> assignable)
      throws PatchFailure {
    Set<UserModel> resolved = new LinkedHashSet<>();
    if (!(value instanceof List<?> list)) {
      return new ArrayList<>(resolved);
    }
    for (Object item : list) {
      if (!(item instanceof Map<?, ?> member) || !(member.get("value") instanceof String raw)) {
        continue;
      }
      String userId = raw.strip();
      if (userId.isEmpty()) {
        continue;
      }
      UserModel user = findUser(userId);
      if (user == null || !assignable.test(user)) {
        throw new PatchFailure(ScimErrors.invalidValue("Invalid group member: " + userId));
      }
      resolved.add(user);
    }
    return new ArrayList<>(resolved);
  }

  private GroupAttribute attribute(String attributePath) throws PatchFailure {
    GroupAttribute attribute = GroupAttribute.findByScimPath(attributePath);
    if (attribute == null) {
      throw new PatchFailure(ScimErrors.invalidPath("Unsupported attribute: " + attributePath));
    }
    return attribute;
  }

  /** Renames the role, or returns a 409 when another role already has the name. */
  private Response rename(OrganizationRoleModel role, String displayName) {
    if (displayName.equals(role.getName())) {
      return null;
    }
    if (organization.getRoleByName(displayName) != null) {
      return ScimErrors.conflict("Group already exists: " + displayName);
    }
    role.setName(displayName);
    sendRoleEvent(OperationType.UPDATE, role);
    return null;
  }

  private void grant(OrganizationRoleModel role, UserModel user) {
    if (!role.hasRole(user)) {
      role.grantRole(user);
      sendMappingEvent(OperationType.CREATE, role, user);
    }
  }

  private void revoke(OrganizationRoleModel role, UserModel user) {
    role.revokeRole(user);
    sendMappingEvent(OperationType.DELETE, role, user);
  }

  private Stream<OrganizationRoleModel> roles() {
    return organization.getRolesStream().filter(r -> !DEFAULT_ROLES.contains(r.getName()));
  }

  private OrganizationRoleModel findRole(String id) {
    if (id == null) {
      return null;
    }
    return roles().filter(r -> id.equals(r.getId())).findFirst().orElse(null);
  }

  private UserModel findUser(String userId) {
    if (userId == null) {
      return null;
    }
    return scimContext.getSession().users().getUserById(scimContext.getRealm(), userId);
  }

  /** Users SCIM may list and change in a group: SCIM-managed members of the organization. */
  private Predicate<UserModel> assignable() {
    if (!scimContext.getConfig().getManageAllUsers()
        && scimContext.getRealm().getRole(ScimRoles.SCIM_MANAGED_ROLE) == null) {
      return user -> false;
    }
    return ScimManagedUsers.predicate(scimContext).and(organization::hasMembership);
  }

  private Group toGroup(OrganizationRoleModel role, AttributeSelection attributeSelection) {
    Meta meta = new Meta();
    meta.setCreated(META_DATE);
    meta.setLastModified(META_DATE);
    meta.setResourceType("Group");
    meta.setLocation(scimContext.getServerBaseUri().resolve("Groups/" + role.getId()));

    Group group =
        new Group()
            .id(role.getId())
            .schemas(Collections.singletonList(Schemas.GROUP_SCHEMA))
            .meta(meta);

    if (attributeSelection.includes(GroupAttribute.DISPLAY_NAME.getScimPath())) {
      group.setDisplayName(role.getName());
    }
    if (attributeSelection.includes(GroupAttribute.MEMBERS.getScimPath())) {
      group.setMembers(
          role.getUserMappingsStream()
              .filter(assignable())
              .map(u -> new GroupMembersInner().value(u.getId()).display(u.getUsername()))
              .toList());
    }
    return group;
  }

  private static boolean isReadOnlyOrStructural(String attributePath) {
    return switch (attributePath) {
      case "id", "meta", "schemas" -> true;
      default -> false;
    };
  }

  private static String valueFromFilter(String path) {
    int first = path.indexOf('"');
    int last = path.lastIndexOf('"');
    return first != -1 && last > first ? path.substring(first + 1, last) : null;
  }

  private String rolePath(String roleName) {
    return "orgs/" + organization.getId() + "/roles/" + roleName;
  }

  private void sendRoleEvent(OperationType operation, OrganizationRoleModel role) {
    sendEvent(
        operation,
        OrganizationResourceType.ORGANIZATION_ROLE,
        rolePath(role.getName()),
        Map.of("id", role.getId(), "name", role.getName()),
        null);
  }

  private void sendMappingEvent(
      OperationType operation, OrganizationRoleModel role, UserModel user) {
    sendEvent(
        operation,
        OrganizationResourceType.ORGANIZATION_ROLE_MAPPING,
        rolePath(role.getName()) + "/users/" + user.getId(),
        user.getId(),
        Map.of(
            UserModel.USERNAME,
            user.getUsername(),
            UserModel.EMAIL,
            user.getEmail() == null ? "" : user.getEmail()));
  }

  /**
   * Sends an admin event with the same resource types and paths the Phase Two organization REST
   * API uses for role changes, so event listeners see one format whichever way a role changed.
   * Mirrors keycloak-scim-server's AdminEventController, which only takes Keycloak's own resource
   * types.
   */
  private void sendEvent(
      OperationType operation,
      OrganizationResourceType resourceType,
      String resourcePath,
      Object representation,
      Map<String, String> details) {
    KeycloakSession session = scimContext.getSession();
    RealmModel realm = scimContext.getRealm();
    boolean includeRepresentation = realm.isAdminEventsDetailsEnabled();

    AdminEvent event = new AdminEvent();
    event.setId(UUID.randomUUID().toString());
    event.setRealmId(realm.getId());
    event.setRealmName(realm.getName());
    event.setOperationType(operation);
    event.setResourceTypeAsString(resourceType.name());
    event.setResourcePath(resourcePath);
    event.setTime(System.currentTimeMillis());
    event.setDetails(details);

    AuthDetails auth = new AuthDetails();
    auth.setRealmId(realm.getId());
    auth.setRealmName(realm.getName());
    auth.setUserId("SCIM_CLIENT");
    event.setAuthDetails(auth);

    if (representation != null) {
      try {
        event.setRepresentation(JsonSerialization.writeValueAsString(representation));
      } catch (IOException e) {
        throw new RuntimeException("Failed to serialize SCIM group admin event", e);
      }
    }

    if (realm.isAdminEventsEnabled()) {
      EventStoreProvider store = session.getProvider(EventStoreProvider.class);
      if (store != null) {
        store.onEvent(event, includeRepresentation);
      }
    }

    List<String> listenerIds = realm.getEventsListenersStream().toList();
    session
        .getKeycloakSessionFactory()
        .getProviderFactoriesStream(EventListenerProvider.class)
        .filter(
            factory ->
                listenerIds.contains(factory.getId())
                    || ((EventListenerProviderFactory) factory).isGlobal())
        .map(factory -> (EventListenerProvider) factory.create(session))
        .forEach(listener -> listener.onEvent(event, includeRepresentation));

    logger.debugf("SCIM group admin event %s %s %s", operation, resourceType, resourcePath);
  }

  /** A PATCH operation that fails the whole request with the given SCIM error. */
  private static final class PatchFailure extends Exception {
    private final transient Response response;

    PatchFailure(Response response) {
      super(null, null, false, false);
      this.response = response;
    }
  }
}

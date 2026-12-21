package io.phasetwo.service.scim;

import fi.metatavu.keycloak.scim.server.groups.GroupScope;
import java.util.stream.Stream;
import org.keycloak.events.admin.ResourceType;
import org.keycloak.models.GroupModel;
import org.keycloak.models.UserModel;

/**
 * Keycloak group scope of a Phase Two organization SCIM endpoint. Phase Two organizations have no
 * Keycloak groups, so the scope is empty. Their SCIM groups are organization roles, served by
 * {@link PhasetwoOrganizationRoleGroups}; this scope only exists because keycloak-scim-server
 * requires one, and any caller that reaches it sees no groups instead of failing.
 */
final class PhasetwoOrganizationGroupScope implements GroupScope {

  static final PhasetwoOrganizationGroupScope INSTANCE = new PhasetwoOrganizationGroupScope();

  private PhasetwoOrganizationGroupScope() {}

  @Override
  public GroupModel createGroup(String displayName) {
    throw new UnsupportedOperationException("Phase Two organizations do not support SCIM groups");
  }

  @Override
  public GroupModel findGroup(String groupId) {
    return null;
  }

  @Override
  public Stream<GroupModel> getGroupsStream() {
    return Stream.empty();
  }

  @Override
  public Stream<GroupModel> getGroupsByNameStream(String displayName) {
    return Stream.empty();
  }

  @Override
  public boolean canBeMember(UserModel user) {
    return false;
  }

  @Override
  public ResourceType getGroupResourceType() {
    return ResourceType.GROUP;
  }

  @Override
  public ResourceType getGroupMembershipResourceType() {
    return ResourceType.GROUP_MEMBERSHIP;
  }

  @Override
  public String getGroupResourcePath(GroupModel group) {
    return "groups/" + group.getId();
  }
}

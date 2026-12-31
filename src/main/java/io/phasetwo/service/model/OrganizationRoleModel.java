package io.phasetwo.service.model;

import java.util.Date;
import java.util.stream.Stream;
import org.keycloak.models.UserModel;

public interface OrganizationRoleModel {

  String getId();

  String getName();

  void setName(String name);

  String getDescription();

  void setDescription(String description);

  default Stream<UserModel> getUserMappingsStream() {
    return getUserMappingsStream(false);
  }

  Stream<UserModel> getUserMappingsStream(boolean excludeAdminAccounts);

  void grantRole(UserModel user);

  void revokeRole(UserModel user);

  boolean hasRole(UserModel user);

  /**
   * When the role was granted to the user.
   *
   * @param user the user to check
   * @return the time, or null if the user does not have the role or the time was not recorded, which
   *     is possible for old grants
   */
  Date getGrantedAt(UserModel user);
}

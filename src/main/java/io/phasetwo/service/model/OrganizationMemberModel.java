package io.phasetwo.service.model;

import java.util.Date;
import java.util.List;

public interface OrganizationMemberModel extends WithAttributes {

  String getId();

  String getUserId();

  OrganizationModel getOrganization();

  List<String> getRoles();

  /**
   * When the user became a member.
   *
   * @return the time, or null if it was not recorded, which is possible for old memberships
   */
  Date getCreatedAt();
}

package io.phasetwo.service.model.jpa;

import static org.keycloak.models.jpa.PaginationUtils.paginateQuery;
import static org.keycloak.utils.StreamsUtil.closing;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableMap;
import io.phasetwo.service.model.InvitationModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.model.jpa.entity.DomainEntity;
import io.phasetwo.service.model.jpa.entity.ExtOrganizationEntity;
import io.phasetwo.service.model.jpa.entity.InvitationEntity;
import io.phasetwo.service.model.jpa.entity.OrganizationAttributeEntity;
import io.phasetwo.service.model.jpa.entity.OrganizationMemberEntity;
import io.phasetwo.service.resource.OrganizationAdminAuth;
import io.phasetwo.service.util.Domains;
import io.phasetwo.service.util.IdentityProviders;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.net.IDN;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.KeycloakModelUtils;

public class JpaOrganizationProvider implements OrganizationProvider {

  protected final KeycloakSession session;
  protected final EntityManager em;

  public JpaOrganizationProvider(KeycloakSession session, EntityManager em) {
    this.session = session;
    this.em = em;
  }

  @Override
  public OrganizationModel createOrganization(
      RealmModel realm, String name, UserModel createdBy, boolean admin) {
    return createOrganization(realm, KeycloakModelUtils.generateId(), name, createdBy, admin);
  }

  @Override
  public OrganizationModel createOrganization(
      RealmModel realm, String id, String name, UserModel createdBy, boolean admin) {
    ExtOrganizationEntity e = new ExtOrganizationEntity();
    if (Strings.isNullOrEmpty(id)) {
      throw new IllegalArgumentException("id must be not null or empty");
    }
    e.setId(id);

    e.setRealmId(realm.getId());
    e.setName(name);
    e.setCreatedBy(createdBy.getId());
    em.persist(e);
    em.flush();
    OrganizationModel org = new OrganizationAdapter(session, realm, em, e);
    session.getKeycloakSessionFactory().publish(orgCreationEvent(realm, org));

    // creator if admin, but not a service account
    if (admin && createdBy.getServiceAccountClientLink() == null) {
      org.grantMembership(createdBy);
      for (String role : OrganizationAdminAuth.DEFAULT_ORG_ROLES) {
        org.getRoleByName(role).grantRole(createdBy);
      }
    }

    return org;
  }

  @Override
  public OrganizationModel getOrganizationById(RealmModel realm, String id) {
    ExtOrganizationEntity org = em.find(ExtOrganizationEntity.class, id);
    if (org != null && org.getRealmId().equals(realm.getId())) {
      return new OrganizationAdapter(session, realm, em, org);
    } else {
      return null;
    }
  }

  @Override
  public OrganizationModel getOrganizationByName(RealmModel realm, String name) {
    TypedQuery<ExtOrganizationEntity> query =
        em.createNamedQuery("getOrganizationsByRealmIdAndNameExact", ExtOrganizationEntity.class);
    query.setParameter("realmId", realm.getId());
    query.setParameter("name", name);
    try {
      ExtOrganizationEntity org = query.getSingleResult();
      return new OrganizationAdapter(session, realm, em, org);
    } catch (Exception e) {
      return null;
    }
  }

  @Override
  public Stream<OrganizationModel> getOrganizationsStreamForDomain(
      RealmModel realm, String domain, boolean verified) {
    Optional<String> normalized = Domains.normalize(domain);
    if (normalized.isEmpty()) {
      return Stream.empty();
    }

    // SQL lower() alone cannot find all canonically equivalent Unicode spellings.
    boolean internationalized = Domains.containsPunycodeLabel(normalized.get());
    String queryName =
        internationalized
            ? (verified ? "getVerifiedDomainsByRealm" : "getDomainsByRealm")
            : (verified ? "getVerifiedDomainsByName" : "getDomainsByName");
    TypedQuery<DomainEntity> query = em.createNamedQuery(queryName, DomainEntity.class);
    if (!internationalized) {
      query.setParameter("domain", normalized.get());
      query.setParameter("unicodeDomain", IDN.toUnicode(normalized.get()));
      query.setParameter("rawDomain", domain.toLowerCase(Locale.ROOT));
    }
    query.setParameter("realmId", realm.getId());
    if (verified) {
      query.setParameter("verified", verified);
    }
    return query
        .getResultStream()
        .filter(de -> Domains.equalDomains(de.getDomain(), domain))
        .map(de -> new OrganizationAdapter(session, realm, em, de.getOrganization()));
  }

  public static String createSearchString(String search) {
    if (Strings.isNullOrEmpty(search)) return "%";
    if (!search.startsWith("%")) search = "%" + search;
    if (!search.endsWith("%")) search = search + "%";
    return search;
  }

  @Override
  public Stream<OrganizationModel> getUserOrganizationsStream(RealmModel realm, UserModel user) {
    TypedQuery<OrganizationMemberEntity> query =
        em.createNamedQuery("getOrganizationMembershipsByUserId", OrganizationMemberEntity.class);
    query.setParameter("userId", user.getId());
    // Materialize the list so every organization is in the persistence context before callers
    // touch lazy collections; @BatchSize can then initialize domains/attributes in batches.
    return query.getResultList().stream()
        .map(e -> new OrganizationAdapter(session, realm, em, e.getOrganization()));
  }

  @Override
  public Stream<OrganizationModel> searchForOrganizationStream(
      RealmModel realm,
      Map<String, String> attributes,
      Integer firstResult,
      Integer maxResults,
      Optional<UserModel> member,
      Boolean exact) {
    if (attributes == null) {
      attributes = ImmutableMap.of();
    }
    CriteriaBuilder builder = em.getCriteriaBuilder();
    CriteriaQuery<ExtOrganizationEntity> queryBuilder =
        builder.createQuery(ExtOrganizationEntity.class);
    Root<ExtOrganizationEntity> root = queryBuilder.from(ExtOrganizationEntity.class);

    List<Predicate> predicates = attributePredicates(attributes, root, exact);

    predicates.add(builder.equal(root.get("realmId"), realm.getId()));

    member.ifPresent(u -> predicates.add(memberPredicate(u, root)));

    queryBuilder.where(predicates.toArray(new Predicate[0])).orderBy(builder.asc(root.get("name")));

    TypedQuery<ExtOrganizationEntity> query = em.createQuery(queryBuilder);

    return closing(paginateQuery(query, firstResult, maxResults).getResultStream())
        .map(orgEntity -> getOrganizationById(realm, orgEntity.getId()))
        .filter(Objects::nonNull);
  }

  @Override
  public Long getOrganizationsCount(
      RealmModel realm, String search, Map<String, String> attributes, Boolean exact) {
    if (attributes == null) {
      attributes = ImmutableMap.of();
    }

    CriteriaBuilder builder = em.getCriteriaBuilder();
    CriteriaQuery<Long> queryBuilder = builder.createQuery(Long.class);
    Root<ExtOrganizationEntity> root = queryBuilder.from(ExtOrganizationEntity.class);

    List<Predicate> predicates = attributePredicates(attributes, root, exact);
    predicates.add(builder.equal(root.get("realmId"), realm.getId()));

    if (search != null && !search.trim().isEmpty()) {
      String searchPattern = "%" + search.toLowerCase() + "%";
      predicates.add(builder.like(builder.lower(root.get("name")), searchPattern));
    }

    queryBuilder.select(builder.count(root)).where(predicates.toArray(new Predicate[0]));
    TypedQuery<Long> query = em.createQuery(queryBuilder);
    return query.getSingleResult();
  }

  @Override
  public boolean removeOrganization(RealmModel realm, String id) {
    OrganizationModel org = getOrganizationById(realm, id);
    ExtOrganizationEntity e = em.find(ExtOrganizationEntity.class, id);
    em.remove(e);
    session.getKeycloakSessionFactory().publish(orgRemovedEvent(realm, org));
    em.flush();
    return true;
  }

  /**
   * Organizations per transaction when removing a realm. Each batch commits on its own, so realm
   * removal stays bounded no matter how many organizations exist. A single transaction over a
   * large realm exceeds the JTA timeout and gets aborted by the reaper, removing nothing.
   */
  private static final int REMOVE_BATCH_SIZE = 1000;

  @Override
  public void removeOrganizations(RealmModel realm) {
    String realmId = realm.getId();
    String cursor = "";
    int total = 0;
    while (true) {
      final String from = cursor;
      List<String> ids =
          KeycloakModelUtils.runJobInTransactionWithResult(
              session.getKeycloakSessionFactory(), s -> removeOrganizationBatch(s, realmId, from));
      if (ids.isEmpty()) break;
      total += ids.size();
      // Keyset pagination: resume after the last id handled. Seeking past the removed range keeps
      // each batch O(batch) instead of rescanning the tombstones left by earlier batches.
      cursor = ids.getLast();
    }
  }

  /** Removes one batch of organizations and everything hanging off them. Children first: FKs to
   * ORGANIZATION are RESTRICT. No OrganizationRemovedEvent is published per organization; on realm
   * removal its handler has nothing left to clean up. */
  private List<String> removeOrganizationBatch(
      KeycloakSession session, String realmId, String cursor) {
    EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    List<String> ids =
        em.createQuery(
                "SELECT o.id FROM ExtOrganizationEntity o"
                    + " WHERE o.realmId = :realmId AND o.id > :cursor ORDER BY o.id",
                String.class)
            .setParameter("realmId", realmId)
            .setParameter("cursor", cursor)
            .setMaxResults(REMOVE_BATCH_SIZE)
            .getResultList();
    if (ids.isEmpty()) return ids;

    String roles = "SELECT r FROM OrganizationRoleEntity r WHERE r.organization.id IN (:ids)";
    String members = "SELECT m FROM OrganizationMemberEntity m WHERE m.organization.id IN (:ids)";
    String invitations = "SELECT i FROM InvitationEntity i WHERE i.organization.id IN (:ids)";

    em.flush();
    deleteByIds(
        em, "DELETE FROM UserOrganizationRoleMappingEntity m WHERE m.role IN (" + roles + ")", ids);
    deleteByIds(em, "DELETE FROM OrganizationRoleEntity r WHERE r.organization.id IN (:ids)", ids);
    deleteByIds(
        em,
        "DELETE FROM OrganizationMemberAttributeEntity a WHERE a.organizationMember IN ("
            + members
            + ")",
        ids);
    deleteByIds(
        em, "DELETE FROM OrganizationMemberEntity m WHERE m.organization.id IN (:ids)", ids);
    deleteByIds(
        em,
        "DELETE FROM InvitationAttributeEntity a WHERE a.invitation IN (" + invitations + ")",
        ids);
    // INVITATION_ROLE is an @ElementCollection, which JPQL bulk delete cannot target
    em.createNativeQuery(
            "DELETE FROM INVITATION_ROLE WHERE INVITATION_ID IN"
                + " (SELECT i.ID FROM INVITATION i WHERE i.ORGANIZATION_ID IN (:ids))")
        .setParameter("ids", ids)
        .executeUpdate();
    deleteByIds(em, "DELETE FROM InvitationEntity i WHERE i.organization.id IN (:ids)", ids);
    deleteByIds(em, "DELETE FROM DomainEntity d WHERE d.organization.id IN (:ids)", ids);
    deleteByIds(
        em, "DELETE FROM OrganizationAttributeEntity a WHERE a.organization.id IN (:ids)", ids);
    deleteByIds(em, "DELETE FROM ExtOrganizationEntity o WHERE o.id IN (:ids)", ids);
    return ids;
  }

  private static void deleteByIds(EntityManager em, String jpql, List<String> ids) {
    em.createQuery(jpql).setParameter("ids", ids).executeUpdate();
  }

  @Override
  public Stream<InvitationModel> getUserInvitationsStream(RealmModel realm, UserModel user) {
    return getUserInvitationsStream(realm, user.getEmail());
  }

  @Override
  public Stream<InvitationModel> getUserInvitationsStream(RealmModel realm, String email) {
    TypedQuery<InvitationEntity> query =
        em.createNamedQuery("getInvitationsByRealmAndEmail", InvitationEntity.class);
    query.setParameter("realmId", realm.getId());
    query.setParameter("search", email);

    return query.getResultStream().map(i -> new InvitationAdapter(session, realm, em, i));
  }

  @Override
  public InvitationModel getInvitationById(RealmModel realm, String id) {
    TypedQuery<InvitationEntity> query =
        em.createNamedQuery("getInvitationById", InvitationEntity.class);
    query.setParameter("realmId", realm.getId());
    query.setParameter("id", id);

    try {
      var entity = query.getSingleResult();
      if (entity != null) {
        return new InvitationAdapter(session, realm, em, entity);
      }
    } catch (PersistenceException ignore) {
    }
    return null;
  }

  @Override
  public Stream<IdentityProviderModel> getIdentityProvidersStream(
      RealmModel realm, String configKey, String configValue, boolean exact) {
    return IdentityProviders.getIdentityProvidersStream(
        session, em, realm, configKey, configValue, exact);
  }

  @Override
  public Collection<? extends OrganizationModel> getOrganizationsMissingRole(
      String roleName, int batchSize) {
    EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    final var orgs =
        em.createNamedQuery("getOrganizationsMissingRole", ExtOrganizationEntity.class)
            .setParameter("roleName", roleName)
            .setMaxResults(batchSize)
            .getResultList();

    Set<String> realmIds =
        orgs.stream().map(ExtOrganizationEntity::getRealmId).collect(Collectors.toSet());
    Map<String, RealmModel> realms =
        realmIds.stream().collect(Collectors.toMap(id -> id, id -> session.realms().getRealm(id)));
    return orgs.stream()
        .map(org -> new OrganizationAdapter(session, realms.get(org.getRealmId()), em, org))
        .toList();
  }

  @Override
  public long countOrphanedOrganizations() {
    return em.createQuery(
            "SELECT COUNT(o) FROM ExtOrganizationEntity o"
                + " WHERE NOT EXISTS ("
                + "   SELECT re FROM RealmEntity re WHERE re.id = o.realmId"
                + ")",
            Long.class)
        .getSingleResult();
  }

  @Override
  public Stream<ExtOrganizationEntity> findByNames(RealmModel realm, Set<String> names) {
    if (names == null || names.isEmpty()) return Stream.empty();

    return em.createQuery(
            "SELECT o FROM ExtOrganizationEntity o"
                + " WHERE o.realmId = :realmId"
                + " AND o.name IN :names",
            ExtOrganizationEntity.class)
        .setParameter("realmId", realm.getId())
        .setParameter("names", names)
        .getResultStream();
  }

  @Override
  public void close() {}

  public OrganizationModel.OrganizationCreationEvent orgCreationEvent(
      RealmModel realm, OrganizationModel org) {
    return new OrganizationModel.OrganizationCreationEvent() {
      @Override
      public OrganizationModel getOrganization() {
        return org;
      }

      @Override
      public KeycloakSession getKeycloakSession() {
        return session;
      }

      @Override
      public RealmModel getRealm() {
        return realm;
      }
    };
  }

  public OrganizationModel.OrganizationRemovedEvent orgRemovedEvent(
      RealmModel realm, OrganizationModel org) {
    return new OrganizationModel.OrganizationRemovedEvent() {
      @Override
      public OrganizationModel getOrganization() {
        return org;
      }

      @Override
      public KeycloakSession getKeycloakSession() {
        return session;
      }

      @Override
      public RealmModel getRealm() {
        return realm;
      }
    };
  }

  private List<Predicate> attributePredicates(
      Map<String, String> attributes, Root<ExtOrganizationEntity> root, Boolean exact) {
    CriteriaBuilder builder = em.getCriteriaBuilder();

    List<Predicate> predicates = new ArrayList<>();
    List<Predicate> attributePredicates = new ArrayList<>();

    for (Map.Entry<String, String> entry : attributes.entrySet()) {
      String key = entry.getKey();
      String value = entry.getValue();

      if (value == null) {
        continue;
      }

      if (key.equals("name")) {
        if (Boolean.TRUE.equals(exact)) {
          predicates.add(builder.equal(root.get("name"), value));
        } else {
          predicates.add(
              builder.or(
                  builder.like(builder.lower(root.get("name")), "%" + value.toLowerCase() + "%"),
                  builder.like(
                      builder.lower(root.get("displayName")), "%" + value.toLowerCase() + "%")));
        }
      } else {
        Join<ExtOrganizationEntity, OrganizationAttributeEntity> attributesJoin =
            root.join("attributes", JoinType.LEFT);

        attributePredicates.add(
            builder.and(
                builder.equal(attributesJoin.get("name"), key),
                builder.equal(attributesJoin.get("value"), value)));
      }
    }

    if (!attributePredicates.isEmpty()) {
      predicates.add(builder.and(attributePredicates.toArray(new Predicate[0])));
    }

    return predicates;
  }

  private Predicate memberPredicate(UserModel member, Root<ExtOrganizationEntity> root) {
    CriteriaBuilder builder = em.getCriteriaBuilder();

    Join<ExtOrganizationEntity, OrganizationMemberEntity> membersJoin =
        root.join("members", JoinType.LEFT);

    return builder.equal(membersJoin.get("userId"), member.getId());
  }
}

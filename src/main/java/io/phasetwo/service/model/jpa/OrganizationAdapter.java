package io.phasetwo.service.model.jpa;

import static io.phasetwo.service.model.jpa.LazyCollections.isLoaded;
import static org.keycloak.models.UserModel.EMAIL;
import static org.keycloak.models.UserModel.FIRST_NAME;
import static org.keycloak.models.UserModel.LAST_NAME;
import static org.keycloak.models.UserModel.USERNAME;
import static org.keycloak.models.jpa.PaginationUtils.paginateQuery;
import static org.keycloak.utils.StreamsUtil.closing;

import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.InvitationModel;
import io.phasetwo.service.model.OrganizationMemberModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.model.jpa.entity.DomainEntity;
import io.phasetwo.service.model.jpa.entity.ExtOrganizationEntity;
import io.phasetwo.service.model.jpa.entity.InvitationEntity;
import io.phasetwo.service.model.jpa.entity.OrganizationAttributeEntity;
import io.phasetwo.service.model.jpa.entity.OrganizationMemberEntity;
import io.phasetwo.service.model.jpa.entity.OrganizationRoleEntity;
import io.phasetwo.service.model.jpa.entity.UserOrganizationRoleMappingEntity;
import io.phasetwo.service.util.Domains;
import io.phasetwo.service.util.IdentityProviders;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jboss.logging.Logger;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.jpa.JpaModel;
import org.keycloak.models.jpa.entities.UserEntity;
import org.keycloak.models.utils.KeycloakModelUtils;

public class OrganizationAdapter implements OrganizationModel, JpaModel<ExtOrganizationEntity> {

  private static final Logger log = Logger.getLogger(OrganizationAdapter.class);

  protected final KeycloakSession session;
  protected final ExtOrganizationEntity org;
  protected final EntityManager em;
  protected final RealmModel realm;

  private static final char ESCAPE_BACKSLASH = '\\';

  public OrganizationAdapter(
      KeycloakSession session, RealmModel realm, EntityManager em, ExtOrganizationEntity org) {
    this.session = session;
    this.em = em;
    this.org = org;
    this.realm = realm;
  }

  @Override
  public ExtOrganizationEntity getEntity() {
    return org;
  }

  @Override
  public String getId() {
    return org.getId();
  }

  @Override
  public String getName() {
    return org.getName();
  }

  @Override
  public void setName(String name) {
    org.setName(name);
  }

  @Override
  public String getDisplayName() {
    return org.getDisplayName();
  }

  @Override
  public void setDisplayName(String displayName) {
    org.setDisplayName(displayName);
  }

  @Override
  public Set<String> getDomains() {
    return org.getDomains().stream().map(DomainEntity::getDomain).collect(Collectors.toSet());
  }

  @Override
  public void setDomains(Set<String> domains) {
    //  org.setDomains(domains);
    Set<String> lower =
        domains.stream().map(domain -> domain.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    org.getDomains().removeIf(e -> !lower.contains(e.getDomain()));
    lower.removeIf(d -> org.getDomains().stream().filter(e -> d.equals(e.getDomain())).count() > 0);
    lower.forEach(
        d -> {
          DomainEntity de = new DomainEntity();
          de.setId(KeycloakModelUtils.generateId());
          de.setDomain(d);
          de.setVerified(false);
          de.setOrganization(org);
          org.getDomains().add(de);
        });
  }

  @Override
  public DomainModel getDomain(String domainName) {
    if (domainName == null) {
      return null;
    }
    var normalized = Domains.normalize(domainName);
    String search = normalized.orElseGet(() -> domainName.toLowerCase(Locale.ROOT));
    TypedQuery<DomainEntity> query =
        em.createNamedQuery(
            normalized.isPresent()
                ? "getDomainsByOrganizationAndNormalizedName"
                : "getDomainByOrganizationAndDomainName",
            DomainEntity.class);
    query.setParameter("organization", org);
    query.setParameter("search", search);
    List<DomainEntity> candidates = query.getResultList();
    return candidates.stream()
        .filter(domain -> domain.getDomain().equals(domainName))
        .findFirst()
        .or(
            () ->
                candidates.stream()
                    .filter(domain -> normalized.isPresent())
                    .filter(domain -> Domains.equalDomains(domain.getDomain(), domainName))
                    .findFirst())
        .map(domain -> new DomainAdapter(session, realm, em, domain))
        .orElse(null);
  }

  @Override
  public String getUrl() {
    return org.getUrl();
  }

  @Override
  public void setUrl(String url) {
    org.setUrl(url);
  }

  @Override
  public RealmModel getRealm() {
    return session.realms().getRealm(org.getRealmId());
  }

  @Override
  public UserModel getCreatedBy() {
    return session.users().getUserById(realm, org.getCreatedBy());
  }

  @Override
  public Map<String, List<String>> getAttributes() {
    MultivaluedHashMap<String, String> result = new MultivaluedHashMap<>();
    for (OrganizationAttributeEntity attr : org.getAttributes()) {
      result.add(attr.getName(), attr.getValue());
    }
    return result;
  }

  @Override
  public void removeAttribute(String name) {
    org.getAttributes().removeIf(attribute -> attribute.getName().equals(name));
  }

  @Override
  public void removeAttributes() {
    org.getAttributes().clear();
  }

  @Override
  public void setAttribute(String name, List<String> values) {
    removeAttribute(name);
    for (String value : values) {
      OrganizationAttributeEntity a = new OrganizationAttributeEntity();
      a.setId(KeycloakModelUtils.generateId());
      a.setName(name);
      a.setValue(value);
      a.setOrganization(org);
      em.persist(a);
      org.getAttributes().add(a);
    }
  }

  private TypedQuery<OrganizationMemberEntity> membersQuery(String search, boolean excludeAdmin) {
    CriteriaBuilder cb = em.getCriteriaBuilder();
    CriteriaQuery<OrganizationMemberEntity> criteriaQuery =
        cb.createQuery(OrganizationMemberEntity.class);

    Root<OrganizationMemberEntity> root = criteriaQuery.from(OrganizationMemberEntity.class);

    List<Predicate> predicates = new ArrayList<>();
    // defining the organization search clause
    predicates.add(cb.equal(root.get("organization"), org));

    // search filter
    if (search != null && !search.isEmpty()) {
      List<Predicate> searchTermsPredicates = new ArrayList<>();
      Subquery<String> subquery = criteriaQuery.subquery(String.class);
      Root<UserEntity> subRoot = subquery.from(UserEntity.class);

      // Add your search predicate
      for (String stringToSearch : search.trim().split(",")) {
        searchTermsPredicates.add(
            cb.or(getSearchOptionPredicateArray(stringToSearch, cb, subRoot)));
      }

      subquery.select(subRoot.get("id"));
      subquery.where(cb.or(searchTermsPredicates.toArray(Predicate[]::new)));

      // Now add the subquery-based predicate
      predicates.add(root.get("userId").in(subquery));
    }

    // Service-account users (e.g. an API credential's client) can be org members, but they are
    // not people: leave them out here, not after paging, so pages stay full and the list matches
    // getMembersCount.
    Subquery<String> serviceAccounts = criteriaQuery.subquery(String.class);
    Root<UserEntity> serviceAccountRoot = serviceAccounts.from(UserEntity.class);
    serviceAccounts.select(serviceAccountRoot.get("id"));
    serviceAccounts.where(cb.isNotNull(serviceAccountRoot.get("serviceAccountClientLink")));
    predicates.add(cb.not(root.get("userId").in(serviceAccounts)));

    if (excludeAdmin) {
      List<Predicate> excludeAdminsPredicates = new ArrayList<>();
      Subquery<String> subquery = criteriaQuery.subquery(String.class);
      Root<UserEntity> subRoot = subquery.from(UserEntity.class);
      excludeAdminsPredicates.add(cb.like(subRoot.get(USERNAME), "org-admin-%", ESCAPE_BACKSLASH));
      excludeAdminsPredicates.add(cb.equal(cb.length(subRoot.get(USERNAME)), "46"));

      subquery.select(subRoot.get("id"));
      subquery.where(cb.not(cb.and(excludeAdminsPredicates.toArray(Predicate[]::new))));

      predicates.add(root.get("userId").in(subquery));
    }

    criteriaQuery
        .where(predicates.toArray(Predicate[]::new))
        .orderBy(cb.asc(root.get("createdAt")));
    return em.createQuery(criteriaQuery);
  }

  private Predicate[] getSearchOptionPredicateArray(
      String value, CriteriaBuilder builder, Root<UserEntity> from) {
    value = value.trim().toLowerCase();
    List<Predicate> orPredicates = new ArrayList<>();
    if (!value.isEmpty()) {
      value = "%" + value + "%"; // contains in SQL query manner
      orPredicates.add(builder.like(from.get(USERNAME), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(from.get(EMAIL), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(builder.lower(from.get(FIRST_NAME)), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(builder.lower(from.get(LAST_NAME)), value, ESCAPE_BACKSLASH));
    }
    return orPredicates.toArray(Predicate[]::new);
  }

  @Override
  public Stream<UserModel> searchForMembersStream(
      String search, Integer firstResult, Integer maxResults, boolean excludeAdmin) {
    var query = membersQuery(search, excludeAdmin);
    return closing(paginateQuery(query, firstResult, maxResults).getResultStream())
        .filter(Objects::nonNull)
        .map(OrganizationMemberEntity::getUserId)
        .map(this::getMemberUserOrWarn)
        .filter(Objects::nonNull)
        .filter(u -> u.getServiceAccountClientLink() == null);
  }

  @Override
  public Stream<OrganizationMemberModel> getOrganizationMembersStream() {
    TypedQuery<OrganizationMemberEntity> query =
        em.createNamedQuery("getOrganizationMembers", OrganizationMemberEntity.class);
    query.setParameter("organization", org);

    return query
        .getResultStream()
        .map(
            organizationMemberEntity ->
                new OrganizationMemberAdapter(session, realm, em, organizationMemberEntity));
  }

  @Override
  public Stream<OrganizationMemberModel> searchForOrganizationMembersStream(
      String search, Integer firstResult, Integer maxResults) {
    CriteriaBuilder criteriaBuilder = em.getCriteriaBuilder();
    CriteriaQuery<OrganizationMemberEntity> criteriaQuery =
        criteriaBuilder.createQuery(OrganizationMemberEntity.class);

    Root<OrganizationMemberEntity> root = criteriaQuery.from(OrganizationMemberEntity.class);

    List<Predicate> predicates = new ArrayList<>();
    // defining the organization search clause
    predicates.add(criteriaBuilder.equal(root.get("organization"), org));
    if (search != null && !search.isEmpty()) {
      var userIds = userIdsSubquery(criteriaQuery, search);
      predicates.add(root.get("userId").in(userIds));
    }

    criteriaQuery
        .where(predicates.toArray(Predicate[]::new))
        .orderBy(criteriaBuilder.asc(root.get("createdAt")));

    TypedQuery<OrganizationMemberEntity> query = em.createQuery(criteriaQuery);

    return closing(paginateQuery(query, firstResult, maxResults).getResultStream())
        .filter(Objects::nonNull)
        .map(
            organizationMemberEntity ->
                new OrganizationMemberAdapter(session, realm, em, organizationMemberEntity));
  }

  private Subquery<String> userIdsSubquery(CriteriaQuery<?> query, String search) {
    CriteriaBuilder cb = em.getCriteriaBuilder();
    Subquery<String> subquery = query.subquery(String.class);
    Root<UserEntity> subRoot = subquery.from(UserEntity.class);

    subquery.select(subRoot.get("id"));
    List<Predicate> subqueryPredicates = new ArrayList<>();

    subqueryPredicates.add(cb.equal(subRoot.get("realmId"), realm.getId()));

    List<Predicate> searchTermsPredicates = new ArrayList<>();
    // define search terms
    for (String stringToSearch : search.trim().split(",")) {
      searchTermsPredicates.add(cb.or(getSearchOptionPredicateArray(stringToSearch, cb, subRoot)));
    }
    Predicate searchPredicate = cb.or(searchTermsPredicates.toArray(Predicate[]::new));
    subqueryPredicates.add(searchPredicate);

    subquery.where(subqueryPredicates.toArray(Predicate[]::new));

    return subquery;
  }

  @Override
  public Long getMembersCount(boolean excludeAdmin) {
    TypedQuery<Long> query =
        em.createNamedQuery(
            excludeAdmin
                ? "getOrganizationMembersCountExcludeAdmin"
                : "getOrganizationMembersCount",
            Long.class);
    query.setParameter("organization", org);
    return query.getSingleResult();
  }

  @Override
  public Stream<UserModel> getMembersStream(boolean excludeAdmin) {
    var query = membersQuery(null, excludeAdmin);
    return query
        .getResultStream()
        .filter(Objects::nonNull)
        .map(OrganizationMemberEntity::getUserId)
        .map(this::getMemberUserOrWarn)
        .filter(Objects::nonNull)
        .filter(u -> u.getServiceAccountClientLink() == null);
  }

  private UserModel getMemberUserOrWarn(String userId) {
    UserModel user = session.users().getUserById(realm, userId);
    if (user == null) {
      log.warnf(
          "Organization %s has a membership record for user %s, but no user with that id exists."
              + " Skipping this member.",
          org.getId(), userId);
    }
    return user;
  }

  @Override
  public boolean hasMembership(UserModel user) {
    return getMembershipEntity(user) != null;
  }

  private OrganizationMemberEntity getMembershipEntity(UserModel user) {
    TypedQuery<OrganizationMemberEntity> query =
        em.createNamedQuery("getOrganizationMemberByUserId", OrganizationMemberEntity.class);
    query.setParameter("organization", org);
    query.setParameter("userId", user.getId());
    query.setMaxResults(1);
    return query.getResultList().stream().findFirst().orElse(null);
  }

  @Override
  public void grantMembership(UserModel user) {
    if (hasMembership(user)) return;
    OrganizationMemberEntity m = new OrganizationMemberEntity();
    m.setId(KeycloakModelUtils.generateId());
    m.setUserId(user.getId());
    m.setOrganization(org);
    em.persist(m);
    // Deliberately not org.getMembers().add(m): OrganizationMemberEntity.organization is the
    // owning side of the association, so em.persist above fully writes the row. Adding to the
    // inverse collection only syncs it in memory, and doing so initializes the LAZY collection,
    // reading every membership row of the organization on the auto-join login path.
    MembershipEventPublisher.memberAdded(session, realm, this, user);
  }

  @Override
  public void revokeMembership(UserModel user) {
    OrganizationMemberEntity member = getMembershipEntity(user);
    if (member == null) return;

    if (isLoaded(em, org, "members")) {
      org.getMembers().remove(member);
    }
    em.remove(member);

    List<UserOrganizationRoleMappingEntity> mappings = getRolesEntityByUserStream(user).toList();
    List<String> roleNames = mappings.stream().map(e -> e.getRole().getName()).toList();
    mappings.forEach(
        e -> {
          OrganizationRoleEntity role = e.getRole();
          if (isLoaded(em, role, "userMappings")) {
            role.getUserMappings().remove(e);
          }
          em.remove(e);
        });
    if (user.getEmail() != null) revokeInvitations(user.getEmail());

    // Publish only once everything is removed, so that listeners see the final state.
    roleNames.forEach(
        name -> MembershipEventPublisher.roleRevoked(session, realm, this, user, name));
    MembershipEventPublisher.memberRemoved(session, realm, this, user);
  }

  @Override
  public Long getInvitationsCount() {
    TypedQuery<Long> query = em.createNamedQuery("getInvitationCount", Long.class);
    query.setParameter("organization", org);
    return query.getSingleResult();
  }

  @Override
  public Stream<InvitationModel> getInvitationsStream() {
    /*
          public List<InvitationEntity> getInvitationsByRealmAndEmail(String realmName, String email) {
      TypedQuery<InvitationEntity> query =
          em.createNamedQuery("getInvitationsByRealmAndEmail", InvitationEntity.class);
      query.setParameter("realmId", realmName);
      query.setParameter("search", email);
      return query.getResultList();
    }
      */
    return org.getInvitations().stream().map(i -> new InvitationAdapter(session, realm, em, i));
  }

  @Override
  public InvitationModel getInvitation(String id) {
    InvitationEntity ie = em.find(InvitationEntity.class, id);
    if (ie != null && ie.getOrganization().equals(org)) {
      return new InvitationAdapter(session, realm, em, ie);
    } else {
      return null;
    }
  }

  @Override
  public void revokeInvitation(String id) {
    org.getInvitations().removeIf(inv -> inv.getId().equals(id));
  }

  @Override
  public void revokeInvitations(String email) {
    TypedQuery<InvitationEntity> query =
        em.createNamedQuery("getInvitationsByOrganizationAndEmail", InvitationEntity.class);
    query.setParameter("organization", org);
    query.setParameter("search", email.toLowerCase());
    query.getResultList().stream()
        // The named query matches with LIKE, where "_" in an address is a wildcard. Keep the
        // exact-match semantics the collection filter had.
        .filter(inv -> inv.getEmail() != null && inv.getEmail().equalsIgnoreCase(email))
        .forEach(
            inv -> {
              if (isLoaded(em, org, "invitations")) {
                org.getInvitations().remove(inv);
              }
              em.remove(inv);
            });
  }

  @Override
  public InvitationModel addInvitation(String email, UserModel inviter) {
    InvitationEntity inv = new InvitationEntity();
    inv.setId(KeycloakModelUtils.generateId());
    inv.setOrganization(org);
    inv.setEmail(email.toLowerCase());
    inv.setInviterId(inviter.getId());
    em.persist(inv);
    org.getInvitations().add(inv);
    return new InvitationAdapter(session, realm, em, inv);
  }

  @Override
  public Stream<OrganizationRoleModel> getRolesStream() {
    return org.getRoles().stream()
        .map(r -> new OrganizationRoleAdapter(session, realm, em, this, r));
  }

  @Override
  public Stream<OrganizationRoleModel> getRolesByUserStream(UserModel user) {
    return getRolesEntityByUserStream(user)
        .map(r -> new OrganizationRoleAdapter(session, realm, em, this, r.getRole()));
  }

  @Override
  public OrganizationMemberModel getMembershipDetails(UserModel user) {
    TypedQuery<OrganizationMemberEntity> query =
        em.createNamedQuery("getOrganizationMemberByUserId", OrganizationMemberEntity.class);
    query.setParameter("organization", org);
    query.setParameter("userId", user.getId());
    try {
      OrganizationMemberEntity organizationMemberEntity = query.getSingleResult();
      return new OrganizationMemberAdapter(session, realm, em, organizationMemberEntity);
    } catch (Exception e) {
      return null;
    }
  }

  @Override
  public void removeRole(String name) {
    org.getRoles().removeIf(r -> r.getName().equals(name));
  }

  @Override
  public OrganizationRoleModel addRole(String name) {
    OrganizationRoleEntity r = new OrganizationRoleEntity();
    r.setId(KeycloakModelUtils.generateId());
    r.setName(name);
    r.setOrganization(org);
    em.persist(r);
    org.getRoles().add(r);
    return new OrganizationRoleAdapter(session, realm, em, this, r);
  }

  @Override
  public Stream<IdentityProviderModel> getIdentityProvidersStream() {
    return IdentityProviders.getIdentityProvidersStream(
        session, em, getRealm(), "home.idp.discovery.org", getId(), false);
  }

  private Predicate[] getSearchOptionPredicateArray(
      String value, CriteriaBuilder builder, From<?, UserEntity> from) {
    value = value.trim().toLowerCase();
    List<Predicate> orPredicates = new ArrayList<>();
    if (!value.isEmpty()) {
      value = "%" + value + "%"; // contains in SQL query manner
      orPredicates.add(builder.like(from.get(USERNAME), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(from.get(EMAIL), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(builder.lower(from.get(FIRST_NAME)), value, ESCAPE_BACKSLASH));
      orPredicates.add(builder.like(builder.lower(from.get(LAST_NAME)), value, ESCAPE_BACKSLASH));
    }
    return orPredicates.toArray(Predicate[]::new);
  }

  private Stream<UserOrganizationRoleMappingEntity> getRolesEntityByUserStream(UserModel user) {
    TypedQuery<UserOrganizationRoleMappingEntity> query =
        em.createNamedQuery("getMappingsByUser", UserOrganizationRoleMappingEntity.class);
    query.setParameter("userId", user.getId());
    query.setParameter("orgId", org.getId());
    try {
      return query.getResultStream();
    } catch (Exception ignore) {
      return Stream.empty();
    }
  }
}

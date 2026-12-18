package io.phasetwo.service.util;

import static io.phasetwo.service.Orgs.ORG_CONFIG_MULTIPLE_IDPS_KEY;
import static io.phasetwo.service.Orgs.ORG_OWNER_CONFIG_KEY;
import static io.phasetwo.service.Orgs.ORG_SHARED_IDP_KEY;

import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.MapJoin;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.hibernate.Session;
import org.keycloak.broker.provider.IdentityProvider;
import org.keycloak.broker.provider.IdentityProviderFactory;
import org.keycloak.broker.social.SocialIdentityProvider;
import org.keycloak.models.Constants;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.jpa.entities.IdentityProviderEntity;
import org.keycloak.representations.idm.IdentityProviderMapperRepresentation;
import org.keycloak.representations.idm.IdentityProviderRepresentation;

public final class IdentityProviders {

  private IdentityProviders() {}

  /**
   * The only identity provider mapper types a delegated organization admin (a holder of the
   * org-scoped {@code manage-identity-providers} role) is permitted to create or update. This is an
   * <strong>allowlist by design</strong>: the set is restricted to attribute mappers that merely
   * copy incoming claims/attributes onto the brokered user's profile, and every other mapper type is
   * denied.
   *
   * <p>A denylist is not sufficient here — mappers can escalate privilege through many vectors: role
   * importers grant realm/client roles (e.g. {@code realm-management.realm-admin}); group importers
   * join groups carrying privileged composite roles; attribute mappers can overwrite security
   * relevant attributes; and custom or future mapper types are unknowable in advance. All such
   * mappers apply without checking that the delegated admin holds the granted privilege, so only an
   * explicitly vetted allowlist is safe. Full realm admins ({@code manage-organizations}) are not
   * subject to this restriction.
   *
   * <p><strong>Username mappers are deliberately excluded.</strong> {@code oidc-username-idp-mapper}
   * and {@code saml-username-idp-mapper} set the brokered user's local username from an
   * IdP-controlled claim. The username is the account-linking key: under a first-broker-login flow
   * that auto-links by username (e.g. {@code idp-create-user-if-unique} followed by
   * {@code idp-auto-link}), a delegated admin who controls the external IdP could assert a claim that
   * resolves to a victim's username and be signed in as that victim, with no credentials. Setting the
   * username from a claim is therefore a privileged operation reserved for full realm admins.
   */
  public static final Set<String> ORG_ADMIN_ALLOWED_MAPPER_TYPES =
      Set.of("oidc-user-attribute-idp-mapper", "saml-user-attribute-idp-mapper");

  /**
   * @return true if the mapper type is on the delegated-org-admin allowlist and may therefore be
   *     created or updated by a holder of the org-scoped {@code manage-identity-providers} role. A
   *     null mapper or null/unrecognized mapper type returns false (deny by default).
   */
  public static boolean isMapperAllowedForOrgAdmin(IdentityProviderMapperRepresentation mapper) {
    return mapper != null
        && mapper.getIdentityProviderMapper() != null
        && ORG_ADMIN_ALLOWED_MAPPER_TYPES.contains(mapper.getIdentityProviderMapper());
  }

  public static Set<String> getAttributeMultivalued(Map<String, String> config, String attrKey) {
    if (config == null) {
      return new HashSet<>();
    }
    String attrValue = config.get(attrKey);
    if (attrValue == null) return new HashSet<>();
    return new HashSet<>(Arrays.asList(Constants.CFG_DELIMITER_PATTERN.split(attrValue)));
  }

  public static void setAttributeMultivalued(
      Map<String, String> config, String attrKey, Set<String> attrValues) {
    if (config == null) {
      return;
    }

    if (attrValues == null || attrValues.size() == 0) {
      // Remove attribute
      config.put(attrKey, null);
    } else {
      String attrValueFull = String.join(Constants.CFG_DELIMITER, attrValues);
      config.put(attrKey, attrValueFull);
    }
  }

  public static void removeOrganization(String orgId, IdentityProviderModel idp) {
    var orgs = IdentityProviders.getAttributeMultivalued(idp.getConfig(), ORG_OWNER_CONFIG_KEY);
    orgs.remove(orgId);
    IdentityProviders.setAttributeMultivalued(idp.getConfig(), ORG_OWNER_CONFIG_KEY, orgs);
    if (orgs.size() > 1) {
      idp.getConfig().put(ORG_SHARED_IDP_KEY, "true");
    } else {
      idp.getConfig().put(ORG_SHARED_IDP_KEY, "false");
    }
  }

  public static void addMultiOrganization(
      OrganizationModel organization, IdentityProviderRepresentation representation) {
    var orgs =
        IdentityProviders.getAttributeMultivalued(representation.getConfig(), ORG_OWNER_CONFIG_KEY);
    orgs.add(organization.getId());
    IdentityProviders.setAttributeMultivalued(
        representation.getConfig(), ORG_OWNER_CONFIG_KEY, orgs);
    if (orgs.size() > 1) {
      representation.getConfig().put(ORG_SHARED_IDP_KEY, "true");
    } else {
      representation.getConfig().put(ORG_SHARED_IDP_KEY, "false");
    }
  }

  /* code copied from keycloak */
  public static IdentityProviderModel toModel(
      IdentityProviderEntity entity, KeycloakSession session, EntityManager em) {
    if (entity == null) {
      return null;
    } else {
      IdentityProviderModel identityProviderModel =
          getModelFromProviderFactory(entity.getProviderId(), session);
      identityProviderModel.setProviderId(entity.getProviderId());
      identityProviderModel.setAlias(entity.getAlias());
      identityProviderModel.setDisplayName(entity.getDisplayName());
      identityProviderModel.setInternalId(entity.getInternalId());
      Map<String, String> config = new HashMap(entity.getConfig());
      identityProviderModel.setConfig(config);
      identityProviderModel.setEnabled(entity.isEnabled());
      identityProviderModel.setLinkOnly(entity.isLinkOnly());
      identityProviderModel.setHideOnLogin(entity.isHideOnLogin());
      identityProviderModel.setTrustEmail(entity.isTrustEmail());
      identityProviderModel.setAuthenticateByDefault(entity.isAuthenticateByDefault());
      identityProviderModel.setFirstBrokerLoginFlowId(entity.getFirstBrokerLoginFlowId());
      identityProviderModel.setPostBrokerLoginFlowId(entity.getPostBrokerLoginFlowId());
      identityProviderModel.setOrganizationIds(
          getOrganizationIdsForIdp(em, entity.getInternalId()));
      identityProviderModel.setStoreToken(entity.isStoreToken());
      identityProviderModel.setAddReadTokenRoleOnCreate(entity.isAddReadTokenRoleOnCreate());
      return identityProviderModel;
    }
  }

  /* code copied from keycloak */
  private static Set<String> getOrganizationIdsForIdp(EntityManager em, String idpInternalId) {
    return new LinkedHashSet<>(
        em.createNamedQuery("getOrganizationIdsByIdp", String.class)
            .setParameter("idpId", idpInternalId)
            .getResultList());
  }

  /* code copied from keycloak */
  private static IdentityProviderModel getModelFromProviderFactory(
      String providerId, KeycloakSession session) {
    IdentityProviderFactory factory =
        (IdentityProviderFactory)
            session
                .getKeycloakSessionFactory()
                .getProviderFactory(IdentityProvider.class, providerId);
    if (factory == null) {
      factory =
          (IdentityProviderFactory)
              session
                  .getKeycloakSessionFactory()
                  .getProviderFactory(SocialIdentityProvider.class, providerId);
    }

    if (factory != null) {
      return factory.createConfig();
    } else {
      return new IdentityProviderModel();
    }
  }

  public static Stream<IdentityProviderModel> getIdentityProvidersStream(
      KeycloakSession session,
      EntityManager em,
      RealmModel realm,
      String configKey,
      String configValue,
      boolean exact) {
    CriteriaBuilder builder = em.getCriteriaBuilder();
    CriteriaQuery<IdentityProviderEntity> query = builder.createQuery(IdentityProviderEntity.class);
    Root<IdentityProviderEntity> idp = query.from(IdentityProviderEntity.class);
    List<Predicate> predicates = new ArrayList<>();
    predicates.add(builder.equal(idp.get("realmId"), realm.getId()));
    String dbProductName =
        em.unwrap(Session.class)
            .doReturningWork((connection) -> connection.getMetaData().getDatabaseProductName());
    MapJoin<IdentityProviderEntity, String, String> configJoin = idp.joinMap("config");
    Predicate configNamePredicate = builder.equal(configJoin.key(), configKey);

    var value = exact ? configValue : "%" + configValue + "%";
    if (dbProductName.equals("Oracle")) {
      // TODO update this for exact match
      Predicate configValuePredicate =
          builder.equal(
              builder.function(
                  "DBMS_LOB.COMPARE", Integer.class, configJoin.value(), builder.literal(value)),
              0);
      predicates.add(builder.and(configNamePredicate, configValuePredicate));
    } else {
      if (exact) {
        predicates.add(builder.and(configNamePredicate, builder.equal(configJoin.value(), value)));
      } else {
        predicates.add(builder.and(configNamePredicate, builder.like(configJoin.value(), value)));
      }
    }

    query.orderBy(builder.asc(idp.get("alias")));
    TypedQuery<IdentityProviderEntity> typedQuery =
        em.createQuery(query.select(idp).where(predicates.toArray(Predicate[]::new)));
    return typedQuery.getResultStream().map(e -> toModel(e, session, em));
  }

  public static boolean isMultipleIdpsConfigEnabled(RealmModel realm) {
    return realm.getAttribute(ORG_CONFIG_MULTIPLE_IDPS_KEY, false);
  }

  public static Set<String> strListToSet(String input) {
    if (input == null || input.isEmpty()) {
      return Collections.emptySet();
    }
    return Arrays.stream(input.split("##"))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .collect(Collectors.toSet());
  }

  public static boolean strListContains(String input, String match) {
    return strListToSet(input).contains(match);
  }
}

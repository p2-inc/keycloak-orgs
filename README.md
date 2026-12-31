# Organizations for Keycloak

<!-- phasetwo:banner:start - managed by p2-inc/shared-github-actions, edit there -->
[![build](https://img.shields.io/github/actions/workflow/status/p2-inc/keycloak-orgs/ci.yml?branch=main&label=build)](https://github.com/p2-inc/keycloak-orgs/actions/workflows/ci.yml) [![Maven Central](https://img.shields.io/maven-central/v/io.phasetwo.keycloak/keycloak-orgs?label=maven%20central)](https://central.sonatype.com/artifact/io.phasetwo.keycloak/keycloak-orgs) [![license](https://img.shields.io/badge/license-ELv2-blue)](COPYING) [![docs](https://img.shields.io/badge/docs-phasetwo.io-blue)](https://phasetwo.io/docs/organizations/)

📚 [Documentation](https://phasetwo.io/docs/organizations/) • 🚀 [Hosted Keycloak](https://dash.phasetwo.io/?utm_source=github&utm_medium=readme&utm_campaign=keycloak-orgs) • 🤖 [Keycloak Skills](https://github.com/p2-inc/keycloak-skills) • 💬 [Support](mailto:support@phasetwo.io)

> [!TIP]
> **Run this in our cloud, no setup needed.** Phase Two hosts Keycloak with this extension and the rest of ours built in. [Try it free with your own cluster →](https://dash.phasetwo.io/?utm_source=github&utm_medium=readme&utm_campaign=keycloak-orgs)
>
> **Using a coding agent?** Add the Phase Two Keycloak skills ([launch post](https://phasetwo.io/blog/keycloak-skills-mcp-launch)) to Claude Code, Cursor or Codex so your agent can set up passwordless login, SSO, organizations and clusters for you:
>
> ```sh
> # Install the skills (connects to our hosted MCP server)
> claude plugin marketplace add p2-inc/keycloak-skills
> claude plugin install phasetwo@keycloak-skills
> # Or connect to the MCP server directly
> claude mcp add --transport http keycloak https://mcp.phasetwo.io/mcp
> ```
<!-- phasetwo:banner:end -->

_Single realm, multi-tenancy for SaaS apps_

This project intends to provide a range of Keycloak extensions focused on solving several of the common use cases of multi-tenant SaaS applications that Keycloak does not solve out of the box.

The extensions herein are used in the [Phase Two](https://phasetwo.io) cloud offering, and are released here as part of its commitment to making its [core extensions](https://phasetwo.io/docs/introduction/open-source) open source. Please consult the [license](COPYING) for information regarding use.

> :exclamation: See [our note regarding Keycloak's upcoming organizations feature](./docs/note-keycloak-organizations-feature.md).

## Contents

- [Organizations for Keycloak](#organizations-for-keycloak)
  - [Contents](#contents)
  - [Overview](#overview)
    - [Definitions](#definitions)
  - [Quick start](#quick-start)
  - [Building and testing](#building-and-testing)
  - [Cypress-Test](#cypress-test)
  - [Installation](#installation)
    - [Admin UI](#admin-ui)
    - [Compatibility](#compatibility)
  - [Extensions](#extensions)
    - [Data](#data)
      - [Models](#models)
      - [Entities](#entities)
    - [Resources](#resources)
    - [Mappers](#mappers)
    - [Events](#events)
    - [Authentication](#authentication)
      - [Invitations](#invitations)
      - [IdP Discovery](#idp-discovery)
      - [Conditional Attributes](#conditional-attributes)
    - [Import/Export organizations](#importexport-organizations)
    - [Workflows](#workflows)
    - [Active Organization](#active-organization)
    - [Global organization settings](#global-organization-settings)
    - [Organizations shared IDPs](#organizations-shared-idps)
    - [SCIM (experimental)](#scim-experimental)
  - [License](#license)

## Overview

If you search for "multi-tenant Keycloak", you'll find several opinionated approaches, each promising, and each with their own trade-offs. This project represents one such approach. It was built initially for a multi-tenant, public cloud, SaaS application. It has now been, in the form of the [Phase Two](https://phasetwo.io) cloud offering, adopted by several other companies for the same purpose.

Other approaches that we tried and decided against were:

- One Realm for each tenant
- Using existing Keycloak Groups to model Organizations, Roles and Memberships

But each of these approaches had trade-offs of scale or frailty we found undesirable or unacceptable to meet our requirements. Instead, we opted to make Organizations, and their Invitations, Roles and Memberships first-class entities in Keycloak.

We recently did a presentation at Keycloak DevDay 2024 on the features of the keycloak-orgs extension. Watch the full video for an introduction and more information about what is possible
[![Multi-Tenancy in Keycloak](https://img.youtube.com/vi/DNq51wWw3F4/0.jpg)](https://www.youtube.com/watch?v=DNq51wWw3F4)

### Definitions

- **Organizations** are "tenants" or "customers" as commonly used. A Realm can have multiple Organizations.
- **Memberships** are the relationship of Users to Organizations. Users may be members of multiple Organizations.
- **Roles** are mechanisms of role-based security specific to an Organization, much like Keycloak Realm Roles and Client Roles. In addition to a set of standard roles related to Organization data visibility and management, administrators can create Roles unique to an organization. Users who are Members of Organizations can be granted that Organization's Roles.
- **Invitations** allow Users and non-Users to be invited to join an Organization. Invitations can be created by administrators or Organization members with permission.
- **Domains** are email domains that are used to automatically select Organization IdPs using the optional authenticators. Included is a facility to validate customer domain ownership using DNS records.

## Quick start

The easiest way to get started is our [Docker image](https://quay.io/repository/phasetwo/phasetwo-keycloak?tab=tags). Documentation and examples for using it are in the [phasetwo-containers](https://github.com/p2-inc/phasetwo-containers) repo. The most recent version of this extension is included.

## Building and testing

Checkout this project and run `mvn clean install`, which will build the source, run all unit/integration tests, and produce a jar in the `target/` directory. The build enforces Google Java formatting standards via [Spotless](https://github.com/diffplug/spotless); run `mvn spotless:apply` to auto-format your code before committing.

### Code formatting

Spotless replaces the previously used Spotify `fmt-maven-plugin`. Use `mvn spotless:check` to verify formatting and `mvn spotless:apply` to fix it.

To enforce formatting automatically before every push, install the provided git pre-push hook:

```
mvn spotless:install-git-pre-push-hook
```

When you push, the hook runs `spotless:check`. If violations are found, it automatically runs `spotless:apply`, aborts the push, and lets you review and commit the formatted files before retrying.

### Cypress tests

For more information you can refer to [cypress-tests](./docs/cypress-tests.md).

## Installation

The maven build only produces a jar of the code here, and some additional libraries are necessary when using this library. If you are intending to use this library outside of the [Phase Two Docker image](https://quay.io/repository/phasetwo/phasetwo-keycloak), please consult the `pom.xml` file in the [phasetwo-containers repo](https://github.com/p2-inc/phasetwo-containers/blob/main/libs/pom.xml) for more information on what is required. Furthermore, there are some uses of the `keycloak-admin-client` by this library. Because of the way Quarkus does augmentation of this dependency, it is necessary to include this when building Keycloak itself. Our image has these changes, but they will [never be included](https://github.com/keycloak/keycloak/issues/25589) in the default Keycloak image. We encourage you to either use our [base Docker image](https://quay.io/repository/phasetwo/keycloak-crdb) that includes this, or see the [`pom.xml` diffs](https://github.com/keycloak/keycloak/compare/24.0.3...p2-inc:keycloak:24.0.3_crdb#diff-398bf5e6ab6c70cc2fa4c088f20e15b2a3777e8e67b82afe65b5784226bc07cb) for an example of how to do it yourself.

During the first run, some initial migrations steps will occur:

- Database migrations will be run to add the tables for use by the JPA entities. These have been tested with SQL Server, MySQL, MariaDB, H2, and Postgres. Other database types may fail.
- Initial `realm-management` client roles (`view-organizations` and `manage-organizations`) will be be added to each realm.

### Admin UI

If you are using the extension as bundled in the [Docker image](https://quay.io/repository/phasetwo/phasetwo-keycloak) or by building our [Admin UI theme](https://github.com/p2-inc/keycloak-ui), you must take an additional step in order to show that theme. In the Admin Console UI, go to the _Realm Settings_ -> _Themes_ page and select `phasetwo.v2`. Then, the "Organizations" section will be available in the left navigation.

**Because of a quirk in Keycloak, if you are logging in to the `master` realm, the theme must be set in _that_ realm, rather than the realm you wish to administer.**

### Compatibility

Although it has been developed and working since Keycloak 9.0.0, the extensions are currently known to work with Keycloak > 17.0.0. Other versions may work also. Additionally, because of the fast pace of breaking changes since Keycloak "X" (Quarkus version), we don't make any guaranteed that this will work with any version other than it is packaged with in the [Docker image](https://quay.io/repository/phasetwo/phasetwo-keycloak).

#### Hibernate 7.2 / Quarkus 3.31

The [Quarkus 3.31 migration guide](https://github.com/quarkusio/quarkus/wiki/Migration-Guide-3.31) upgrades Hibernate ORM to 7.2. The [Hibernate 7.2 migration guide](https://docs.hibernate.org/orm/7.2/migration-guide/#AzureSQLServerDialect) introduces a behavioral change in **Child Session Flush/Close**:

- When the parent session is flushed, the child session is now also flushed.
- When the parent session is closed, the child session is now also closed.

As a result, explicit `em.flush()` calls inside a `runJobInTransaction` lambda (or any code path that uses a child session sharing the parent's transactional context) can cascade to sibling child sessions and interfere with transaction rollback semantics. Specifically, this affected `JpaOrganizationProvider.createOrganization` where an explicit `em.flush()` after `em.persist()` causes partial writes to survive a rollback triggered by a duplicate-detection exception during organization import.

An idea is to remove unnecessary explicit flushes and rely on JPA auto-flush-before-query and transaction-commit ordering.

#### Databases

We officially support CockroachDB, PostgreSQL, and MySQL. We welcome PRs that add compatibility with other databases.

The following database versions are covered by CI smoke tests on every push:

| Database   | Version tested |
|------------|---------------|
| PostgreSQL | 18            |
| MySQL      | 8.4           |
| MariaDB    | 11.8          |

CockroachDB is tested manually rather than in CI: DDL operations (including Keycloak's schema startup) can take a long time in CockroachDB and are difficult to run reliably in an automated pipeline.

If you are opening a PR that adds or restores compatibility with a database, please include a corresponding test that extends [`AbstractDbCompatibilityTest`](src/test/java/io/phasetwo/service/resource/AbstractDbCompatibilityTest.java) — see the existing [`MySQLCompatibilityTest`](src/test/java/io/phasetwo/service/resource/MySQLCompatibilityTest.java), [`MariaDBCompatibilityTest`](src/test/java/io/phasetwo/service/resource/MariaDBCompatibilityTest.java), and [`PostgreSQLCompatibilityTest`](src/test/java/io/phasetwo/service/resource/PostgreSQLCompatibilityTest.java) for reference.

## Extensions

### Data

We've adopted a similar model that Keycloak uses for making the Organization data available to the application. There is a custom SPI that makes the [OrganizationProvider](src/main/java/io/phasetwo/service/model/OrganizationProvider.java) available. The methods provided are:

```java
  OrganizationModel createOrganization(
      RealmModel realm, String name, UserModel createdBy, boolean admin);

  OrganizationModel createOrganization(
      RealmModel realm, String id, String name, UserModel createdBy, boolean admin);

  OrganizationModel getOrganizationById(RealmModel realm, String id);

  Stream<OrganizationModel> searchForOrganizationStream(
      RealmModel realm,
      Map<String, String> attributes,
      Integer firstResult,
      Integer maxResults,
      Optional<UserModel> member);

  Long getOrganizationsCount(RealmModel realm, String search);

  boolean removeOrganization(RealmModel realm, String id);

  void removeOrganizations(RealmModel realm);

  Stream<OrganizationModel> getOrganizationsStreamForDomain(
      RealmModel realm, String domain, boolean verified);

  Stream<OrganizationModel> getUserOrganizationsStream(RealmModel realm, UserModel user);

  Stream<InvitationModel> getUserInvitationsStream(RealmModel realm, UserModel user);
```

#### Models

The OrganizationProvider returns model delegates that wrap the underlying entities and provide conveniences for working with the data. They are available in the `io.phasetwo.service.model` package.

- [OrganizationModel](src/main/java/io/phasetwo/service/model/OrganizationModel.java)
- [OrganizationRoleModel](src/main/java/io/phasetwo/service/model/OrganizationRoleModel.java)
- [InvitationModel](src/main/java/io/phasetwo/service/model/InvitationModel.java)
- [DomainModel](src/main/java/io/phasetwo/service/model/DomainModel.java)

#### Entities

There are JPA entities that represent the underlying tables that are available in the `io.phasetwo.service.model.jpa.entity` package. The providers and models are implemented using these entities in the `io.phasetwo.service.model.jpa` package.

- [OrganizationEntity](src/main/java/io/phasetwo/service/model/jpa/entity/OrganizationEntity.java)
- [OrganizationAttributeEntity](src/main/java/io/phasetwo/service/model/jpa/entity/OrganizationAttributeEntity.java)
- [OrganizationMemberEntity](src/main/java/io/phasetwo/service/model/jpa/entity/OrganizationMemberEntity.java)
- [OrganizationRoleEntity](src/main/java/io/phasetwo/service/model/jpa/entity/OrganizationRoleEntity.java)
- [UserOrganizationRoleMappingEntity](src/main/java/io/phasetwo/service/model/jpa/entity/UserOrganizationRoleMapping.java)
- [InvitationEntity](src/main/java/io/phasetwo/service/model/jpa/entity/InvitationEntity.java)
- [DomainEntity](src/main/java/io/phasetwo/service/model/jpa/entity/DomainEntity.java)

### Resources

A group of custom REST resources are made available for administrator and customer use and UI. Current documentation on the available resource methods is in this [openapi.yaml](https://github.com/p2-inc/phasetwo-docs/blob/master/openapi.yaml) specification file, and you can find browsable documentation on the [Phase Two API](https://phasetwo.io/api/) site.

- Organizations - CRUD Organizations
- Memberships - CRUD and check User-Organization membership
- Roles - CRUD Organization Roles and grant/revoke Roles to Users
- [Bulk Roles](./docs/bulk-roles.md) - support for bulk Roles resources
- Identity Providers - A subset of the Keycloak IdP APIs that allows Organization administrators to manage their own IdP

### Events

For more information you can refer to: [Events](./docs/events.md)

### Import/Export organizations

For more information you can refer to: [Import/Export](./docs/import-export.md)

### Workflows

Organization events, conditions and steps for [Keycloak Workflows](https://www.keycloak.org/docs/latest/server_admin/index.html#managing_workflows), for example to grant a role to new members or to expire a role after some time.

For more information you can refer to: [Workflows](./docs/workflows.md)

### Mappers

There are currently two OIDC mapper that adds either Organization attributes or Organization membership and roles to the token. An example of the format of the membership addition to the token is:

```json
  "organizations": {
    "5aeb9aeb-97a3-4deb-af9f-516615b59a2d" : {
      "name": "foo",
      "roles": [ "admin", "viewer" ]
    }
  }
```

You can configure the mapper, by going to **Clients** > **_your-client-name_** > **Client scopes** > **_your-client-name_-dedicated** and choosing to add a new mapper **By configuration**. Once selected, choose the **Organization Role** mapper from the list and specify the details like the following:

![mapper](./docs/assets/mapper.png)

#### LDAP organization membership mapper

In **User federation**, open an LDAP provider with **Import users** enabled. On its **Mappers** tab, add a mapper of type `phasetwo-org-membership-ldap-mapper`.

- **LDAP attribute** is the LDAP user attribute that supplies the memberships. Each value in a multivalued attribute is matched to an existing Phase Two organization in the current realm. Use an attribute that only trusted directory administrators can write.
- **Match organization by** defaults to `name`. Choose `id` to use organization IDs, which stay stable when organizations are renamed. The mapper logs a warning for unknown values and skips them.
- **Organization roles** accepts an optional comma-separated list of existing role names to grant in each matched organization. Missing roles are skipped with a warning.
- **LDAP-managed organization IDs** accepts an optional comma-separated list of organization IDs. Leave it empty to preserve all existing memberships. When syncing an existing user, the mapper removes membership in each listed organization that does not match any value in the user's LDAP attribute. This includes manually granted memberships and their organization roles. Assign each listed organization to a single authoritative mapper for the same users.

With removal enabled, a complete, nonempty attribute containing only unknown values removes **all of that user's managed memberships**. Unknown values generate warnings but do not count as sync failures. A typo or an old name after a rename can therefore remove access. Use ID matching if organization names may change.

A missing or empty attribute preserves existing memberships. If Keycloak reports an incomplete LDAP range, the mapper grants memberships for the values it received and skips removals for that user during this sync.

The mapper applies during user import and LDAP user synchronization. Run **Synchronize all users** on the LDAP provider after adding the mapper to apply it to existing imported users. Create the organizations and any configured roles before syncing. The mapper reads LDAP and stores the resulting memberships in Keycloak.

### Authentication

#### Invitations

**General Invite Flow for a User**

Understanding Invitation flow is key to using Organizations effectively. When you create an invitation, it does not automatically send the user a notification. It creates an Invitation object, which is then associated with a user upon next login. In order to send an email, include the `send=true` value during Invitation creation (via API).

When the user next logs in, the `Invitation` required action (see below) will be added to their account if they have any outstanding Invitations. In order to complete the required action, they will be presented with a list of Invitations, and can accept or reject each one. Accepting adds them as a Member of the Organization with the default Role specified in the Invitation.

If you issue an invite via the Admin UI in the Keycloak console, you must include a `redirectUri` in order to ensure a link is include in the email that is sent to the user. Unless you have customized the email template to ensure there is a link, the email will only act as a notification but not tell them where to go. The `redirectUri` should be a URL that points to your application, which will allow the user to enter the registration flow.

**Configuration of Required Action**

For most use cases, set the `Invitation` required action to `Enabled` in _Authentication_->_Required Actions_. It does not need to be set as a default. It will automatically check on each login if the user has outstanding Invitations to Organizations, and enable itself.

![Install and enable Invitation Required Action](https://github.com/p2-inc/keycloak-orgs/assets/244253/c454cfaa-e50f-4a3c-94b4-87e9e85801d6)

There are some non-standard flows where the required action does not do this detection. For these cases, there is a custom Authenticator you can add to a copy of the standard browser flow. Add the `Invitation` authenticator as a "REQUIRED" execution following the "Username Password Form" as a child of the forms group. Both the Required Action and the Authenticator check to see if the authenticated user has outstanding Invitations to Organizations, and then adds the Required Action that they must complete to accept or reject their Invitations following a successful authentication.

Note that it is a default to require that an email address be _verified_, as it would present a security issue to allow anyone who uses an email address to register to join an organization without verifying that the user is the owner of that email address. Because of that, it is assumed that you are using invitations in conjunction with setting _Verify Email_ as a _default_ Required Action.

#### IdP Discovery

Organizations may optionally be given permission to manage their own IdP. The custom resources that allow this write a configuration in the IdP entities that is compatible with a 3rd party extension that allows for IdP discovery based on email domain configured for the Organization. It works by writing the `home.idp.discovery.orgs` value into the `config` map for the IdP. Information on further configuration is available at [sventorben/keycloak-home-idp-discovery](https://github.com/sventorben/keycloak-home-idp-discovery). However, please note that the internal discovery portion has been _forked_ from his version, and does not look up IdPs in the same way.

![mapper](./docs/assets/home-idp-discovery-config.png)

These are the configuration options for the "Home IdP Discovery" Authenticator. It will need to be placed in your flow as a replacement for a "Username form", or after another Authenticator/Form that sets the `ATTEMPTED_USERNAME` note.

##### `Set user in context`

> [!IMPORTANT]
> ** It is enabled by default only for backwards compatibility. Plan your migration now — see the warning below for how to do it safely.

When used with the UsernamePassword authenticator the submitted username or email resolves to a local user, this option puts that user into the authentication context. It defaults to `true` for backwards compatibility, but **it leaks account existence**: the form that follows branches on `context.getUser() != null`, so the rendered login page differs for a registered and an unregistered address — the username field is locked rather than editable, the passkey button is suppressed, and the offered identity providers are filtered. All of that is decided server-side and visible in `kcContext`, so an unauthenticated caller can enumerate accounts.

This is the same problem upstream fixed in [sventorben/keycloak-home-idp-discovery#251](https://github.com/sventorben/keycloak-home-idp-discovery/issues/251), reported again in [#285](https://github.com/sventorben/keycloak-home-idp-discovery/issues/285). Upstream dropped the behaviour outright, shipping it as a breaking change in [v22.1.0](https://github.com/sventorben/keycloak-home-idp-discovery/releases/tag/v22.1.0).

> [!CAUTION]
> **Leaving this on while a "Username Password Form" (`auth-username-password-form`) follows the authenticator is an account enumeration attack.** That form renders differently depending on whether the address exists — it locks the username field, hides the passkey button and filters the identity providers only for a registered account. The difference is server-rendered and served to anyone, so an attacker can test addresses with plain HTTP requests and learn which ones have accounts, with no credentials and no rate-limit signal.
>
> In that flow you should turn the option **off**: `auth-username-password-form` does not need a user in the context, so switching it off is safe and closes the leak.

> [!WARNING]
> Do not turn this off while "Home IdP Discovery" is followed by a **REQUIRED "Password Form"** (`auth-password-form`). That authenticator's `requiresUser()` is `true`, so with no user in the context Keycloak fails the flow with `UNKNOWN_USER` — breaking login for every user whose domain has no matching home IdP. In that topology "Home IdP Discovery" is standing in for Keycloak's "Username Form", which sets the user itself.
>
> Upstream no longer supports that topology at all, and closed the identical report as won't-fix in [#426](https://github.com/sventorben/keycloak-home-idp-discovery/issues/426): *"Using the password form only is no longer supported since version 22.1.0 of this extension. You need to use a username&password authenticator instead."*
>
> Before turning it off, either move the flow to a **"Username Password Form"** (`auth-username-password-form`), whose `requiresUser()` is `false`, or set the user in an earlier execution (for example the `Username Auth Note` authenticator).

#### Conditional Attributes

It may sometimes be desirable to execute an authenticaiton flow conditionally on the presence of an organization attribute. There is a conditional authenticator for this purpose. It allows you to select an attribute name and value to match, and specify if it should be applied to all of the user's organizations (where only one organization must contain the name/value match), or just the "active" one.

### Active Organization

It is possible to define an active organization and switch it. It's currently based on user's attribute and the active organization id, name, role or attribute can be mapped into tokens with a configurable mapper.  
For more information you can refer to [active-organization](./docs/active-organization.md).

### Global organization settings

In the `Organizations` tab it is possible to switch between two master configuration settings: "Create Admin User" and "Shared IDPs"

The `Create Admin User` setting controls the creation of the initial administrator when a new organization is created.  
The `Shared IDPs` will give a keycloak admin user the possibility to control the assignment of a Keycloak identity provider in the context of multiple organization. If turned `on`the same IDP can be shared between multiple organizations. If turned `off` a IDP can be assigned to one organization. Switching this setting from `on` to `off` will erase all the IDP settings the current organizations have.  
These configs are persisted in the realm config under the flags `_providerConfig.orgs.config.createAdminUser` and `_providerConfig.orgs.config.sharedIdps`

### Organizations shared IDPs

It is possible to share the same IDP between multiple organizations by switching `on` the `Shared IDPs` config.  
This offers the possibility to login using the same IDP to different organizations by using the [IdP Discovery](#idp-discovery) method.  
For a shared IdP if the `Post login flow` authentication flow is set to `post org broker login` the `Add User to Org` authenticator will add the new member to all organizations which contain the user email domain in their domains configuration list.

### SCIM (experimental)

Each organization can act as its own SCIM 2.0 service provider, exposing an endpoint at `/realms/{realm}/scim/v2/organizations/{orgId}/` that external IdPs (Okta, Azure AD, etc.) can call to provision and de-provision users into the organization. The feature is disabled by default at the realm level; once turned on, each organization is configured independently via the **SCIM** tab in the org detail UI or the `/realms/{realm}/orgs/{orgId}/scim` REST endpoint. Supports Keycloak token, external JWT, shared secret, and HTTP Basic authentication of the inbound SCIM traffic.

This capability is **experimental** — the configuration schema and surface may change before it stabilizes. For details, see [scim](./docs/scim.md).

## License

We’ve changed the license of our core extensions from the AGPL v3 to the [Elastic License v2](https://github.com/elastic/elasticsearch/blob/main/licenses/ELASTIC-LICENSE-2.0.txt).

- Our blog post on the subject https://phasetwo.io/blog/licensing-change/
- An attempt at a clarification https://github.com/p2-inc/keycloak-orgs/issues/81#issuecomment-1554683102

---

Portions of the [Home IdP Discovery](https://github.com/p2-inc/keycloak-orgs/tree/main/src/main/java/io/phasetwo/service/auth/idp) code are Copyright (c) 2021-2024 Sven-Torben Janus, and are licensed under the [MIT License](https://github.com/p2-inc/keycloak-orgs/blob/main/src/main/java/io/phasetwo/service/auth/idp/LICENSE.md).

All other documentation, source code and other files in this repository are Copyright 2025 Phase Two, Inc.

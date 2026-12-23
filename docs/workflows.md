# Workflows

[Keycloak Workflows](https://www.keycloak.org/docs/latest/server_admin/index.html#managing_workflows) automate administrative tasks. An event or a schedule starts a workflow for a user, conditions decide whether it applies, and steps act on the user, immediately or after a delay.

This extension adds events, conditions and steps for organizations, so that realm administrators can write workflows that start when membership or organization roles change, and that change them.

## Contents

- [Quick start](#quick-start)
- [Security](#security)
- [Referring to organizations and roles](#referring-to-organizations-and-roles)
- [Events](#events)
- [Conditions](#conditions)
- [Steps](#steps)
- [Recipes](#recipes)
- [Limits](#limits)
- [Operation](#operation)

## Quick start

Grant a role to every new member of any organization:

```yaml
name: Default role for new members
on: ext-org-member-added
steps:
  - uses: ext-org-grant-role
    with:
      role: basic-user
```

The role is granted in the organization that the user joined, and that organization must have a role with this name. To create the workflow, paste it in the **Workflows** section of the admin console, or send it to the admin API as a realm administrator:

```
curl --location 'https://{$fqdn}/auth/admin/realms/{{$realm}}/workflows' \
--header 'Content-Type: application/yaml' \
--header 'Authorization: Bearer {{$access_token}}' \
--data-binary @workflow.yaml
```

Write the IDs of events, conditions and steps exactly as they appear here, in lowercase with hyphens. Other spellings can work in some places and fail in others.

## Security

**Organization admins can create roles, edit attributes and rename their own organization.** Do not let any of these decide who gets access outside the organization. This workflow lets any organization admin give out a realm role:

```yaml
# UNSAFE: any organization admin can create and grant a role named "admin"
name: Unsafe example
on: ext-org-role-granted(admin)
steps:
  - uses: grant-role
    with: { role: realm-support }
```

When a step grants access outside the organization, name one trusted organization by its ID:

```yaml
name: Support staff
on: ext-org-role-granted(5f2c1b0e-6a1d-4c55-9a53-0d2f6f6a7a10/admin)
steps:
  - uses: grant-role
    with: { role: realm-support }
```

- Prefer IDs to names. If an organization is renamed or deleted, another one can take its name.
- **An ID is only safe while the organization exists.** Before you delete an organization, delete or change the workflows that name it. Anyone who can create organizations can choose the ID of a new one, including an ID that was used before. If the ID is not a UUID, for example `acme-prod`, an organization admin can also match it by renaming their organization to `acme-prod` once it is unused.
- Do not rely on an organization attribute that organization admins can edit, for example with `ext-org-event-attribute`.
- **Do not let users choose a username that starts with `org-admin-`.** The default admin of an organization is recognized only by its username, `org-admin-` and the organization ID. If an organization has no default admin, a user who takes that name starts no workflows and is skipped by steps and timed conditions in that organization, so their access there does not expire. Consider this if you allow self-registration, username changes, or usernames from an identity provider.

## Referring to organizations and roles

| Reference | Format | Examples |
|---|---|---|
| Organization | `*` for any organization, an ID, or a name | `*`, `acme` |
| Role | `role` or `*/role` in any organization, or `organization/role` | `admin`, `*/admin`, `acme/admin` |

- An ID is tried before a name, and a value in UUID format never matches a name.
- Names of roles are case-sensitive.
- A role reference is split at the first `/`. If the name of an organization contains `/`, use its ID. If the name of a role contains `/`, write `*/a/b` or `acme/a/b`.
- In an event or condition, write a closing parenthesis in a name as `\)`.

Durations use the same format as `after` in Keycloak, for example `30d`, `12h`, `15m` or `PT15M`.

## Events

Use these in `on`. The workflow runs for the user whose membership or role changed.

| ID | Starts when | Parameter |
|---|---|---|
| `ext-org-member-added` | A user becomes a member | Organization. Any if omitted |
| `ext-org-member-removed` | A user is removed | Organization. Any if omitted |
| `ext-org-role-granted` | A user is granted an organization role | Role. Any role in any organization if omitted |
| `ext-org-role-revoked` | A user loses an organization role | Role. Any role in any organization if omitted |

They start for every way of changing membership, including the admin UI and API, invitations, identity provider mappers, authenticators and SCIM. Removing a member who has roles starts `ext-org-role-revoked` for each role, then `ext-org-member-removed`. Adding a user who is already a member, or granting a role they already have, starts nothing.

These never start a workflow:

- Deleting a user, an organization or an organization role
- [Importing organizations](./import-export.md), unless `triggerWorkflows=true`
- Changes to service accounts, or to the default admin (`org-admin-...`) of an organization

If the parameter names an organization that does not exist, the event does not match. Keycloak does not check event parameters when a workflow is saved. A malformed one is logged as a warning when an event occurs.

### Filtering by attribute

`ext-org-event-attribute` narrows the events above to organizations with an attribute. Its parameter is `key`, for any value, or `key=value`, split at the first `=`. **Always combine it with an event, using `and`:**

```yaml
name: Welcome trial members
on: ext-org-member-added and ext-org-event-attribute(plan=trial)
steps:
  - uses: ext-org-grant-role
    with:
      role: trial-user
```

On its own, or after `or`, it does not filter. It then starts the workflow for all four events, including removals, in every organization with the attribute. Keycloak does not reject such a workflow when it is saved.

It cannot be used in `if`, because conditions are checked again before each delayed step, when the event is no longer available.

## Conditions

Use these in `if`. They look at the current state of the user, not at the event.

| ID | True when | Parameter |
|---|---|---|
| `ext-org-is-member` | The user is a member | Organization. Any if omitted |
| `ext-org-has-role` | The user has the role | Role. Required |
| `ext-org-member-for` | The user has been a member for at least this long | `organization=duration`, for example `*=30d` |
| `ext-org-role-held-for` | The user was granted the role at least this long ago | `role=duration`, for example `acme/trial-admin=14d` |

- A malformed parameter is rejected when the workflow is saved.
- If the parameter names an organization that does not exist, the workflow does not run, and Keycloak logs the problem. The condition is not treated as false, because `not ext-org-is-member(typo)` would then match every user.
- A role that does not exist in an existing organization is false.
- The timed conditions are split at the last `=`. They are never true for service accounts, for the default admin of the organization, or if the start time was not recorded, as can be the case for old data.

## Steps

| ID | Action |
|---|---|
| `ext-org-add-member` | Adds the user to an organization |
| `ext-org-remove-member` | Removes the user and their roles from an organization, and clears it as their active organization |
| `ext-org-grant-role` | Grants organization roles |
| `ext-org-revoke-role` | Revokes organization roles |
| `ext-org-set-member-attribute` | Sets an attribute on the membership of the user, replacing its values |

| Setting | Steps | Meaning |
|---|---|---|
| `organization` | All | An organization. `*` means every organization the user belongs to, and is only for `ext-org-remove-member`, `ext-org-revoke-role` and `ext-org-set-member-attribute` |
| `role` | `ext-org-grant-role`, `ext-org-revoke-role` | One role name, or a list. Required. Without an organization, because `organization` sets that |
| `add-member` | `ext-org-grant-role` | `true` to add the user to the organization first if needed. By default, users who are not members are skipped |
| `held-for` | `ext-org-remove-member`, `ext-org-revoke-role` | Only act on memberships or roles at least this old |
| `key` | `ext-org-set-member-attribute` | The name of the attribute. Required |
| `value` | `ext-org-set-member-attribute` | One value, or a list. Required. The order of values is not kept |

**Leaving out `organization`** means the organization of the event that started the workflow. That is only possible for steps that run immediately, before any step with `after`, in a workflow that starts on an event. Anywhere else, saving the workflow fails. The event is also lost if the step is retried, if the workflow restarts, or if someone activates the workflow manually. The step then logs a warning and does nothing.

If the organization or a role does not exist when a step runs, it logs a warning and continues with any remaining roles. Steps always skip service accounts and the default admin of the organization. They can start other workflows.

Steps do not create Keycloak admin events or user events. Changes made by workflows are therefore missing from the audit log, and from anything that listens to those events, such as webhooks.

## Recipes

### Onboard new members

```yaml
name: Onboard new members of acme
on: ext-org-member-added(acme)
steps:
  - uses: ext-org-grant-role
    with:
      role: [basic-user, reader]
  - uses: ext-org-set-member-attribute
    with:
      key: onboarding
      value: started
```

### Expire a role

Revoke `trial-admin` from everyone who has had it for 14 days, in any organization. The schedule checks once a day.

```yaml
name: Expire trial admins
schedule:
  after: 1d
  batch-size: 500
if: ext-org-role-held-for(trial-admin=14d)
steps:
  - uses: ext-org-revoke-role
    with:
      organization: "*"
      role: trial-admin
      held-for: 14d
```

Repeat the duration in `held-for`. The condition selects users who have at least one expired grant. `held-for` keeps their newer grants in other organizations.

A schedule is better than `ext-org-role-granted` with a delayed step. It also covers roles granted before the workflow existed, and handles each organization separately.

### Remove inactive users from all organizations

```yaml
name: Remove inactive users from organizations
on: user-authenticated
concurrency:
  restart-in-progress: "true"
steps:
  - uses: ext-org-remove-member
    after: 90d
    with:
      organization: "*"
```

Each login restarts the 90 days. Users who have not logged in since the workflow was created are not affected.

## Limits

- **Only the first organization in one operation.** One request or login starts a given workflow at most once per user. If a user joins several organizations at once, for example by accepting several invitations together, the workflow runs only for the first. The same applies to granting several matching roles at once, and to an import with `triggerWorkflows=true`.
- **One active run per user.** While a workflow is waiting to run a delayed step for a user, another event does not start a second run of it for that user, even for a different organization. Use a schedule for time limits that apply to each organization.
- **Delayed steps do not know the triggering organization.** Name it in the step.
- **Schedules can get stuck on users that never change.** A schedule selects up to `batch-size` users (100 by default) in no particular order. If the steps do not make the condition false, the same users can be selected every time and keep others from being processed. Make sure that the steps undo what the condition looks for, as in the example above.
- **Schedules skip some federated users.** They only select users who are stored in the Keycloak database.
- **Workflows can start each other forever.** For example, one workflow revokes a role when it is granted, and another grants it when it is revoked. Do not rely on Keycloak to stop such a loop. Check that the steps of one workflow do not undo those of another.
- **No events on deletion.** Deleting an organization or an organization role does not start workflows for the users who were in it.

## Operation

- Keycloak checks for due delayed steps every 12 hours by default, so a step can run up to 12 hours late. To check more often, start Keycloak with, for example, `--spi-events-listener--workflow-event-listener--step-runner-task-interval=1h`. This does not affect `schedule`, which has its own interval.
- A step that fails with an unexpected error, such as a lost database connection, is retried at each of these checks until it succeeds.
- At startup, Keycloak can log warnings that the `ext-org-` providers implement an internal SPI (`KC-SERVICES0047`). This is expected.
- Workflows are a Keycloak feature that is enabled by default. If it is disabled, these events, conditions and steps are not available.

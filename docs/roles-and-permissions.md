<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

# Roles and permissions in the community edition

This document is for whoever runs the community edition. It says which role an account needs to
reach the worklist, what each role allows, and how a refused call is answered.

**Before you update:** from this version on, an account reaches the worklist only with one of the
roles below. Before, membership in a scope was enough; it no longer is. An account that holds none
of the roles -- however many scopes it is a member of -- is answered as if the worklist had no
scope for it. Give your accounts their roles before the update.

## 1. How a call is decided

Every verb call into a scope, and every call of the administration surface under
`/api/{scope}/admin`, passes through exactly one declared door of the service, and each door
declares exactly one permission. The platform's permission check decides the call before the door
opens, against the facts of the call:

- the **subject**, taken from the token's `sub` claim;
- the **roles**, the realm roles of the token (`realm_access.roles`);
- the **permissions** those roles grant through the fixed mapping below;
- the **scopes** the account may address: every shared scope the platform's scope view shows this
  account in this tenant.

The call passes when it holds the permission its door declares and the scope it names is one it may
address. Only the form of a request -- the grammar of an address, for instance -- is checked
earlier, because it discloses nothing about a scope. The permission is checked before the object
rules -- a locked scope, a stale conflict token, the state of an item, an iteration or a
milestone -- which the service decides afterwards. The service itself checks no role, and it no
longer derives a write right from the membership in a scope: the roles count only through the
permissions they grant.

Every answer about an object names under `next` the calls open on it. It offers only calls whose
permission the caller holds, and a writing call only where the scope is not locked.

The service's declaration (`GET /api/declaration`), `GET /api/whoami` and the handshake of the
assistant surface, which name no scope, need a valid token and no permission.

## 2. The permissions of the service

| Permission | Verbs |
|---|---|
| `worklist.view.read` | `read`, `query`, `validate`, on every view; `read` of a membership; `history` of a control field of an item, whose fields are read under the read permission of the item |
| `worklist.item.create` | `create` of an item |
| `worklist.item.update` | `update` of an item, `relate`, `unrelate`, `book`; the transitions of an item `submit`, `start`, `return` and `close`, and `addendum` |
| `worklist.item.withdraw` | `discard` of a draft |
| `worklist.item.tag` | `tag_attach`, `tag_detach` |
| `worklist.plan.create` | `create` of an iteration or a milestone |
| `worklist.plan.update` | `update` of an iteration, a milestone or a membership; `plan`, `unplan`, `advance` |
| `worklist.plan.close` | `close` of an iteration or a milestone |
| `worklist.vocabulary.manage` | the administration surface of a scope's vocabulary, REST under `/api/{scope}/admin`: reading and keeping its statuses, usages, relation types, workstreams and settings, and reading its item types |
| `worklist.schema.manage` | `type_declare`, `define` and `activate` at the collection of the item view: declaring an item type, writing a version of its schema and putting it in force (`activate` by a person alone) |

The transitions of an item have no permission of their own yet. Until the platform's catalogue gives
each one its own, `discard`, which deletes a draft, needs `worklist.item.withdraw`, and `submit`,
`start`, `return`, `close` of an item and `addendum` need `worklist.item.update`, as `update` of an
item does. `close` of an iteration or a milestone needs `worklist.plan.close`. A verb an address
does not carry, or one the service has not built, is refused behind `worklist.view.read`, like
every refusal about a scope.

`worklist.vocabulary.manage` is no verb: it guards every call of the administration surface, its
reads included. It addresses a scope, and of the roles below the `owner` alone holds it; neither
`administration` nor any role in a scope carries it.

`worklist.item.claim` and `worklist.item.accept` are granted by roles below, but required by no
call today.

The verbs are the same on both caller surfaces: on the assistant surface they are the tools
`worklist_read`, `worklist_query`, and so on. Listing the tags of a scope is not a verb of this service: it is a permission of the
platform, not of the worklist.

## 3. The roles

| Role | Permissions | Purpose |
|---|---|---|
| `owner` | `worklist.view.read`, `worklist.item.create`, `worklist.item.update`, `worklist.item.withdraw`, `worklist.item.claim`, `worklist.item.accept`, `worklist.item.tag`, `worklist.plan.create`, `worklist.plan.update`, `worklist.plan.close`, `worklist.vocabulary.manage`, `worklist.schema.manage` | Owns the tenant, and keeps the vocabulary of its scopes and the schemas of their item types. |
| `worklist-reader` | `worklist.view.read` | Reads items, iterations, milestones and workstreams. |
| `worklist-item-author` | `worklist.item.create`, `worklist.item.update`, `worklist.item.tag` | Files and maintains items: notes, findings, features. |
| `worklist-planner` | `worklist.item.update`, `worklist.item.withdraw`, `worklist.item.claim`, `worklist.item.accept`, `worklist.plan.create`, `worklist.plan.update`, `worklist.plan.close` | Sorts, plans and closes. |

An account's permissions are the union of what its roles grant. `worklist-item-author` and
`worklist-planner` on their own do not read: give `worklist-reader` with them, as a rule.

Every other role grants nothing in the worklist -- explicitly also `administration`, `admin`,
`member` and the roles of the other services. A token that carries only such roles reaches no
permission of this service.

## 4. Granting the roles

The roles are realm roles of the identity provider: in Keycloak, roles of the tenant's realm. They
reach the service through the token's `realm_access.roles` claim, and nothing else is read. An
account without one of the roles above does not reach the worklist, even where it is a member of
the scopes. Before this version, membership alone was enough.

The roles have to arrive in the token of the client an assistant connects with, not only on the
account. Check the scope mapping of that client: a client that does not map the realm roles into
its tokens delivers a token without them, and the account behind it is refused although it holds
the roles.

## 5. Refusals

A refusal of the permission check is answered with one of the service's own codes, in the same
envelope as every other refusal. The status is the HTTP status on the generic surface (REST); on
the assistant surface (MCP) the same code arrives in a refused tool result.

| Code | Status | Meaning |
|---|---|---|
| `NOT_FOUND` | 404 | The scope is not one the account may address; or the account holds no permission of this service; or it may address no scope at all; or no facts could be established for the call. The answer is byte for byte the one for a scope that does not exist, so that a refusal never confirms that a scope exists. A private scope is in no account's set and is answered the same way. |
| `SCOPE_READ_ONLY` | 403 | The account holds only read permissions of this service, and the call needs another. |
| `ROLE_INSUFFICIENT` | 403 | Every other case: the account holds some permission of this service, but not the one the call needs. Where the call names an object the account may read, the refusal carries under `next` the calls open to it on that object. `activate` by a caller whose token does not name a human identity (claim `identity_kind`) is refused with this code too, even where it holds `worklist.schema.manage`. So is a listing of items by a control field the read filter does not let the caller list by, with a message of its own that names the field by its path under `data.offenders`; the community read filter lets every field be listed by. So is a write of a control field whose value the read filter withholds from the caller, with a message of its own that names the field by its path under `data.offenders`, or `fields.values` alone for a draft value under a name no field declares, and nothing of the value; neither of these two carries `next`. The community read filter withholds nothing. |
| `SCOPE_LOCKED` | 409 | A write into a locked scope. Decided after the permission: only a caller that holds the permission is told the scope is locked, and the same caller gets through once the lock is lifted. |

A call without a valid token -- none, an expired one, one of another issuer or for another
audience -- is refused with 401 before any of this. A token that is valid but names no subject
yields no facts, and is answered `NOT_FOUND` as above.

The service logs a refusal by its code, never by who was refused.

## 6. Known limits of the community edition

These are limits of the community edition, by design:

- **No roles per scope.** A role applies tenant-wide, in every shared scope the account sees. An
  account that may write in one shared scope may write in every shared scope it sees.
- **No roles of the tenant's own, no groups.** Only the fixed system roles above exist; the mapping
  is code, not configuration.
- **The private scope stands outside the role model.** The worklist keeps nothing in a private
  scope, and no role, `owner` included, reaches one over the caller surface.
- **No filter per tool or agent.** A token carries all the roles of its account that its client
  maps, so an assistant connected through that client can do everything the account can.
- **No rights per field.** Whoever holds `worklist.item.update` may change every field of an item.
  Whoever may read an item -- `worklist.view.read` -- reads all its control fields and their
  history with it; the community edition knows no protection class that would keep a field from a
  reader.

The enterprise edition carries roles per scope through groups.

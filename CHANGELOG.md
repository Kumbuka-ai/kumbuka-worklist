<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Changelog

## Unreleased

### Changes on the wire

- **A reader's refusal carries no offenders.** `SCOPE_READ_ONLY` answers with
  `attempted` alone in `data`; it named the argument `scope` under `offenders`.
- **A POST an object does not carry is `VERB_NOT_CARRIED`.** A colon verb no
  route declares at an object (`POST /api/<scope>/<view>/<n>:<verb>`), and a
  POST on an object without a verb, answer `VERB_NOT_CARRIED` 405 with `Allow`
  and the verbs carried at an object under `data.accepts`; they answered
  `ADDRESS_TRUNCATED` 405. A verb of an object sent to a collection still
  answers `ADDRESS_TRUNCATED`.
- **A path below an object without members is `NOT_FOUND`.** `GET
  /api/<scope>/<view>/<n>/<anything>` under any view but `iteration` answers
  `NOT_FOUND` 404 without `data`, as an absent object does; it answered
  `ADDRESS_MALFORMED` 400.
- **The paging's form before the scope.** On `query`, a page size that is no
  number and a cursor of no form the service writes answer
  `PAGE_SIZE_REJECTED` and `CURSOR_MALFORMED` on every scope, a scope the
  caller cannot see included; there they answered `NOT_FOUND`.
- **An MCP write without its token is `CONFLICT_TOKEN_MISSING`.** A tool call
  that leaves `conflict_token` out answers `CONFLICT_TOKEN_MISSING`, as REST
  answers a write without `If-Match`; it answered `ARGUMENT_MISSING`.
- **An undeclared argument first.** A query parameter a REST call does not
  declare is `ARGUMENT_UNKNOWN` 400 with the arguments the verb declares under
  `data.accepts`, on every route of the verbs; only `query` refused one before,
  every other route dropped it. A member of `fields` that the view does not declare is
  refused before a missing conflict token.
- **An MCP request that is no JSON gets the JSON-RPC parse error.** `POST
  /mcp` with a body that is no JSON answers the error -32700 under an `id` of
  `null`; the framework answered a bare 400.
- **An idempotency key belongs to its caller.** Two callers who send the same
  `Idempotency-Key` (or `idempotency_key`) in one scope no longer collide: the
  second call creates its own object, where it was refused
  `IDEMPOTENCY_KEY_REUSED`.

### Deployment

- **The migrator is checked.** V36 refuses to migrate under a role carrying
  `SUPERUSER` or `BYPASSRLS`. A deployment migrates as a role created with
  `CREATEROLE` and neither attribute; the default of
  `WORKLIST_MIGRATOR_USERNAME` for development, `postgres`, is such a
  superuser and is refused.
- **V37** adds `caller_digest` to `worklist.idempotency_key` and makes a key
  unique per tenant, scope, caller and key. Additive: every earlier row
  satisfies the new constraint, and an image before it writes as before.

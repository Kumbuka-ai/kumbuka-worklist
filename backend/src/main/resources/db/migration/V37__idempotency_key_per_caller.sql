-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V37: an idempotency key belongs to the caller that sent it (C10.4).
--
-- V25 kept one ledger row per key and scope, so two callers who chose the same
-- key collided: the second was refused as IDEMPOTENCY_KEY_REUSED for a call it
-- never made. The contract makes the key the caller's -- two callers never
-- collide on one key -- so the ledger now records whose key a row is.
--
-- WHAT A ROW HOLDS
--
-- `caller_digest`: the SHA-256 of the calling subject as the service derived it
-- from the token, in hexadecimal. A digest and not the subject, so that the
-- ledger still names nobody: it tells two callers apart and says nothing about
-- either. Nullable, because the rows of V25 were written without it and an
-- image before this one writes without it.
--
-- THE UNIQUENESS
--
-- One row per tenant, scope, caller and key, where V25 held one per tenant,
-- scope and key. NULLS NOT DISTINCT, so that the rows an image before this one
-- writes, which carry no caller, are as unique per key as V25 made them. Every
-- row V25 admitted satisfies the new constraint, so the change only widens
-- what the table admits and narrows nothing: the previous image meets the
-- schema after it and writes as before (additive, N-1 compatible).
-- ===========================================================================

ALTER TABLE worklist.idempotency_key ADD COLUMN caller_digest TEXT;

ALTER TABLE worklist.idempotency_key
    ADD CONSTRAINT uq_idempotency_key_per_caller
        UNIQUE NULLS NOT DISTINCT (tenant_id, scope_id, caller_digest, idempotency_key);

ALTER TABLE worklist.idempotency_key DROP CONSTRAINT uq_idempotency_key_once;

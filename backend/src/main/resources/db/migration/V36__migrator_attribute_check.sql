-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V36: the chain refuses a migrator that row-level security does not bind
-- (ADR-0005 C5).
--
-- The migrator owns every relation of the schema worklist (V2), and FORCE ROW
-- LEVEL SECURITY binds an owner only where the owner is neither a superuser
-- nor a role carrying BYPASSRLS. A migrator carrying either would own tables
-- whose policies do not bind their owner, and its own DML in a migration
-- would cross the tenant boundary without a sound. V2 checks the runtime role
-- for the same two attributes; this checks the role the chain runs as.
--
-- It verifies and refuses, never repairs: a migration that dropped the
-- attribute would need the very privilege it is meant to refuse, and a chain
-- that quietly adjusted its own installer would hide which role a deployment
-- actually migrates under.
--
-- ADDITIVE. It creates nothing and changes nothing; on a database whose
-- migrator is sound it is a no-op, and an image before it starts against the
-- schema after it unchanged.
-- ===========================================================================

DO $do$
DECLARE
    is_super   boolean;
    is_bypass  boolean;
BEGIN
    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass
      FROM pg_catalog.pg_roles
     WHERE rolname = current_user;

    IF is_super OR is_bypass THEN
        RAISE EXCEPTION
            'the migrating role % carries superuser=% bypassrls=%: either one exempts '
            'the owner of the schema worklist from its row-level-security policies, '
            'and this chain will not run under it. Migrate as a role created with '
            'CREATEROLE and without SUPERUSER and BYPASSRLS.',
            current_user, is_super::text, is_bypass::text;
    END IF;
END
$do$;

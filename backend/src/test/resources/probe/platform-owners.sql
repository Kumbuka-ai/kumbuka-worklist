-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- database.before, after the platform chain: the owner sweep a deployment
-- runs over the platform's schemas. The chain is run here by the superuser of
-- the database, and a table or view a superuser owns is read past FORCE ROW
-- LEVEL SECURITY without a sound. A deployment hands the platform's tables and
-- views to the platform's runtime role, kumbuka, which V25 of the chain
-- creates; this file does that and nothing else. Functions keep the owner the
-- chain gave them, since V24 makes that ownership the mechanism of the alias
-- lookup. The schema worklist does not exist yet: its owner is this service's
-- migrator.
DO $$
DECLARE
    relation record;
BEGIN
    FOR relation IN
        SELECT n.nspname AS schema_name, c.relname AS relation_name, c.relkind AS kind
          FROM pg_catalog.pg_class c
          JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname IN ('platform', 'public')
           AND c.relkind IN ('r', 'v')
    LOOP
        EXECUTE format('ALTER %s %I.%I OWNER TO kumbuka',
                       CASE relation.kind WHEN 'v' THEN 'VIEW' ELSE 'TABLE' END,
                       relation.schema_name, relation.relation_name);
    END LOOP;
END
$$;

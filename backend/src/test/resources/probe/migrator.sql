-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The last file of database.before: the migrator of the schema worklist, as a
-- deployment provisions it before the image starts.
--
-- CREATEROLE and nothing beyond it: configuring the runtime role is the one
-- privileged act the migration line performs (V2), and a migrator carrying
-- SUPERUSER or BYPASSRLS would own relations no policy binds. CREATE on the
-- database lets Flyway create the schema worklist, which the migrator owns.
--
-- V21 of the platform chain creates kumbuka_worklist before this service
-- migrates, so V2 finds a role it did not create; it then configures the role
-- only where the migrator administers it, and refuses otherwise with the
-- remedy this file applies. Idempotent: roles are cluster-wide, and every
-- database of a run lays the fixture down again.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'kumbuka_worklist_migrator') THEN
        CREATE ROLE kumbuka_worklist_migrator LOGIN CREATEROLE NOSUPERUSER NOBYPASSRLS
            PASSWORD 'probe-only-worklist-migrator';
    END IF;
END
$$;

GRANT CREATE ON DATABASE "{database.name}" TO kumbuka_worklist_migrator;
GRANT kumbuka_worklist TO kumbuka_worklist_migrator WITH ADMIN OPTION;

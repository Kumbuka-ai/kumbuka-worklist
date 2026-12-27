-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V8 of the store line: the act kind import and the path import.
--
-- The move of an existing stock of the previous line into this store is to
-- write the acts that carry it: an act import on every item it copies, and
-- one on every item type. These acts are reserved for the copy script of the
-- cut-over. The service writes the kind and the path of an act from its
-- enumerations, and none of them names import (held by
-- architecture.ImportActLiteralTest, together with the absence of the
-- literal from the main sources).
--
-- Two properties of such an act are conventions the copy script keeps, not
-- guarantees of this migration: that its permission stays empty (no call
-- was checked), and that an act import on an item type names version 1 of
-- its schema. No check below demands an empty permission, and
-- ck_item_type_act_version demands only that the version is named, not
-- which. The authentication level stays empty on the path import because
-- the checks of the level admit one on the path console alone.
--
-- The four checks below are replaced by the same checks with 'import' added,
-- and nothing else changes: no column, no grant, no policy, no row, neither
-- ck_item_type_act_version (an act import on an item type names its version,
-- as define does) nor ck_item_act_authentication_level and
-- ck_item_type_act_authentication_level (an empty level passes them on every
-- path). Every row written before V8 satisfies the wider checks.
--
-- The line stands in no deployed image yet; from its first deployment on,
-- its migrations are additive.
-- ===========================================================================

ALTER TABLE worklist.item_act
    DROP CONSTRAINT ck_item_act_kind,
    ADD CONSTRAINT ck_item_act_kind
        CHECK (kind IN ('submit', 'intake', 'update', 'retype', 'import')),
    DROP CONSTRAINT ck_item_act_path,
    ADD CONSTRAINT ck_item_act_path
        CHECK (path IN ('interface', 'console', 'import'));

ALTER TABLE worklist.item_type_act
    DROP CONSTRAINT ck_item_type_act_kind,
    ADD CONSTRAINT ck_item_type_act_kind
        CHECK (kind IN ('declare', 'define', 'activate', 'import')),
    DROP CONSTRAINT ck_item_type_act_path,
    ADD CONSTRAINT ck_item_type_act_path
        CHECK (path IN ('interface', 'console', 'import'));

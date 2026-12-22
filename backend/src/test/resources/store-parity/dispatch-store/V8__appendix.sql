-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V8 of the store line: the appendices of a task.
--
-- An appendix is a titled text the commissioner or the holder of a task
-- appends to it while the work runs: a record, a measurement, an interim
-- result (REA-0010 D46, data model A.6 "Appendix"). A task carries any number
-- of them, in the order of an ordinal per task that starts at 1 and rises
-- strictly, bounded by nothing but the range of its type. An appendix is
-- never changed and never deleted; a correction is a new appendix. Its time
-- and its author are those of its anchor act, the act appendix_attach, and
-- are not repeated here (data model M8).
--
-- ADDITIVE ONLY, as every migration of this line from V6 on: one new table,
-- and one check of act widened by a new kind, which every row the store holds
-- satisfies. No drop of a column or a table, no rename, no narrowing
-- constraint, no trigger, and nothing of V1 to V7 changed. N-1 compatible as
-- held by the author: the image before this one names neither the table nor
-- the kind in a statement, so it writes the rows it wrote before, and they
-- satisfy the widened check as they did the old one. The copy of the stock of
-- step 4 writes no appendix.
--
-- 1. ck_act_kind takes the kind appendix_attach, as the line takes a new kind
--    of act: the check is dropped and added again under its name with the
--    kinds of V1 in their order and the new one last, and validated once
--    against every act. ck_act_object needs no change: an appendix_attach is
--    on a task, which its ELSE branch already demands.
--
-- 2. appendix follows the rules of V1 to V5 for every table: tenant_id and
--    scope_id and UNIQUE (tenant_id, scope_id, id); every foreign key carries
--    the tenant and the scope and none deletes or updates along; ENABLE and
--    FORCE ROW LEVEL SECURITY with one policy appendix_tenant_isolation; the
--    privileges of kumbuka_dispatch written out, SELECT and INSERT, never
--    UPDATE, DELETE, TRUNCATE, REFERENCES or TRIGGER; no trigger, no JSON.
--    The ordinal is unique per task, and that key is also the index a page
--    of the appendices of one task walks; one appendix per act.
--
-- What the store does not check, and the service does: that act_id names an
-- act of the kind appendix_attach on the same task, and that the ordinal is
-- the next one of the task, which the service determines under the lock of
-- the task's row. The unique key per task makes a second insert of the same
-- ordinal fail rather than pass.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. The kind of the act that appends an appendix.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.act
    DROP CONSTRAINT ck_act_kind;

ALTER TABLE dispatch.act
    ADD CONSTRAINT ck_act_kind CHECK (kind IN (
        'start', 'send', 'recall', 'claim', 'renew', 'release', 'defer', 'ask', 'answer',
        'hold', 'resume', 'deliver', 'rework', 'accept', 'reject', 'fail', 'withdraw',
        'conclude', 'annotate', 'tag', 'untag', 'refer', 'unrefer', 'relate', 'unrelate',
        'import', 'appendix_attach'));

-- ---------------------------------------------------------------------------
-- 2. appendix
-- ---------------------------------------------------------------------------
CREATE TABLE dispatch.appendix (
    id          BIGINT  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   UUID    NOT NULL,
    scope_id    UUID    NOT NULL,

    task_id     BIGINT  NOT NULL,
    act_id      BIGINT  NOT NULL,
    ordinal     BIGINT  NOT NULL,
    title       TEXT    NOT NULL,
    media_type  TEXT    NOT NULL,
    body        TEXT    NOT NULL,

    CONSTRAINT uq_appendix_tenant_scope_id UNIQUE (tenant_id, scope_id, id),
    -- One appendix per ordinal of a task, and the order a page of them walks.
    CONSTRAINT uq_appendix_task_ordinal UNIQUE (tenant_id, scope_id, task_id, ordinal),
    -- One appendix per act appendix_attach.
    CONSTRAINT uq_appendix_act UNIQUE (tenant_id, scope_id, act_id),
    CONSTRAINT ck_appendix_ordinal CHECK (ordinal >= 1),
    CONSTRAINT ck_appendix_title CHECK (char_length(title) BETWEEN 1 AND 200),
    CONSTRAINT ck_appendix_body CHECK (char_length(body) >= 1),
    CONSTRAINT fk_appendix_task
        FOREIGN KEY (tenant_id, scope_id, task_id)
        REFERENCES dispatch.task (tenant_id, scope_id, id),
    CONSTRAINT fk_appendix_act
        FOREIGN KEY (tenant_id, scope_id, act_id)
        REFERENCES dispatch.act (tenant_id, scope_id, id)
);

ALTER TABLE dispatch.appendix ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispatch.appendix FORCE  ROW LEVEL SECURITY;
CREATE POLICY appendix_tenant_isolation ON dispatch.appendix
    USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

GRANT SELECT, INSERT ON dispatch.appendix TO kumbuka_dispatch;

COMMENT ON TABLE dispatch.appendix IS
    'An appendix of a task: a titled text its commissioner or its holder appended, anchored to its act appendix_attach.';

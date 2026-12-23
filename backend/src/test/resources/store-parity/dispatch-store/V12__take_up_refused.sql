-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V12 of the store line: the act that records a refused take-up.
--
-- A claim the part that admits a take-up hides or refuses is answered as
-- refused and recorded by an act of its own on the task, take_up_refused,
-- with the caller, the subject it acts for and the reason the part gave
-- (REA-0029 D12 (2)). The act changes neither the state nor the holder nor
-- the conflict token of the task: it leads the task to the state it stands
-- in, and the service leaves it out of the token, as it leaves out tag, untag
-- and appendix_attach. The community build admits every take-up and never
-- writes the act.
--
-- MEASURED BEFORE: no column of the line carries the reason. The content
-- table holds the texts a caller wrote, under kinds its check names, with no
-- bound on their length and readable through the reads of a task; the reason
-- is the part's, at most 500 characters, and is answered to no caller. So the
-- reason gets a column of its own on act, beside the payload columns of the
-- other kinds (hold_reason, not_before, human_required, answer_outcome).
--
-- ADDITIVE ONLY, as every migration of this line from V6 on, and in the form
-- V8 took a kind of act: one check widened by a new kind, which every row the
-- store holds satisfies, one nullable column and two checks on it, which every
-- row satisfies with the column empty. No drop of a column or a table, no
-- rename, no narrowing constraint, no trigger, no grant, and nothing of V1 to
-- V11 changed. N-1 compatible as held by the author: the image before this
-- one names neither the column nor the kind in a statement, so it writes the
-- rows it wrote before, and they satisfy the new checks as they did the old
-- ones.
--
-- 1. ck_act_kind takes the kind take_up_refused: the check is dropped and
--    added again under its name with the kinds of V8 in their order and the
--    new one last, and validated once against every act. ck_act_object needs
--    no change: a take_up_refused is on a task, which its ELSE branch already
--    demands.
--
-- 2. act.refusal_reason, a nullable text of 1 to 500 characters, carried by
--    an act take_up_refused and by no act of another kind. The runtime role
--    inserts it with the act, under the INSERT it holds on the table, and
--    never changes it: it holds no UPDATE on act.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. The kind of the act that records a refused take-up.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.act
    DROP CONSTRAINT ck_act_kind;

ALTER TABLE dispatch.act
    ADD CONSTRAINT ck_act_kind CHECK (kind IN (
        'start', 'send', 'recall', 'claim', 'renew', 'release', 'defer', 'ask', 'answer',
        'hold', 'resume', 'deliver', 'rework', 'accept', 'reject', 'fail', 'withdraw',
        'conclude', 'annotate', 'tag', 'untag', 'refer', 'unrefer', 'relate', 'unrelate',
        'import', 'appendix_attach', 'take_up_refused'));

-- ---------------------------------------------------------------------------
-- 2. The reason of a refused take-up.
-- ---------------------------------------------------------------------------
ALTER TABLE dispatch.act
    ADD COLUMN refusal_reason TEXT,
    ADD CONSTRAINT ck_act_refusal_reason
        CHECK (refusal_reason IS NULL OR char_length(refusal_reason) BETWEEN 1 AND 500),
    ADD CONSTRAINT ck_act_refusal_reason_kind
        CHECK ((kind = 'take_up_refused') = (refusal_reason IS NOT NULL));

COMMENT ON COLUMN dispatch.act.refusal_reason IS
    'Why the part that admits a take-up hid or refused it, on an act take_up_refused alone; answered to no caller.';

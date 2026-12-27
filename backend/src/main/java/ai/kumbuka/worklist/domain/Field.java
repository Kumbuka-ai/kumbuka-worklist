/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static ai.kumbuka.worklist.domain.Addressed.ITEM;
import static ai.kumbuka.worklist.domain.Addressed.ITERATION;
import static ai.kumbuka.worklist.domain.Addressed.MEMBERSHIP;
import static ai.kumbuka.worklist.domain.Addressed.MILESTONE;
import static ai.kumbuka.worklist.domain.Addressed.SETTING;

/**
 * Every field of every object this service holds, under the one name it has.
 *
 * <h2>What this exists to prevent</h2>
 *
 * The predecessor service names a field twice: its write verbs take
 * lower-case parameters ({@code title}, {@code status}) while its read
 * answers carry capitalised column names ({@code Titel}, {@code Status}).
 * Read-modify-write is therefore a trap by construction — a caller that
 * fetches a row, changes one value and sends the object back has sent a map
 * of names the write path does not recognise.
 *
 * <p>That is not the interesting half. The interesting half is what happened
 * next: the write path DISCARDED the unrecognised names silently and wrote
 * the row anyway. So the caller got a success, every field kept its old
 * value, and the row came back carrying a fresh modification date and a
 * rotated conflict token. A false change trail and a false conflict signal,
 * from a call that changed nothing and was told it had.
 *
 * <p>Both halves are answered here rather than in a convention. There is one
 * name per field, this enum is where it is defined, and both directions read
 * it. An argument that is not in this enum is a {@link
 * WorklistException.Reason#UNKNOWN_FIELD} that NAMES the argument — unless the
 * object USED to carry it, which is a third answer and lives in {@link
 * #RETRACTED}.
 *
 * <h2>One catalogue for five kinds of object, keyed by what is addressed</h2>
 *
 * The planning layer could have had a second enum of its own, and that would
 * have been a second convention: two places to decide what a canonical name
 * is, two resolvers, two refusal messages, and eventually two answers to
 * whether the comparison is case-sensitive. Instead a field declares WHICH
 * objects carry it, as {@link Addressed} values, and the resolver is told
 * what is being addressed.
 *
 * <p>That is what keeps {@code motto} from being a field an item can be
 * created with. Without the address, the name would resolve, the value would
 * reach a switch with no case for it, and the caller would get an internal
 * error where a typed refusal belongs.
 *
 * <p>A handful of names appear on more than one object and mean the same
 * thing on each — {@code id}, {@code scope}, {@code title}. One name that
 * does NOT is the membership's status: it travels as
 * {@link #MEMBERSHIP_STATUS} rather than {@code status}, because "done in
 * this iteration" and "finished" are different assertions and a shared
 * spelling is how they get confused in a call.
 *
 * <h2>Why a declared value travels as its identity</h2>
 *
 * {@link #STATUS} carries the id of a declared status and not its display
 * name, and the entries of {@link #RELATIONS} carry the id of a declared
 * relation type. That follows from the rule that a declared value has an
 * identity separate from its name: the name is what a reader sees and may be
 * changed at will, so a caller writing one would be writing something that is
 * allowed to move under it.
 *
 * <p>{@link #SELECTOR} is the one declared thing that travels as its token,
 * and it is not an inconsistency: a selector token IS half of an address,
 * immutable by construction and already written into commit messages and
 * documents everywhere. There is nothing for it to move under.
 *
 * <h2>Why read-only fields are not simply rejected</h2>
 *
 * A read answer carries {@link #ID}, {@link #CREATED_AT} and the rest, and a
 * caller that sends the whole answer back is doing the obvious thing. If
 * every read-only field in that map were a refusal, the canonical naming
 * would have bought nothing: the round trip would still be a trap, just a
 * loud one.
 *
 * <p>So a read-only field carrying the value it already has is accepted and
 * changes nothing, and a read-only field carrying a DIFFERENT value is
 * refused as {@link WorklistException.Reason#FIELD_NOT_SETTABLE}. The
 * distinction is exactly the one that matters: echoing state back is fine,
 * trying to set it is not, and neither is ever silent.
 */
public enum Field {

    // --- carried by everything -------------------------------------------

    /**
     * The row's identity, from the insert onward. Never set by a caller.
     *
     * <p>Carried by the primary objects only (ADR-0042): a membership is named
     * by its iteration and item, the settings by their scope, and neither has
     * an identity of its own to show.
     */
    ID("id", Set.of(ITEM, MILESTONE, ITERATION), Set.of()),

    /** The tenancy unit the row belongs to. Fixed when the row is created. */
    SCOPE("scope", Set.of(ITEM, MILESTONE, ITERATION, MEMBERSHIP, SETTING), Set.of()),

    /** Set once, at the insert. */
    CREATED_AT("created_at",
        Set.of(ITEM, MILESTONE, ITERATION, MEMBERSHIP, SETTING), Set.of()),

    /**
     * Opaque, from the moment of reading. A write carries the token it read
     * and is refused if the object has moved on since.
     *
     * <p>It is a field rather than a parameter beside the fields because that
     * is what makes the round trip work: the map a caller read already
     * carries it, so sending the map back is sending the token back.
     *
     * <p>On a {@link Addressed#MEMBERSHIP} this is the ITERATION'S token, not
     * one of the membership's own. The membership is addressed at its own
     * address and belongs to the iteration's aggregate; a token of its own
     * would mean a reorder of twelve memberships presented twelve tokens.
     */
    CONFLICT_TOKEN("conflict_token",
        Set.of(ITEM, MILESTONE, ITERATION, MEMBERSHIP, SETTING), Set.of()),

    /**
     * Moved by an effective change and by nothing else, on everything but the
     * item.
     *
     * <p>The item carries {@link #CHANGED_AT} instead, as the target schema
     * names it. The inconsistency is known and is not levelled here: a
     * uniform name would mean rewriting a column of {@code V4__items.sql}, and
     * what it
     * would buy is tidiness.
     */
    UPDATED_AT("updated_at",
        Set.of(MILESTONE, ITERATION, MEMBERSHIP, SETTING), Set.of()),

    // --- the item's address ----------------------------------------------

    /**
     * The declared head of the address, as its token — {@code FEAT}, not a
     * uuid. Set by acceptance into an address space, never by an update.
     */
    SELECTOR("selector", Set.of(ITEM), Set.of()),

    /**
     * The number allocated within an address space.
     *
     * <p>On an item it is allocated by acceptance; on a milestone and an
     * iteration it is allocated by creation, from the scope's own high-water
     * mark. Never given by a caller on any of the three: a number a caller
     * could choose is a number that can be handed out twice.
     */
    NUMBER("number", Set.of(ITEM, MILESTONE, ITERATION), Set.of()),

    // --- what a caller characterises -------------------------------------

    /** One line, the object's handle in every listing. */
    TITLE("title",
        Set.of(ITEM, MILESTONE, ITERATION),
        Set.of(ITEM, MILESTONE, ITERATION)),

    /**
     * On an item: what it is and why it matters — never how it will be done.
     * The design lives in the document a reference points at.
     *
     * <p>On an iteration: what it contains and what it does not. Mandatory
     * there, and not decoration — it is the only machine-readable criterion
     * by which an agent can refuse an item as out of scope.
     */
    DESCRIPTION("description", Set.of(ITEM, ITERATION), Set.of(ITEM, ITERATION)),

    /**
     * The acceptance criteria of an item (REA-0011 S12, D14), as a list of
     * entries carrying the criterion's {@code address}
     * {@code worklist://<scope>/item/<n>/criterion/<k>} and its {@code text},
     * and nothing else; answered by identifier, living criteria only, and an
     * empty list where there are none.
     *
     * <p>Written as a whole, in the same entry form. An entry without an
     * address is a new criterion, and the service gives it the next
     * identifier the item never issued; an entry with an address names a
     * living criterion of this item and sets its text; a living criterion the
     * list leaves out is withdrawn, and its identifier stays spent. A caller
     * never chooses an identifier. Criteria that stand as prose in a
     * description stay there.
     *
     * <p>Content, as the title and the description are: written in a draft
     * alone, and frozen at submit ({@link FieldClass#CONTENT}). A frozen item
     * is corrected by an addendum ({@link #ADDENDA}).
     */
    CRITERIA("criteria", Set.of(ITEM), Set.of(ITEM)),

    /**
     * On an item, the identity of a status the SCOPE declared. On a
     * milestone, one of three values the platform fixes.
     *
     * <p>The asymmetry is the concept's rather than an oversight. An item's
     * status is a scope's way of describing its own work and the
     * predicates hang off it ({@link #PREDICATES}); a milestone is planned, active or closed, and
     * those three are the platform's planning mechanism.
     */
    STATUS("status", Set.of(ITEM, MILESTONE), Set.of(ITEM, MILESTONE)),

    /**
     * The phase of an item, one of {@link Phase#tokens()} (REA-0011 D11).
     *
     * <p>Read-only: a phase moves through a transition alone -- {@code submit},
     * {@code start}, {@code return}, {@code close} -- and never through
     * {@code update}. A read answer sent back with it unchanged is accepted,
     * as every read-only field is.
     */
    PHASE("phase", Set.of(ITEM), Set.of()),

    /**
     * The predicates an item answers (TAR-0002 B3, Annex A1), as one object:
     * {@code closed}, {@code actionable} and {@code in_progress} always;
     * {@code successful} only where {@code closed} holds; {@code reviewed},
     * {@code approved} and {@code verified} only where the item's scope uses
     * them. A predicate the item does not answer is absent from the object,
     * never false.
     *
     * <p>Read-only: {@code closed} and {@code in_progress} are a projection
     * of the item's {@link #PHASE}, which a transition moves, and the others
     * hold because the status declares them, and the status changes through
     * {@code update} (REA-0011 D1). A read answer sent back with it unchanged
     * is accepted, as every read-only field is.
     */
    PREDICATES("predicates", Set.of(ITEM), Set.of()),

    /**
     * The item type of the scope the item is of, by its name (REA-0026 D15,
     * REA-0019 D8); absent where it carries none. Written in a draft and in an
     * open item; in an open item the change takes the version in force of the
     * new type and is an act ({@link ControlFieldService#retype}).
     */
    TYPE("type", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The number of the version of the schema of its type the item took at
     * its submit or its intake, or at the last change of its type; absent in
     * a draft. Read-only.
     */
    SCHEMA_VERSION("schema_version", Set.of(ITEM), Set.of()),

    /**
     * The control fields of the item, an object from field name to value
     * (REA-0019 D7, D8): in a draft the workspace as written, otherwise the
     * value in force of every field an act wrote. A write names the fields it
     * writes; in a draft they go into the workspace, in an open item or one in
     * progress they are one act, checked against the version of the item.
     */
    VALUES("values", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The external pointers, as an ordered list of entries carrying an
     * optional {@code label} and a {@code target}; the active ones alone
     * (REA-0011 D15).
     *
     * <p>Written as a whole and matched by content: an entry the list leaves
     * out is cancelled, a new one gets a row of its own, and no entry is ever
     * rewritten.
     *
     * <p>A list and not one field. The single free-text column this replaces
     * came to hold, in the estate being migrated, an item's rationale, a
     * withdrawn decision, a build source path and a warning that the path was
     * wrong — all at once.
     */
    REFERENCES("references", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The typed edges out of this item, as a list of entries carrying a
     * {@code type} — the identity of a declared relation type — and an
     * {@code item}, the identity of the other end.
     *
     * <p>Set as a whole. An edge that leaves the set is cancelled and never
     * deleted, and one that re-enters is asserted again on the row that was
     * already there. Only active edges are answered here (REA-0011 D15).
     */
    RELATIONS("relations", Set.of(ITEM), Set.of(ITEM)),

    /**
     * How many references of the item are cancelled: answered on every read,
     * beside {@link #REFERENCES}, which holds the active ones alone
     * (REA-0011 D15). Read-only; sent back unchanged it is accepted, as every
     * read-only field is.
     */
    CANCELLED_REFERENCES_COUNT("cancelled_references_count", Set.of(ITEM), Set.of()),

    /**
     * How many relations out of the item are cancelled, beside
     * {@link #RELATIONS}, as {@link #CANCELLED_REFERENCES_COUNT}.
     */
    CANCELLED_RELATIONS_COUNT("cancelled_relations_count", Set.of(ITEM), Set.of()),

    /**
     * The cancelled references, each with {@code label} where it carries one,
     * {@code target}, and {@code ended_at}, {@code ended_by} and
     * {@code end_reason} where the row records them; answered only by a read
     * with the option for cancelled edges, by the place each last held in the
     * list.
     *
     * <p>Under a key of its own and never mixed into {@link #REFERENCES}, so
     * that a read answer sent back writes nothing. Read-only: sent back as the
     * option answered it, it is accepted.
     */
    CANCELLED_REFERENCES("cancelled_references", Set.of(ITEM), Set.of()),

    /**
     * The cancelled relations, each with {@code type}, {@code item}, and the
     * end values where the row records them; answered only by a read with the
     * option for cancelled edges, as {@link #CANCELLED_REFERENCES}.
     */
    CANCELLED_RELATIONS("cancelled_relations", Set.of(ITEM), Set.of()),

    /**
     * The tags an item carries, as the tokens of its scope's vocabulary in
     * ascending order, withdrawn tags included; an empty list where it
     * carries none.
     *
     * <p>Read-only through {@code update}: a tag is a relation and not a field
     * of the item, attached by {@code tag_attach} and removed by
     * {@code tag_detach}, neither of which moves the item's timestamp or its
     * conflict token. A read answer sent back with its tags unchanged is
     * accepted, as every read-only field is.
     */
    TAGS("tags", Set.of(ITEM), Set.of()),

    /**
     * The item's fulfilment ledger as a read answers it: per criterion and
     * instance the latest entry, ordered by criterion and instance, each with
     * {@code criterion} (the criterion's complete address), {@code instance},
     * {@code status} (one of {@code met}, {@code not_met},
     * {@code not_applicable}), {@code evidence}, {@code actor},
     * {@code booked_at} and {@code after_close}; an empty list where nothing
     * is booked. A read with the option for the whole ledger answers every
     * entry in booking order instead.
     *
     * <p>{@code after_close} is derived at the read from the entry's
     * {@code booked_at} and the item's current {@code close_date}, and stored
     * nowhere: true exactly where the item carries a {@code close_date} and
     * the entry was booked after it.
     *
     * <p>Read-only: the ledger stands beside the item and is not its content.
     * It is written by {@code book} alone, append only, and booking moves
     * neither the item's change time nor its conflict token. A read answer
     * sent back with its ledger unchanged is accepted, as every read-only
     * field is, in either of the two forms a read answers.
     */
    FULFILMENT("fulfilment", Set.of(ITEM), Set.of()),

    /**
     * The addenda of an item, in the order they were written, each with
     * {@code text}, {@code author}, {@code delegated_identity} where the call
     * that wrote it carried one, and {@code written_at}; an empty list where
     * there are none (REA-0011 D13).
     *
     * <p>Read-only: an addendum stands beside the item and is not its
     * content. It is written by {@code addendum} alone, append only, on an
     * item in the phase open or in progress, and writing one moves neither
     * the item's change time nor its conflict token. A read answer sent back
     * with its addenda unchanged is accepted, as every read-only field is.
     */
    ADDENDA("addenda", Set.of(ITEM), Set.of()),

    // --- the goal axis ----------------------------------------------------

    /**
     * The milestone an item serves, or null — including the three marker
     * rows, which are milestones in the table and positions on the axis.
     *
     * <p>Written through {@code item.update} against the milestone's
     * identity, never against its title. A title is a property the scope
     * may change at any moment, so a value that travelled as one would move
     * under any caller who wrote it. {@code null} clears the assignment —
     * an item that serves no milestone is a regular state.
     */
    MILESTONE_ID("milestone", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The workstream an item belongs to.
     *
     * <p>Ratified 2026-09-08. An item carries a workstream as an
     * OBLIGATION: created without it, the create resolves the scope's
     * default, and the column is NOT NULL ({@code V4__items.sql}).
     *
     * <p><strong>A milestone carries none.</strong> It did between
     * 2026-09-08 and 2026-09-09, and the edge was retracted — TAR-0002 section 4
     * (accepted) states that a milestone belongs to no workstream, and
     * REQ-0148 is obsolete for the same reason. The name is therefore in
     * {@link #RETRACTED} for a milestone rather than merely absent from
     * this declaration: a caller who still sends it gets the sentence that
     * says what happened, which is not what an unknown name would tell
     * them.
     *
     * <p>The value travels as the workstream's TOKEN, which is the one
     * declared thing besides {@link #SELECTOR} that does. A workstream's
     * token is renamable only while nothing points into it and fixed
     * thereafter ({@code WORKSTREAM_HAS_REFERENCES}), so there is nothing
     * for a caller's value to move under — the same argument that admits
     * a selector token. A uuid here is a form refusal.
     */
    WORKSTREAM_ID("workstream", Set.of(ITEM), Set.of(ITEM)),

    // --- the item's property core (DEC-0037 C3, TAR-0002 Annex A2) -------

    /**
     * The identity that created the item. Read-only: the service writes the
     * calling subject at the create (TAR-0002 B4), and a caller who names one
     * is refused as for any field of the service.
     */
    CREATOR("creator", Set.of(ITEM), Set.of()),

    /**
     * The identities of the platform responsible for the work the item needs,
     * as a list of text in the caller's order; any number.
     */
    CONTRIBUTOR("contributor", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The item this item is part of, as its address
     * {@code worklist://<scope>/item/<number>}: at most one, in the same
     * scope, the chain free of cycles.
     */
    PARENT("parent", Set.of(ITEM), Set.of(ITEM)),

    /**
     * One of {@code high}, {@code medium}, {@code low}, {@code unassigned}.
     * Carried only by an item of a scope that uses it (DEC-0037 C5); in any
     * other scope the answer names none, a value is refused, and a value
     * stored before stays in the column.
     */
    PRIORITY("priority", Set.of(ITEM), Set.of(ITEM)),

    /**
     * One of {@code blocker}, {@code critical}, {@code major}, {@code normal},
     * {@code minor}, {@code unassigned}. Carried only by an item of a scope
     * that uses it, as {@link #PRIORITY}.
     */
    SEVERITY("severity", Set.of(ITEM), Set.of(ITEM)),

    /**
     * The calendar day the item is due, written {@code YYYY-MM-DD}; absent
     * where none is set. Optional, carried by an item of every scope, and
     * never derived: the service holds the day a caller wrote and lists by it
     * ({@link QueryFilter#ITEM_DUE_FROM}, {@link QueryFilter#ITEM_DUE_UNTIL},
     * {@link QueryFilter#ITEM_OVERDUE}), and computes no deadline from it.
     *
     * <p>Planning ({@link FieldClass#PLANNING}): written in a draft, an open
     * item and one in progress, frozen when the item closes. An empty text
     * removes a day set, as it removes a {@link #PRIORITY}.
     */
    DUE_DATE("due_date", Set.of(ITEM), Set.of(ITEM)),

    /**
     * When the item closed. Read-only: the service writes it when the item
     * enters the phase closed, and nothing reopens a closed item.
     */
    CLOSE_DATE("close_date", Set.of(ITEM), Set.of()),

    /**
     * Whether a milestone is a goal or one of the three positions on the axis
     * that never carry one.
     *
     * <p>Settable, and constrained: a marker carries neither a vision nor a
     * mission, which is checked here as a typed refusal before the database
     * checks it as a constraint violation.
     */
    KIND("kind", Set.of(MILESTONE), Set.of(MILESTONE)),

    /** The north star in a sentence. Refused on a marker. */
    VISION("vision", Set.of(MILESTONE), Set.of(MILESTONE)),

    /** What the milestone contains and why it is cut where it is. Refused on a marker. */
    MISSION("mission", Set.of(MILESTONE), Set.of(MILESTONE)),

    /** The order of an axis, and never the alphabetical one. */
    RANK("rank", Set.of(MILESTONE, ITERATION), Set.of(MILESTONE, ITERATION)),

    // --- the time axis ----------------------------------------------------

    /** What an iteration is about, in a phrase. Mandatory. */
    MOTTO("motto", Set.of(ITERATION), Set.of(ITERATION)),

    /**
     * When an iteration was closed, or null while it is open.
     *
     * <p>Read-only, and set by {@code close} alone. A fact rather than a
     * status: what "complete" means is a question about memberships, and
     * answering it from a timestamp would be the stored copy the concept
     * refuses.
     */
    CLOSED_AT("closed_at", Set.of(ITERATION), Set.of()),

    /**
     * The membership sequence of an iteration, as the item identities in the
     * order they are to be worked.
     *
     * <p>Addressed at the ITERATION, which is what the verb catalogue's
     * mapping table says and what the aggregate rule requires: a reorder
     * writes the iteration and presents its one token, however many rows move.
     *
     * <p>Position is derived from this list and is never given: a caller that
     * could write a position could write two rows to the same one.
     */
    ORDER("order", Set.of(ITERATION), Set.of(ITERATION)),

    // --- the membership ---------------------------------------------------

    /** The iteration half of a membership's identity. */
    ITERATION_ID("iteration", Set.of(MEMBERSHIP), Set.of()),

    /** The item half of a membership's identity, and the address a caller holds. */
    ITEM_ID("item", Set.of(MEMBERSHIP), Set.of()),

    /**
     * The membership's place in the iteration's sequence.
     *
     * <p>Read-only: it is derived from {@link #ORDER}, which is addressed at
     * the iteration. A membership is addressed by its item and never by its
     * position, so a reorder moves nothing a caller is holding.
     */
    POSITION("position", Set.of(MEMBERSHIP), Set.of()),

    /**
     * How far this iteration has got with this item, as one of the four
     * states {@link IterationMembership} declares.
     *
     * <p><strong>Deliberately not spelled {@code status}.</strong> Done on a
     * membership means completed IN THIS ITERATION; done on an item means
     * finished. The concept requires the two to carry different field names
     * so that they cannot be confused in a call, and this is that
     * requirement.
     */
    MEMBERSHIP_STATUS("membership_status", Set.of(MEMBERSHIP), Set.of(MEMBERSHIP)),

    // --- the scope's own settings -----------------------------------------

    /**
     * The iteration being worked, or null.
     *
     * <p>Read-only through {@code update}: it is moved by {@code advance},
     * which is the verb that says what the act IS. A settable pointer would
     * let a caller make an iteration current without promoting it, and the
     * two would then be different states that read the same.
     */
    CURRENT_ITERATION("current_iteration", Set.of(SETTING), Set.of()),

    /** The declared default column set of a reader's first view. */
    DEFAULT_COLUMNS("default_columns", Set.of(SETTING), Set.of(SETTING)),

    // --- what the service derives ----------------------------------------

    /**
     * The item's modification timestamp. Moved by an effective change and by
     * nothing else — a write that changes no value leaves it where it is.
     */
    CHANGED_AT("changed_at", Set.of(ITEM), Set.of()),

    /**
     * What a write admitted and wants noticed. No planning write produces a
     * warning today: the platform constants of planning surface only as a
     * refusal (TAR-0002 B11), so the list is empty on every answer that
     * carries it.
     *
     * <p>Always present and usually empty, rather than present only when
     * there is something to say. A key that appears and disappears is a key
     * every reader has to test for, and the first reader who forgets reads a
     * warning as an absence.
     *
     * <p>It is a statement about the WRITE and not about the row, which is
     * why sending it back means nothing and is never a refusal — the one
     * other field treated that way is {@link #CONFLICT_TOKEN}, for the
     * opposite reason.
     */
    WARNINGS("warnings", Set.of(MILESTONE, ITERATION, MEMBERSHIP, SETTING), Set.of());

    /**
     * Names an object USED to carry, each with the sentence that says why it
     * does not any more.
     *
     * <h2>Why a retraction is its own answer</h2>
     *
     * Dropping a name from the declaration above is enough to make a write
     * carrying it fail, and the failure would be
     * {@link WorklistException.Reason#UNKNOWN_FIELD} — "no field of a
     * milestone is named [workstream]". That sentence is true and it is the
     * wrong one. The caller is not holding a typo: they are holding a field
     * that this service published, answered reads with and accepted writes
     * on, and the thing they need to know is that the relation behind it was
     * retracted and what stands in its place. An unknown-field refusal sends
     * them to check their spelling.
     *
     * <p>So a retracted name resolves to {@link
     * WorklistException.Reason#FIELD_RETRACTED} and carries the retraction's
     * own prose, naming the ratified document the retraction rests on. The
     * caller can act on it without asking anybody.
     *
     * <h2>Why the refusal is hard rather than echo-tolerant</h2>
     *
     * A read-only field is refused only when it carries a CHANGED value,
     * because a caller sending a read answer back is doing the obvious thing
     * and every field of that answer would otherwise be a trap. A retracted
     * field is not in the read answer at all — the projection stopped
     * carrying it in the same change — so there is nothing to echo, and no
     * round trip is broken by refusing it outright. Accepting it would be the
     * defect this catalogue exists against: a write taken, answered
     * green and landing nowhere.
     *
     * <h2>The entries do not expire on their own</h2>
     *
     * An entry stays until no caller can still be holding the name, which is
     * a judgement about deployed callers rather than about this file. Removing
     * one turns its refusal back into {@link
     * WorklistException.Reason#UNKNOWN_FIELD}, which is the right answer once
     * the name has been gone long enough to be a typo again.
     */
    // A milestone belongs to no workstream, and several workstreams reach one
    // milestone together (TAR-0002 section 4). The edge was retracted in the
    // database and is off the surface too; the edge that stands is the
    // item's. The sentence a caller reads is the catalogue's FIELD_RETRACTED.
    private static final Map<Addressed, Set<String>> RETRACTED = Map.of(
        MILESTONE, Set.of("workstream"));

    private final String canonicalName;
    private final Set<Addressed> carriedBy;
    private final Set<Addressed> settableOn;

    Field(String canonicalName, Set<Addressed> carriedBy, Set<Addressed> settableOn) {
        this.canonicalName = canonicalName;
        this.carriedBy = carriedBy;
        this.settableOn = settableOn;
    }

    /** The one name this field has, in both directions. */
    public String canonicalName() {
        return canonicalName;
    }

    /** The argument every field travels under on the verb surface. */
    public static final String FIELDS_ARGUMENT = "fields";

    /** This field as an argument path, {@code fields.<name>}. */
    public String path() {
        return path(canonicalName);
    }

    /** A declared field name as an argument path, {@code fields.<name>}. */
    public static String path(String canonicalName) {
        return FIELDS_ARGUMENT + "." + canonicalName;
    }

    /** Whether the addressed object has this field at all. */
    public boolean carriedBy(Addressed addressed) {
        return carriedBy.contains(addressed);
    }

    /** Whether a caller may change it there, as opposed to merely echo it back. */
    public boolean settableOn(Addressed addressed) {
        return settableOn.contains(addressed);
    }

    /** Every field the addressed object carries, in declaration order. */
    public static List<Field> of(Addressed addressed) {
        return Arrays.stream(values()).filter(f -> f.carriedBy(addressed)).toList();
    }

    /** Every settable name there, for a refusal that has to say what WAS possible. */
    public static List<String> settableNames(Addressed addressed) {
        return Arrays.stream(values())
            .filter(f -> f.settableOn(addressed))
            .map(Field::canonicalName)
            .toList();
    }

    /**
     * The field of that name on that object, or empty.
     *
     * <p>Deliberately case-SENSITIVE. Accepting {@code Title} for
     * {@code title} would reintroduce the defect this enum exists against in
     * a friendlier costume: two spellings would work, callers would settle on
     * different ones, and the day one of them stopped being accepted would be
     * a mystery. One name means one name.
     */
    public static Optional<Field> byCanonicalName(Addressed addressed, String name) {
        return Arrays.stream(values())
            .filter(f -> f.carriedBy(addressed) && f.canonicalName.equals(name))
            .findFirst();
    }

    /**
     * Resolve a caller's map to a typed one, naming every argument it could
     * not resolve.
     *
     * <p>All of them, not the first: a caller that misspelt three fields
     * should learn that in one round trip rather than three. The message
     * lists what was possible, because a refusal that only states the rule
     * sends the reader looking for the vocabulary it just failed to match.
     *
     * <p>A name that exists on ANOTHER object is unknown here, and the
     * message says which object was addressed. That is the case worth getting
     * right: {@code motto} is a real field of this service, and sending it to
     * an item has to read as "not on an item" rather than as a typo.
     *
     * <p>A name THIS object used to carry is a third answer again —
     * {@link WorklistException.Reason#FIELD_RETRACTED}, with the retraction's
     * own prose from {@link #RETRACTED}. Every one of the three says nothing
     * was written, which is the property that matters: an argument this
     * service does not act on is never dropped.
     */
    public static Map<Field, Object> resolve(Addressed addressed, Map<String, ?> arguments) {
        Map<Field, Object> resolved = new LinkedHashMap<>();
        Set<String> retractedHere = RETRACTED.getOrDefault(addressed, Set.of());
        List<String> retracted = new ArrayList<>();
        List<String> unknown = new ArrayList<>();

        for (Map.Entry<String, ?> entry : arguments.entrySet()) {
            Optional<Field> field = byCanonicalName(addressed, entry.getKey());
            if (field.isPresent()) {
                resolved.put(field.get(), entry.getValue());
            } else if (retractedHere.contains(entry.getKey())) {
                retracted.add(entry.getKey());
            } else {
                unknown.add(entry.getKey());
            }
        }

        // Retracted before unknown, and the order is load-bearing. A call
        // naming both gets the retraction, because that is the one the caller
        // cannot work out for themselves: the unknown-field message lists the
        // object's fields, and a reader who found `workstream` missing from
        // that list would go looking for a spelling that never existed.
        if (!retracted.isEmpty()) {
            throw new WorklistException(
                WorklistException.Reason.FIELD_RETRACTED,
                retracted.stream().map(Field::path).toList());
        }

        if (!unknown.isEmpty()) {
            // The names that arrived are the caller's input and never come
            // back (DEC-0043 R19): the answer is the fields this object
            // declares, as their argument paths.
            throw new WorklistException(
                WorklistException.Reason.ARGUMENT_UNKNOWN,
                List.of(),
                of(addressed).stream().map(Field::path).toList());
        }
        return resolved;
    }
}

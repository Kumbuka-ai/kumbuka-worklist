/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * A typed refusal, naming what was refused and why.
 *
 * <p>Every refusal in this service carries a {@link Reason} rather than only a
 * message. A caller that has to match on prose is a caller that breaks when
 * somebody improves the wording, and an adapter that cannot tell "you may not
 * do that yet" from "that does not exist" cannot map either onto its own
 * protocol without guessing.
 *
 * <p>It carries no text. What a caller reads -- the message and the remedy --
 * is the refusal catalogue's, worded once per code in the surface's message
 * bundles; the domain names the reason and the declared argument paths the
 * refusal concerns, and nothing a call sent (DEC-0043 R18).
 *
 * <p>The first two below are the substrate's. The rest arrived with the item
 * domain and the planning layer, and each one names a refusal something in
 * this service actually raises: enumerating a refusal nothing can raise is
 * guessing. The lease's reasons left with the lease, which no call of the
 * surface takes or answers any more.
 */
public class WorklistException extends RuntimeException {

    public enum Reason {
        /** The scope could not be resolved against the platform's read contract. */
        SCOPE_UNRESOLVED,
        /** The session settings the read contract needs were not bound. */
        SESSION_NOT_BOUND,

        /**
         * The scope resolved, and this service does not serve scopes of its
         * kind.
         *
         * <p>The one such kind today is {@code private}. A private scope is a
         * per-tenant container for memory content (V24 of the core, and the
         * ratification of 2026-09-20 behind it); the worklist holds items,
         * iterations, milestones and workstreams, and none of those belong in
         * it. Answering as though the scope were absent would be false — the
         * caller can see it, the read contract published it to them — and
         * would send them off to look for a scope that is in front of them.
         *
         * <p>Reachable only for a scope the read contract ALREADY published to
         * this subject, which is what makes distinguishing it admissible under
         * ADR-0011: "the caller already named the referent in their own write
         * and can therefore already see it, so distinguishing it discloses
         * nothing they did not bring with them". A private scope of another
         * subject is not in the answer at all and is refused as not found,
         * like anything else the subject cannot see.
         */
        SCOPE_KIND_UNSUPPORTED,

        /**
         * A write arrived at a scope whose content is locked.
         *
         * <p>Locked is not archived: archived is retired, locked is frozen,
         * and V24 publishes the two separately so that a service can say
         * which. Reading a locked scope stays open — the record is the point
         * of freezing it.
         *
         * <p>An object rule, judged AFTER the permission (contract C8.7,
         * DEC-0054): a caller whose permissions do not admit the write is
         * answered {@link #SCOPE_READ_ONLY} or {@link #ROLE_INSUFFICIENT}
         * before the lock is looked at, and this one is said to a caller
         * whose permissions admit it.
         */
        SCOPE_LOCKED,

        /**
         * A write by a caller whose permissions in this service are read
         * permissions only ({@code worklist.view.read}).
         *
         * <p>Raised from the facts the permission check read, never from the
         * write right the read contract publishes: the check has refused the
         * call before its method ran, and this names which refusal it was.
         *
         * <p>Distinct from {@link #SCOPE_LOCKED} because the remedy is
         * different. Locked is a property of the scope and lifts for everyone
         * at once; this one is a property of this caller, and the caller who
         * reads it has to ask for a role rather than wait.
         */
        SCOPE_READ_ONLY,

        /**
         * A call that declares a permission the caller does not hold, by a
         * caller that holds some permission of this service and not only the
         * one to read (contract C8.7).
         *
         * <p>Raised from the facts the permission check read, like
         * {@link #SCOPE_READ_ONLY}: a caller with no permission of this
         * service at all sees no scope of it and is answered as for a scope
         * that does not exist.
         */
        ROLE_INSUFFICIENT,

        /**
         * A listing of items named a control field the read filter does not
         * let this caller list by (REA-0019 D15): answered under the code of
         * {@link #ROLE_INSUFFICIENT} with a message of its own, because the
         * caller holds the permission to list and may still not list by this
         * field. Names the field by its path, beside {@code sort} where the
         * sort named it, and nothing of the value or the reason.
         */
        LISTING_REFUSED,

        /**
         * A write named a control field whose value held the read filter does
         * not answer this caller whole, with a value other than the form it
         * answers (REA-0019 D21): answered under the code of {@link
         * #ROLE_INSUFFICIENT} with a message of its own, like {@link
         * #LISTING_REFUSED}. Names the field by its path, or {@code
         * fields.values} alone for a name the read leaves out, and nothing of
         * the value or whether it equals the one held.
         */
        WRITE_REFUSED,

        /**
         * An argument named a field the addressed object USED to carry, and
         * whose relation has since been retracted.
         *
         * <p>Distinct from {@link #ARGUMENT_UNKNOWN} because the remedy is
         * different, and that is the whole reason it exists. A caller holding
         * an unknown name is holding a typo and should check their spelling. A
         * caller holding a retracted name is holding something this service
         * published, answered reads with and took writes on; what they need is
         * the sentence that says the relation is gone and what stands in its
         * place. Telling them "no such field" sends them looking for a
         * spelling that never existed.
         *
         * <p>The message carries the retraction's own prose from {@code
         * Field.RETRACTED}, naming the ratified document it rests on. The
         * offenders are the argument names, as with the other two field
         * refusals.
         *
         * <p>Arrived 2026-09-28: {@code milestone.workstream} was
         * retracted in the database and stayed on the surface as a
         * live-looking field for nineteen days, answering reads and taking
         * writes that landed nowhere. The reason is the general form of that
         * answer and not a special case for one field.
         */
        FIELD_RETRACTED,

        /**
         * A known field that a caller may not set carried a value other than
         * the one it already has. Echoing a read answer back is fine; changing
         * an id or a timestamp through it is not.
         */
        FIELD_NOT_SETTABLE,

        /**
         * A value outside what its field accepts — a reference entry with no
         * target, a relation entry with no type. A control field of an item
         * is checked against the schema version of its type and refused with
         * the contract codes instead.
         */
        INVALID_VALUE,

        /**
         * The conflict token was stale or absent. The refusal carries the
         * CURRENT token, so a caller can re-read, re-apply and retry without
         * a second round trip to find out what it should have sent.
         */
        CONFLICT_TOKEN_STALE,

        /** No item of that id in this scope. */
        ITEM_UNKNOWN,

        /**
         * The selector was never declared. It is NOT created here: a service
         * that declares a selector on first use answers a misspelt address by
         * inventing a second address space.
         */
        SELECTOR_UNDECLARED,

        /** The selector exists and has been withdrawn, so nothing new is accepted under it. */
        SELECTOR_WITHDRAWN,

        /**
         * The token is well formed and names none of the four views.
         *
         * <p>Kept apart from {@link #SELECTOR_UNDECLARED}, which says that a
         * view exists and this scope has not declared it yet — a state a
         * caller fixes by declaring. This one says the token could never name
         * anything here, whatever the scope does, and no declaration fixes
         * it. Collapsing the two would send a caller off to declare a fifth
         * view that cannot exist.
         */
        VIEW_UNKNOWN,

        /**
         * A declared value of that identity does not exist in this scope: a
         * status, a milestone, a workstream or a relation type.
         *
         * <p>One reason for all four, because the four are one kind of object
         * — the schema carries them in separate tables only because their
         * platform properties differ, and a caller told "that value is not
         * declared here" needs no fifth word for which table it was in. A
         * value of a control field outside its type's schema version is no
         * such value: the contract codes refuse it. The
         * message names the table's subject and the identity; the reason names
         * the class of refusal.
         */
        VALUE_UNDECLARED,

        /** The page size of a {@code query} is not a whole number from 1 to the maximum. */
        PAGE_SIZE_REJECTED,

        /** The cursor of a {@code query} is not one this service handed out. */
        CURSOR_MALFORMED,

        /**
         * The cursor of a {@code query} was handed out by another query: another
         * scope, view, filter, sort or direction. Applying it would place the
         * walk at a position of a different order and skip or repeat objects
         * without saying so.
         */
        CURSOR_FOREIGN,

        /** The sort of a {@code query} names a field the view does not sort by. */
        SORT_UNDECLARED,

        /**
         * A name that is not an argument of the verb at all — on {@code query},
         * {@code limit}, {@code cursor} or any other name beside the filter and
         * the paging arguments.
         *
         * <p>Decidable from the verb alone, without knowing any scope, and
         * therefore apart from {@link #PREDICATE_UNKNOWN}, which says something
         * about the vocabulary of one scope (DEC-0042). The offenders are the
         * names, never a value.
         */
        ARGUMENT_UNKNOWN,

        /**
         * A value an argument does not admit, decidable from the verb alone: a
         * {@code direction} other than {@code asc} or {@code desc} (ADR-0049),
         * a {@code filter} that is no object, a filter value of the wrong form
         * or outside a fixed set of the platform's own (DEC-0042). The
         * offender is the argument, a filter as its path; never the value.
         */
        ARGUMENT_INVALID,

        /**
         * A mandatory argument was left out where the object's state makes it
         * mandatory: the {@code reason} of a {@code close} that takes an item
         * out of the phase in progress (TAR-0002 B19). The offender is the
         * argument's declared name; the remedy is the same call with it.
         */
        ARGUMENT_MISSING,

        /**
         * A filter on a field that the vocabulary of the scope does not declare
         * for the view (DEC-0042). Raised only once the caller has been found
         * to see the scope, so it never tells a stranger that the scope exists.
         * The offender is the filter field as its path, {@code filter.<name>}.
         */
        PREDICATE_UNKNOWN,

        /**
         * A high-water mark may be carried forward and never back. Moving it
         * back would hand out numbers that are already in use, which is the
         * one thing the mark exists to prevent.
         */
        MARK_REGRESSION,

        // --- the planning layer ---------------------------------------
        //
        // These arrived with the planning verbs, and not before. The class
        // comment above says why: enumerating a refusal nothing can raise is
        // guessing, and a reason with no thrower is a reason nobody has
        // checked the wording of.

        /** No milestone of that id in this scope. */
        MILESTONE_UNKNOWN,

        /** No iteration of that id in this scope. */
        ITERATION_UNKNOWN,

        /** The item is not a member of that iteration. */
        MEMBERSHIP_UNKNOWN,

        /**
         * The item is already a member of that iteration.
         *
         * <p>Planning it again is refused rather than treated as a move: a
         * second membership would have to displace the first, and displacing
         * silently is how the predecessor lost a position somebody was
         * holding.
         */
        MEMBERSHIP_PRESENT,

        /**
         * The object's state keeps the call closed, and the way out is a call
         * on the object itself (service contract C8.7, DEC-0043): a write to
         * a closed iteration or to a membership of one, a plan into a closed
         * iteration, an update or a second close of a closed milestone; on an
         * item, a transition its phase does not open or its guard refuses, a
         * status of another phase, and every write to a closed item but a
         * booking (REA-0011 D8, D11).
         *
         * <p>Closing is the one act on these axes that is not reversible
         * through a verb. What a closed object holds stays readable, which is
         * what makes it a record rather than a gap; {@code read} is the call
         * the refusal names as open.
         */
        TRANSITION_REFUSED,

        /**
         * The iteration still holds memberships that are neither done nor
         * dropped.
         *
         * <p>Closing over live memberships would decide for the operator what
         * happened to each one. The refusal names the iteration's address as
         * its offender and the live memberships, by their complete addresses,
         * as its {@link #children()}.
         */
        ITERATION_INCOMPLETE,

        /**
         * There is no iteration for {@code advance} to promote.
         *
         * <p>Kept apart from "nothing to do because everything is terminal",
         * which is a call to close rather than a call to plan. Collapsing the
         * two makes a caller fall back silently to the wrong remedy.
         */
        ITERATION_ABSENT,

        /**
         * The item may not enter an iteration: it is a draft or closed, and
         * only an item in the phase open or in progress is planned
         * (TAR-0002 B9).
         *
         * <p>The offender is {@code address}; the refusal does not name the
         * status it found. The contract has no member that would carry the
         * value.
         */
        ITEM_UNPLANNABLE,

        /**
         * The scope has no settings row: it was never opened in this service,
         * the act that writes the row together with the scope's views.
         *
         * <p>Not created by a read: a read never writes. Raised only by the
         * calls that read or write the row itself.
         */
        SETTING_ABSENT,

        /** The scope already has its settings row, and there is one per scope. */
        SETTING_PRESENT,

        /**
         * The idempotency key was spent in this scope within the last 24
         * hours, and its first result cannot be answered again: it was spent
         * on another call or other arguments, or the object it produced no
         * longer stands (C10.4). Nothing is carried out.
         */
        IDEMPOTENCY_KEY_REUSED,

        /**
         * A platform constant of planning would be exceeded: the open
         * iterations of a scope, or the memberships of an iteration
         * (REA-0011 D9). The code of its own that D8 gives reaching a
         * platform constant, and raised for nothing else.
         */
        CARDINALITY_EXCEEDED,

        // --- the graph verbs -------------------------------------------

        /**
         * The relation edge named does not exist between the two items.
         *
         * <p>Raised by {@code unrelate} against a triple {@code (from, to,
         * type)} that is not asserted. A withdrawn edge is answered the same
         * way from the caller's side: it is not asserted, and reasserting it
         * is what {@code relate} does — this refusal names an edge that was
         * never there, so a caller does not try to reassert something that
         * cannot be found.
         */
        RELATION_UNKNOWN,

        // --- validate --------------------------------------------------
        //
        // No refusal of its own today. Validate mutates nothing and reports
        // findings in the answer rather than as a refusal; a finding that
        // becomes actionable — a scope so inconsistent that reads cannot
        // continue — will need its own reason and belongs here when it does.

        // --- the workstream --------------------------------------------
        //
        // Arrived with the fourth view, ratified 2026-09-08. Each of these
        // names a refusal `WorkstreamService`, `ItemService` or
        // `IterationService` actually raises against the ratified
        // invariants — one per class of violation.

        /** No workstream of that id or token in this scope. */
        WORKSTREAM_UNKNOWN,

        /** The workstream exists and has been withdrawn, so nothing new is accepted under it. */
        WORKSTREAM_WITHDRAWN,

        /**
         * A workstream is renamable only while nothing points at it. Something
         * does, so the rename is refused; the refusal names the pointers.
         */
        WORKSTREAM_HAS_REFERENCES,

        /**
         * The default workstream admits no rename and no withdrawal. Its
         * identity is fixed and only its description is settable.
         */
        WORKSTREAM_DEFAULT_LOCKED,

        /**
         * An item carries a milestone that lies in a different workstream than
         * the item does. The invariant is: an item with a milestone shares its
         * workstream, and this refusal is the one that keeps it.
         */
        WORKSTREAM_MILESTONE_MISMATCH,

        /**
         * A create or update presented no workstream, and the item is required
         * to carry one. The refusal is raised before the row is written, so an
         * item without a workstream is inexpressible from the outside.
         */
        ITEM_WORKSTREAM_MISSING,

        /**
         * An iteration close carried no naming of what was produced. The
         * check is presence rather than form — a specification, a concept,
         * a set of corpus nodes qualify on the same conditions as a release —
         * but empty and whitespace-only are refused.
         */
        ITERATION_PRODUCED_MISSING,

        // --- the tags --------------------------------------------------

        /**
         * The token names a tag of the scope's vocabulary that the platform
         * has withdrawn: it takes no new assignment, and the items that
         * carry it keep carrying it and can still have it detached.
         */
        TAG_WITHDRAWN,

        // --- item types, schema versions and control fields ------------
        //
        // Arrived with the control fields of an item (REA-0019 D7). The four
        // contract codes are the dispatch service's, which the catalogue
        // takes over as its only new codes of the wave; each names the field
        // by fields.values.<field> -- at define the entry by fields.schema[i]
        // -- and the item by its address, and carries no value.

        /** A write names a field the version of the item does not declare. */
        CONTRACT_FIELD_UNDECLARED,

        /** The version requires a field the item carries no value of. */
        CONTRACT_FIELD_MISSING,

        /** A value is not of its field's type, or not of its form: one or many. */
        CONTRACT_FIELD_MISTYPED,

        /** A value is no value of its field's enumeration. */
        CONTRACT_VALUE_UNENUMERATED,

        /** The scope declares no item type of that name: an object that is not there. */
        ITEM_TYPE_UNKNOWN,

        /** The item type has no version of that number: an object that is not there. */
        VERSION_UNKNOWN,

        /**
         * {@code activate} of a version that is or was in force: a version
         * enters force once, from a draft. Refused as a transition its state
         * does not open, naming the state.
         */
        VERSION_ACTIVATED,
    }

    private final transient Reason reason;
    private final transient List<String> offenders;
    private final transient List<String> accepts;
    /** The object's token on a {@code CONFLICT_TOKEN_STALE}; absent on every other refusal. */
    private final transient @Nullable String currentToken;
    private final transient List<String> children;
    private final transient @Nullable String address;
    private final transient @Nullable String state;

    public WorklistException(Reason reason) {
        this(reason, List.of());
    }

    public WorklistException(Reason reason, List<String> offenders) {
        this(reason, offenders, List.of());
    }

    /**
     * @param offenders the declared argument paths the refusal concerns, never
     *                  a value the caller sent (DEC-0043 R18)
     * @param accepts   the declared names a refusal of an undeclared name
     *                  answers with (DEC-0043 R19)
     */
    public WorklistException(Reason reason, List<String> offenders, List<String> accepts) {
        this(reason, offenders, accepts, null, List.of(), null, null);
    }

    private WorklistException(Reason reason, List<String> offenders, List<String> accepts,
                              @Nullable String currentToken, List<String> children) {
        this(reason, offenders, accepts, currentToken, children, null, null);
    }

    private WorklistException(Reason reason, List<String> offenders, List<String> accepts,
                              @Nullable String currentToken, List<String> children,
                              @Nullable String address, @Nullable String state) {
        super(reason.name());
        this.reason = reason;
        this.offenders = List.copyOf(offenders);
        this.accepts = List.copyOf(accepts);
        this.currentToken = currentToken;
        this.children = List.copyOf(children);
        this.address = address;
        this.state = state;
    }

    /**
     * A refusal of the check of a write of control fields (DEC-0060/C5): its
     * code, the path of the field it concerns, and the item it concerns by its
     * address; never a value (DEC-0056/C21).
     *
     * @param address the address of the item; absent where the write would have
     *                created it, so that no address names an object that is not there
     */
    public static WorklistException contract(Reason reason, List<String> offenders,
                                             @Nullable String address) {
        return new WorklistException(reason, offenders, List.of(), null, List.of(), address,
            null);
    }

    /**
     * {@code activate} of a version that is or was in force: refused as a
     * transition its state does not open, naming the state.
     */
    public static WorklistException versionActivated(String state) {
        return new WorklistException(Reason.VERSION_ACTIVATED, List.of(), List.of(), null,
            List.of(), null, state);
    }

    /**
     * A listing by a control field the read filter does not let the caller
     * list by, {@link Reason#LISTING_REFUSED}.
     *
     * @param offenders the path of the field: {@code filter.fields.<name>}, or
     *                  {@code sort} and {@code fields.<name>}
     */
    public static WorklistException listingRefused(List<String> offenders) {
        return new WorklistException(Reason.LISTING_REFUSED, offenders);
    }

    /**
     * A write of a control field whose value held the read filter withholds
     * from the caller, {@link Reason#WRITE_REFUSED}.
     *
     * @param offender the path of the field, {@code fields.values.<name>}, or
     *                 {@code fields.values} for a name the read leaves out
     */
    public static WorklistException writeRefused(String offender) {
        return new WorklistException(Reason.WRITE_REFUSED, List.of(offender));
    }

    /** The address of the object the refusal concerns, where it names one. */
    public Optional<String> address() {
        return Optional.ofNullable(address);
    }

    /** The state of the object the refusal concerns, where it names one. */
    public Optional<String> state() {
        return Optional.ofNullable(state);
    }

    /**
     * An {@code ITERATION_INCOMPLETE} on {@code address}, naming the live
     * memberships it found.
     *
     * @param children the complete addresses of the memberships neither done
     *                 nor dropped, as the service spells them
     */
    public static WorklistException incomplete(List<String> children) {
        return new WorklistException(Reason.ITERATION_INCOMPLETE, List.of("address"), List.of(),
            null, children);
    }

    /**
     * The complete addresses of the objects under the addressed one that the
     * refusal concerns (C8.7 {@code children}); empty on every refusal but an
     * {@code ITERATION_INCOMPLETE}.
     */
    public List<String> children() {
        return children;
    }

    public Reason reason() {
        return reason;
    }

    /**
     * The objects that caused the refusal, where naming them is the point.
     *
     * <p>A refusal that only states the rule sends the reader back to the
     * store to work out what it was talking about. The whole value of
     * checking where the check runs is that the answer is right there.
     */
    public List<String> offenders() {
        return offenders;
    }

    /**
     * The conflict token the object carries now, on a {@code CONFLICT_TOKEN_STALE}.
     *
     * <p>State, not input: it is what the caller's own read would answer at
     * this moment (DEC-0041), and it saves the caller a second call to learn
     * what it should have sent. Absent on every other refusal, and on a
     * conflict over an object not yet inserted, which carries no token.
     */
    public Optional<String> currentToken() {
        return Optional.ofNullable(currentToken);
    }

    /**
     * A {@code CONFLICT_TOKEN_STALE} on {@code conflict_token}, carrying the object's current token.
     *
     * @param currentToken the token; absent where the object has none yet
     */
    public static WorklistException conflict(@Nullable String currentToken) {
        return new WorklistException(Reason.CONFLICT_TOKEN_STALE, List.of("conflict_token"), List.of(),
            currentToken, List.of());
    }

    /** The declared names a refusal of an undeclared name answers with. */
    public List<String> accepts() {
        return accepts;
    }
}

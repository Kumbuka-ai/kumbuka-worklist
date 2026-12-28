/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.ItemRepository;
import ai.kumbuka.worklist.repository.PlanningRepository;
import ai.kumbuka.worklist.repository.ScopeAccessRepository;
import ai.kumbuka.worklist.repository.TagRepository;
import ai.kumbuka.worklist.repository.WorkstreamRepository;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The item, and everything that may be done to it.
 *
 * <h2>The verbs</h2>
 *
 * {@code create} a draft, {@code update} what is known about it,
 * {@code read} one, {@code query} a scope, the graph verbs and
 * {@code validate} below, and the five transitions of the lifecycle. Every
 * one of them is the platform's own word for the act, spelled identically;
 * {@code return} is a keyword of Java and is spelled {@code return_} here.
 *
 * <h2>The phase moves through the transitions alone</h2>
 *
 * An item is in one of four {@link Phase phases} (REA-0011 D11, TAR-0002
 * B20), held in a column of its own. {@code create} makes a draft
 * (REA-0011 D12); {@code submit} moves it to open, {@code start} to in
 * progress, {@code return} back to open, {@code close} to closed, and
 * {@code discard} deletes a draft (REA-0011 D1). A status word changes within
 * a phase through {@code update}, and a status of another phase is refused by
 * state; {@code relate} with the type {@code duplicate_of} closes an open
 * item into the target status that type declares (REA-0011 D18). Entering
 * the phase closed sets {@code close_date}. Nothing reopens a closed item,
 * and a closed item takes no write but a booking.
 *
 * <p>Each condition a transition is refused on is one function, which the
 * open calls of an item read too ({@link #submittable}, {@link #startable},
 * {@link #firstOf}): a call an answer names is a call its object takes.
 *
 * <h2>The phase decides what may be written</h2>
 *
 * Every field {@code update} writes belongs to a {@link FieldClass}, and the
 * class decides in which phases it may change (REA-0011 D13, Annex A2): the
 * content -- title, description, criteria -- in a draft alone, the
 * classification -- type and workstream -- in a draft and an open item, the
 * planning in every phase but closed. A change to a frozen class is refused
 * by state before anything is written; a value sent back as it is held is no
 * change and is taken. A frozen item is corrected by an addendum, which
 * {@link AddendumService} writes beside it. References and relations are
 * appended and cancelled, never rewritten or deleted (REA-0011 D15): in a
 * draft and an open item both, in progress appended alone
 * ({@link FieldClass#edgeCancelOpen}), and a read answers the active ones
 * with a count of the cancelled ones.
 *
 * <p>Every transition is open to every caller the surface's door admitted:
 * {@code worklist.item.update}, and {@code worklist.item.withdraw} for
 * {@code discard}, until each transition has a permission of its own
 * (REA-0011 S15); the reason {@code return} and {@code close}
 * require is checked and stored nowhere, since this step builds no audit
 * register.
 *
 * <p><strong>Identity is deliberate, and a shared name is not a collision.</strong>
 * These names exist in sibling services too, and that is the mechanism rather
 * than an accident: with one vocabulary the caller-facing surface is the
 * UNION of the transitions instead of their sum, and it is the address that
 * says which service is meant, not the verb.
 *
 * <p>What the identity buys is guarded rather than asserted:
 * {@code VerbVocabularyGuardTest} holds the public methods below against a
 * literal transcription of the platform verb set, in both directions. A verb
 * too many and a verb too few are equally red, because drift back to a
 * service-private name is silent otherwise — it breaks nothing, compiles,
 * and is only noticed by the next reader who assumes the shared meaning.
 *
 * <p>One verb deletes, and only a draft: {@code discard}. Everything past a
 * draft ends in the phase closed and stays, and even a discarded draft's
 * number is never handed back (TAR-0002 B1): the high-water mark is a
 * high-water mark BY CONSTRUCTION rather than by a rule somebody has to
 * keep.
 *
 * <h2>The status is a declared value and this class knows none of them</h2>
 *
 * {@link Field#STATUS} carries the IDENTITY of a status the scope declared,
 * and the predicates hang off that declaration rather than off a list in
 * this file. That is the change this class exists on the far side of: the
 * shape it replaces carried five literals in a check constraint and a
 * matching list in Java, which is exactly the construction that makes a
 * second vocabulary impossible.
 *
 * <p><strong>The rules are written over phases and predicates, never over
 * status names.</strong> {@code start} asks whether the status answers
 * {@code actionable}; the planning verbs ask the phase. Writing either
 * against the estate's status names would be the predecessor's mistake in a
 * new file.
 *
 * <h2>One naming, in both directions</h2>
 *
 * Reads answer with {@link Field}'s canonical names and writes take the same
 * names. A caller may therefore read an item, change one value in the answer
 * and send the whole thing back — which is the obvious thing to do and is a
 * trap in the predecessor, where reads answer in capitalised column names and
 * writes take lower-case parameters, and the unmatched names are DISCARDED
 * SILENTLY. The row then carries a fresh modification date and a rotated
 * conflict token with not one field changed.
 *
 * <p>Both halves of that are answered here. An unknown argument is a typed
 * refusal that names it ({@link WorklistException.Reason#UNKNOWN_FIELD}), and
 * a write that changes no value writes NOTHING — no timestamp, no token
 * rotation, no statement at all.
 *
 * <p>{@code @TenantBound} at class level, so the database session setting is
 * bound inside every transaction and both enforcement layers agree about who
 * is asking.
 */
@ApplicationScoped
@TenantBound
public class ItemService {

    /*
     * Nothing here logs (DEC-0051, C4). A write answers a Written, and the
     * surface that called it writes the line, by the item's technical address
     * and the scope id, exactly when the item was stored.
     */

    /** The argument names of the verbs this service answers, as refusals name them. */
    private static final String TO_ITEM = "to_item";
    private static final String TYPE = "type";
    private static final String RELATIONS = Field.RELATIONS.path();

    /** The argument a transition names the status of its target phase under. */
    public static final String STATUS_ARGUMENT = "status";

    /** The argument {@code return} and {@code close} take the reason under. */
    public static final String REASON_ARGUMENT = "reason";


    @Inject ItemRepository items;
    @Inject Clock clock;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject PlanningRepository planning;
    @Inject WorkstreamService workstreams;
    @Inject WorkstreamRepository workstreamRepository;
    @Inject ScopeAccessRepository scopeAccess;
    @Inject TagRepository tags;
    @Inject ControlFieldService controlFields;
    @Inject ItemTypeService types;
    @Inject ControlFieldListing fieldListing;


    // ------------------------------------------------------------------
    // Reading.
    // ------------------------------------------------------------------

    /**
     * How much of the fulfilment ledger a read answers under
     * {@link Field#FULFILMENT}.
     */
    public enum Ledger {
        /** Per criterion and instance the latest entry: what every answer carries. */
        LATEST,
        /** Every entry, in booking order: the option of {@code read}. */
        ALL
    }

    /** One item, as the canonical field map. */
    @Transactional
    public Map<String, Object> read(UUID scopeId, UUID itemId) {
        return project(require(scopeId, itemId));
    }

    /**
     * How much of an item's cancelled references and relations a read
     * answers (REA-0011 D15).
     */
    public enum Cancelled {
        /** A count of each kind: what every answer carries. */
        COUNT,
        /** The count and every cancelled entry, under keys of their own: the option of {@code read}. */
        ALL
    }

    /**
     * One item, as the canonical field map, with the fulfilment ledger as
     * the option asks: the latest entry per criterion and instance, or the
     * whole ledger in booking order.
     */
    @Transactional
    public Map<String, Object> read(UUID scopeId, UUID itemId, Ledger ledger) {
        return read(scopeId, itemId, ledger, Cancelled.COUNT);
    }

    /**
     * One item, as the canonical field map, with the fulfilment ledger and
     * the cancelled edges as the two options ask.
     *
     * <p>Every answer carries the active references and relations alone, and
     * a count of the cancelled ones of each kind. With {@link Cancelled#ALL}
     * the cancelled ones are answered too, under keys of their own
     * ({@link Field#CANCELLED_REFERENCES}, {@link Field#CANCELLED_RELATIONS})
     * and never mixed into the active lists, so that the answer sent back by
     * {@code update} writes nothing.
     */
    @Transactional
    public Map<String, Object> read(UUID scopeId, UUID itemId, Ledger ledger,
            Cancelled cancelled) {
        Item item = require(scopeId, itemId);
        Map<String, Object> fields = project(item);
        if (ledger == Ledger.ALL) {
            fields.put(Field.FULFILMENT.canonicalName(),
                fulfilmentOf(item, slugOf(item.scopeId), Ledger.ALL));
        }
        if (cancelled == Cancelled.ALL) {
            fields.put(Field.CANCELLED_REFERENCES.canonicalName(), cancelledReferences(item));
            fields.put(Field.CANCELLED_RELATIONS.canonicalName(),
                cancelledRelations(item, slugOf(item.scopeId)));
        }
        return fields;
    }

    /**
     * One page of a scope's items, narrowed by the filters the item view
     * declares, in the request's sort.
     *
     * <p>The filter names and value forms were checked against
     * {@link QueryFilter} before this is entered; what is left here is the
     * scope's vocabulary — whether the status, milestone and workstream the
     * caller named exist in this scope. Each one that does not is refused with
     * {@code VALUE_UNDECLARED} naming the filter, and not answered as an empty
     * set: an empty answer cannot be told from a typo.
     *
     * <p>The phase and the age need no vocabulary (REA-0011 D12): the phase
     * is one of the platform's four, and {@code older_than_days} keeps the
     * items created more than that many days before now, by the service's
     * clock, so that a phase {@code draft} with an age lists the drafts left
     * standing.
     *
     * <p>Nor do the due dates: {@code due_from} and {@code due_until} keep the
     * items due on or after, on or before their day, and {@code overdue} the
     * items in a phase other than closed that were due before the service's
     * day in UTC ({@link DueWindow}), the day the first page of the listing
     * read from the clock and its cursor carries to every later page. An item
     * without a due date matches none of the three.
     *
     * <p>The page continues after the position the cursor carries, by the
     * sort and not by whether the item there still passes the filter, so a
     * walk over pages is neither broken nor repeated by an item whose status
     * changed in between.
     *
     * <p>A control field filters and sorts as {@link ControlFieldListing}
     * reads it against the item types of the scope (REA-0019 D9), and the
     * store answers it from the projections of the values in force, never
     * from the acts. A sort by a control field lists the items with a value
     * first, by the value and then the number, and those without one after
     * them, by their number, in either direction (REA-0026 D16).
     *
     * <p>Before any of it, the read filter is asked whether the caller may
     * list by each control field the call names, under {@code filter} or in
     * {@code sort} ({@link ControlFieldListing#requireListable}, REA-0019 D15):
     * a field it refuses answers {@code ROLE_INSUFFICIENT} before a value, the
     * filter of the cursor, the sort, the vocabulary or a row of the items is
     * read, on every page of the listing.
     *
     * <p>The declarations of the scope are read once, by that question, and
     * its answer is all the filter and the sort by a control field read them
     * from: a version put in force while the listing runs adds no name to the
     * sort, no alternative to a filter and no value to the sort.
     */
    @Transactional
    public Page<Map<String, Object>> query(UUID scopeId, PageRequest asked) {
        ControlFieldListing.Admitted admitted = fieldListing.requireListable(scopeId,
            asked.fields().keySet(), asked.sortField());
        List<ItemRepository.FieldMatch> fields = fieldListing.matches(admitted, asked.fields());
        PageRequest request = overdueFixed(fields.isEmpty() ? asked
            : PageCursor.bound(asked, ControlFieldListing.canonical(fields, asked.fields())));
        String sortField = request.sortField();
        ItemRepository.SortedBy sorted = sortField == null ? null
            : fieldListing.sortedBy(admitted, sortField);
        Map<String, Object> filter = new LinkedHashMap<>();
        request.value(QueryFilter.ITEM_STATUS).ifPresent(name ->
            filter.put(ItemRepository.BY_STATUS, statusFilter(scopeId, (String) name)));
        request.value(QueryFilter.ITEM_PHASE).ifPresent(token ->
            filter.put(ItemRepository.BY_PHASE, token));
        request.value(QueryFilter.ITEM_OLDER_THAN_DAYS).ifPresent(days ->
            filter.put(ItemRepository.BY_CREATED_BEFORE,
                clock.instant().minus(((Number) days).longValue(), ChronoUnit.DAYS)));
        request.value(QueryFilter.ITEM_DUE_FROM).ifPresent(day ->
            filter.put(ItemRepository.BY_DUE_FROM, day));
        DueWindow.before(request.value(QueryFilter.ITEM_DUE_UNTIL).map(LocalDate.class::cast),
                Optional.ofNullable(request.overdueOn()))
            .ifPresent(day -> filter.put(ItemRepository.BY_DUE_BEFORE, day));
        if (request.value(QueryFilter.ITEM_OVERDUE).isPresent()) {
            filter.put(ItemRepository.BY_PHASE_OTHER_THAN, Phase.CLOSED.token());
        }
        request.value(QueryFilter.ITEM_MILESTONE).ifPresent(number ->
            filter.put(ItemRepository.BY_MILESTONE, milestoneFilter(scopeId, (Long) number)));
        request.value(QueryFilter.ITEM_WORKSTREAM).ifPresent(token ->
            filter.put(ItemRepository.BY_WORKSTREAM,
                workstreamByToken(scopeId, (String) token,
                    QueryFilter.ITEM_WORKSTREAM.offenderName()).number));

        Optional<Object> tagToken = request.value(QueryFilter.ITEM_TAG);
        if (tagToken.isPresent()) {
            // A token the vocabulary lacks is an empty page and not a refusal:
            // the vocabulary is the platform's, and a tag that names no item
            // here is an ordinary answer. Withdrawn tags still filter, since
            // the items carrying them keep carrying them.
            Optional<TagRepository.TagRow> tag =
                tags.inVocabulary(scopeId, (String) tagToken.get());
            if (tag.isEmpty()) {
                return request.page(List.<Item>of(),
                    item -> PageCursor.Position.of(request.sort(), item.number, item.createdAt, 0),
                    this::project);
            }
            filter.put(ItemRepository.BY_TAG, tag.get().tagId());
        }

        if (sorted != null) {
            return sortedByField(scopeId, request, filter, fields, sorted);
        }
        return request.page(items.page(scopeId, filter, fields, request),
            item -> PageCursor.Position.of(request.sort(), item.number, item.createdAt, 0),
            this::project);
    }

    /**
     * The request with the day its {@code overdue} compares against: the day
     * the cursor carries on every page after the first, so that a walk over
     * midnight UTC compares all its pages against the day it began on
     * ({@link PageCursor}); today by the service's clock on the first page,
     * whose cursor then carries it. The clock is read for it on the first
     * page alone, and not at all without {@code overdue}.
     */
    private PageRequest overdueFixed(PageRequest request) {
        if (request.value(QueryFilter.ITEM_OVERDUE).isEmpty() || request.overdueOn() != null) {
            return request;
        }
        return request.withOverdueOn(DueWindow.today(clock));
    }

    /** An item of a page sorted by a control field, and where it stands in the sort. */
    private sealed interface Positioned {

        Item item();

        /** The position of the item in the sort, as a cursor carries it. */
        PageCursor.Position position();
    }

    /** An item with a value in force of the sorted field: the value as a cursor carries it. */
    private record Valued(Item item, String value) implements Positioned {

        @Override
        public PageCursor.Position position() {
            return new PageCursor.Position(PageCursor.VALUED + value, item.number);
        }
    }

    /** An item without a value of the sorted field, listed after every item with one. */
    private record Unvalued(Item item) implements Positioned {

        @Override
        public PageCursor.Position position() {
            return new PageCursor.Position(PageCursor.UNVALUED, item.number);
        }
    }

    /**
     * One page of items sorted by a control field: the items with a value in
     * force of it first, by the value and the number, then those without one
     * by their number, both in the direction asked for.
     */
    private Page<Map<String, Object>> sortedByField(UUID scopeId, PageRequest request,
                                                    Map<String, Object> filter,
                                                    List<ItemRepository.FieldMatch> fields,
                                                    ItemRepository.SortedBy sorted) {
        PageCursor.Position after = request.after();
        boolean amongValued = after == null || !PageCursor.UNVALUED.equals(after.lead());
        int rows = request.pageSize() + 1;
        List<Positioned> read = new ArrayList<>(amongValued
            ? valued(scopeId, request, filter, fields, sorted, rows) : List.of());
        if (read.size() < rows) {
            Long from = amongValued ? null : Objects.requireNonNull(after).number();
            items.unvalued(scopeId, filter, fields, request, sorted, rows - read.size(), from)
                .forEach(item -> read.add(new Unvalued(item)));
        }
        return request.page(read, Positioned::position,
            positioned -> project(positioned.item()));
    }

    /**
     * The rows of the first part of a page sorted by a control field: the
     * items with a value, after the position of the request where it stands
     * among them.
     */
    private List<Positioned> valued(UUID scopeId, PageRequest request,
                                    Map<String, Object> filter,
                                    List<ItemRepository.FieldMatch> fields,
                                    ItemRepository.SortedBy sorted, int rows) {
        PageCursor.Position after = request.after();
        ItemRepository.ValuedAfter from = after == null ? null
            : new ItemRepository.ValuedAfter(typed(sorted.column(),
                ((String) after.lead()).substring(PageCursor.VALUED.length())), after.number());
        return items.valued(scopeId, filter, fields, request, sorted, rows, from).stream()
            .map(valued -> (Positioned) new Valued(valued.item(), text(valued.value())))
            .toList();
    }

    /**
     * A value of a sorted column, typed again from the text a cursor carries
     * it as.
     *
     * @throws WorklistException {@code CURSOR_MALFORMED} for a text the column
     *                           cannot read, which no cursor of this service holds
     */
    private static Object typed(String column, String text) {
        try {
            return switch (column) {
                case ItemRepository.NUMBER -> new BigDecimal(text);
                case ItemRepository.DATE -> LocalDate.parse(text);
                case ItemRepository.CHOICE_ORDINAL -> Integer.valueOf(text);
                case ItemRepository.BOOLEAN -> switch (text) {
                    case "true" -> Boolean.TRUE;
                    case "false" -> Boolean.FALSE;
                    default -> throw new NumberFormatException("no flag");
                };
                default -> throw new IllegalArgumentException("no sorted column " + column);
            };
        } catch (NumberFormatException | DateTimeParseException unreadable) {
            throw PageCursor.malformed();
        }
    }

    /** A value of a sorted column as a cursor carries it. */
    private static String text(Object value) {
        return value instanceof BigDecimal number ? number.toPlainString() : value.toString();
    }

    /**
     * One page of the history of a control field of an item (REA-0019 D7):
     * per act that wrote the field, oldest first, the act, its kind, its
     * actor, its time and the value it wrote, each value passed through the
     * read filter. The item is read as {@code read} reads it; the field is one
     * the version of the item declares.
     *
     * @param page the size of the page and where it continues, checked for their form
     * @throws WorklistException {@code ITEM_UNKNOWN} as {@code read} refuses;
     *         {@code ARGUMENT_UNKNOWN} naming {@code field} for a field the
     *         version of the item does not declare; {@code CURSOR_FOREIGN} for
     *         a cursor of another history or of a listing
     */
    @Transactional
    public Page<Map<String, Object>> history(UUID scopeId, UUID itemId, String field,
                                             HistoryRequest page) {
        int pageSize = page.pageSize();
        String after = page.after();
        Item item = require(scopeId, itemId);
        Long afterAct = after == null ? null
            : PageCursor.decodeHistory(after, scopeId, item.number, field);
        List<ControlFieldService.HistoryEntry> read = controlFields.history(item, field,
            pageSize + 1, afterAct);
        boolean more = read.size() > pageSize;
        List<ControlFieldService.HistoryEntry> shown = more ? read.subList(0, pageSize) : read;
        Optional<String> next = more
            ? Optional.of(PageCursor.encodeHistory(scopeId, item.number, field,
                shown.getLast().actId()))
            : Optional.empty();
        return new Page<>(shown.stream().map(ControlFieldService.HistoryEntry::answer).toList(),
            next);
    }

    private Long statusFilter(UUID scopeId, String name) {
        return vocabulary.statusByName(scopeId, name)
            .orElseThrow(() -> undeclaredFilterValue(QueryFilter.ITEM_STATUS))
            .pk;
    }

    private Long milestoneFilter(UUID scopeId, long number) {
        if (planning.milestoneByNumber(scopeId, number).isEmpty()) {
            throw undeclaredFilterValue(QueryFilter.ITEM_MILESTONE);
        }
        return number;
    }

    /**
     * A filter value outside the scope's vocabulary: refused rather than
     * answered as an empty set, because an empty answer cannot be told from a
     * typo. The value is left out of the message; the caller holds it.
     */
    private static WorklistException undeclaredFilterValue(QueryFilter filter) {
        return new WorklistException(
            WorklistException.Reason.VALUE_UNDECLARED,
            List.of(filter.offenderName()));
    }

    // ------------------------------------------------------------------
    // Writing.
    // ------------------------------------------------------------------

    /**
     * Create a draft: record that something has been called in.
     *
     * @see #create(UUID, Provenance, Map, boolean)
     */
    @Transactional
    public Written<Map<String, Object>, Item> create(UUID scopeId, Provenance creator,
            Map<String, ?> arguments) {
        return create(scopeId, creator, arguments, false);
    }

    /**
     * Create an item: a draft (REA-0011 D12), or with {@code submit} a draft
     * that is submitted in the same act.
     *
     * <p>The tenant is not a parameter. It comes from the bound tenant
     * context, which is also what the policy checks the incoming row against
     * — an item whose tenant a caller could name would be an item a caller
     * could plant across the boundary.
     *
     * <p><strong>A title is required, and the status falls back.</strong> A
     * draft carries a status of the phase open, since no status is bound to
     * the phase draft and the column is mandatory: the status the call names,
     * where it is one of that phase, and otherwise the first status of that
     * phase the scope declares, by rank. A status the scope does not declare
     * is refused; a scope that declares no status of the phase open holds no
     * item. So the image before this one reads a draft as an ordinary open
     * item (REA-0011 S9, rollback).
     *
     * <p><strong>Submitting in the same act runs the guard of
     * {@link #submit}</strong> on the item as it is built, before it is
     * stored: the fields that guard reads are set there, and the rest of the
     * fields are applied by the path an update takes, which none of them
     * changes. A draft that fails it is refused, and nothing is stored.
     *
     * <p><strong>A created item carries its address from the insert.</strong>
     * The selector is the view {@code item} and the number is drawn from the
     * scope's counter inside this transaction. The head is the view, it is
     * known at creation, and an item that existed without an address would be
     * an item no verb could address.
     *
     * <p><strong>The creator is the caller, and the caller cannot say
     * so.</strong> The surface hands in the subject it derived from the token,
     * as it does for {@code tag_attach}; a {@code creator} in the fields is a
     * field of the service and refused like any other.
     *
     * @param creator where the call comes from, as the surface derived it: its
     *                subject is stored as the item's creator, and the whole is
     *                the provenance of the act of an intake
     * @param submit  whether the draft is submitted in the same act, which
     *                the REST surface alone offers
     */
    @Transactional
    public Written<Map<String, Object>, Item> create(UUID scopeId, Provenance creator,
            Map<String, ?> arguments, boolean submit) {
        Map<Field, Object> given = Field.resolve(Addressed.ITEM, arguments);

        List<String> notSettable = given.keySet().stream()
            .filter(field -> !field.settableOn(Addressed.ITEM))
            .map(Field::path)
            .toList();
        if (!notSettable.isEmpty()) {
            throw new WorklistException(
                WorklistException.Reason.FIELD_NOT_SETTABLE,
                notSettable);
        }

        String title = ItemFields.text(Field.TITLE, given.get(Field.TITLE))
            .orElseThrow(() -> new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(Field.TITLE.path())));

        // The view is required and the address allocated BEFORE the
        // vocabulary is looked up: a scope that has not declared the item
        // view (or has withdrawn it) cannot hold any item at all, and that
        // refusal is the sharper one — a status declaration is a vocabulary
        // act inside a view that exists. The order preserves the pre-180.4
        // answer where a fresh scope answered SELECTOR_UNDECLARED and a
        // closed one SELECTOR_WITHDRAWN rather than something about a
        // status. The allocation is safe here because the transaction rolls
        // it back cleanly if a later check refuses.
        long number = selectors.allocate(scopeId, Selector.ITEM);

        ItemStatus initialStatus = draftStatus(scopeId, given.get(Field.STATUS));

        // The workstream is mandatory — ratified 2026-09-08. If the caller
        // named one, use it (existence, refusal on withdrawn); if not, fall
        // to the scope's default. The store refuses an item without one too
        // (`item.workstream_number` is NOT NULL, V4__items.sql); this branch is
        // what makes such an item inexpressible from the outside, so the
        // caller meets a named refusal rather than a constraint violation.
        Workstream workstream = resolveWorkstream(scopeId,
            given.get(Field.WORKSTREAM_ID));

        // The type of the item is a declared item type of the scope, never
        // minted by use; one the scope does not declare is not there.
        Optional<ItemType> type = typeOf(scopeId, given.get(Field.TYPE));
        Map<String, Object> values = ItemFields.values(given.get(Field.VALUES));

        Item item = new Item();
        item.scopeId = scopeId;
        item.title = title;
        item.statusPk = initialStatus.pk;
        item.number = number;
        item.workstreamNumber = workstream.number;
        item.creator = creator.actorSubject();
        item.itemTypeId = type.map(declared -> declared.id).orElse(null);
        item.enter(Phase.DRAFT);
        if (submit) {
            if (!submittable(item)) {
                throw transitionRefused();
            }
            item.enter(Phase.OPEN);
            // Intake: the item takes the version in force of its type now,
            // before it is stored, and its first act below writes every field
            // the call carries, checked against that version.
            item.typeSchemaVersionId = type.flatMap(types::inForce)
                .map(declared -> declared.version().id).orElse(null);
        }
        items.insert(item);

        // Everything else the caller supplied goes through the same path an
        // update takes, so that a value is validated the same way whether
        // it arrives at intake or later. A second validation path is a second
        // place for the two to disagree.
        Map<Field, Object> rest = new EnumMap<>(Field.class);
        rest.putAll(given);
        rest.remove(Field.TITLE);
        rest.remove(Field.STATUS);
        rest.remove(Field.WORKSTREAM_ID);
        rest.remove(Field.TYPE);
        rest.remove(Field.VALUES);
        if (!rest.isEmpty() && applyEffectiveChanges(item, project(item), rest, true, creator)) {
            items.flush();
        }

        // The control fields: a draft takes its values into its workspace
        // unchecked and writes no act; an intake writes its first act, whose
        // refusal leaves nothing stored and so names no item.
        if (submit) {
            controlFields.firstAct(item, ItemAct.Kind.INTAKE, values, creator, null);
        } else if (!values.isEmpty()) {
            controlFields.writeDraft(item, values);
        }

        return new Written<>(project(item), item);
    }

    /**
     * Change what is known about an item in the phases draft, open and in
     * progress, its status within the phase included (REA-0011 D1, D11).
     *
     * <p>A status of another phase than the item's is refused with
     * {@code TRANSITION_REFUSED}, before anything is written: the phase moves
     * through a transition, and the refusal names the calls open on the
     * item. A draft takes a status of the phase open, the phase its status
     * belongs to. A closed item takes no update at all.
     *
     * <p><strong>The phase decides which fields may change</strong>
     * (REA-0011 D13, Annex A2; {@link FieldClass}). A change to the content
     * of an open item or one in progress, or to the classification of an item
     * in progress, is refused with {@code TRANSITION_REFUSED} before anything
     * is written, and the refusal names the open calls -- {@code addendum}
     * among them. A field sent back with the value it holds is no change and
     * is taken in every phase, so a read answer may go back as it came.
     *
     * <p><strong>References and relations are appended and cancelled, never
     * rewritten</strong> (REA-0011 D15, TAR-0002 Annex A4;
     * {@link FieldClass#edgeCancelOpen}). In a draft and an open item a
     * reference or a relation the list leaves out is cancelled, with the
     * service's time and the caller as its end, and no reason, which an
     * update does not carry. In progress the lists may only grow: one that
     * leaves out, changes or moves an active entry is refused by state before
     * anything is written, and the refusal names the open calls --
     * {@code return} among them, which reopens cancelling.
     *
     * <p><strong>A write that changes nothing writes nothing.</strong> Not a
     * timestamp, not a rotated token, not a statement. The comparison below
     * is the mechanism, and it is the answer to a measured defect: a write
     * assembled out of a read answer discarded every field silently, and the
     * row afterwards carried a fresh modification date and a new conflict
     * token with no value different. A false change trail and a false
     * conflict signal, from a call that did nothing and reported success.
     *
     * <p><strong>A control field whose value the read filter withholds is
     * not written</strong> (REA-0019 D21). After the token, the visibility and
     * the state, and before anything is written or a value is checked, a write
     * of a control field whose value held the read filter does not answer the
     * caller whole is refused with {@code ROLE_INSUFFICIENT}, naming the field
     * and nothing of the value, whether the value sent equals the one held or
     * not; the field sent back in the form the read answered counts as not
     * named. A caller to whom a value is withheld cannot overwrite it by an
     * update, except one that changes the type of an open item, which compares
     * nothing ({@link ControlFieldService#retype}). In a
     * draft, a value under a name no field declares is refused where the read
     * leaves the name out, held or not ({@link ControlFieldService#unwithheld}).
     *
     * <p>The conflict token travels IN the field map, under
     * {@link Field#CONFLICT_TOKEN}, which is what makes the round trip work:
     * the answer a caller read already carries it.
     *
     * @param actor where the call comes from, as the surface derived it: its
     *              subject is recorded as the end of what the write cancels, and
     *              the whole is the provenance of an act on the control fields
     */
    @Transactional
    public Written<Map<String, Object>, Item> update(UUID scopeId, UUID itemId,
            Map<String, ?> arguments, Provenance actor) {
        Map<Field, Object> given = Field.resolve(Addressed.ITEM, arguments);
        Item item = requireLocked(scopeId, itemId);

        item.requireCurrentToken(given.get(Field.CONFLICT_TOKEN));
        refuseClosed(item);

        Map<String, Object> current = project(item);
        refuseUnsettableChanges(current, withoutEchoedCancelled(item,
            withoutEchoedLedger(item, given)));
        refuseFrozenChanges(item, current, given);
        refuseCancelling(item, given);
        Map<Field, Object> named = withoutWithheldValues(item, given);

        Map<Field, Object> settable = new EnumMap<>(Field.class);
        named.forEach((field, value) -> {
            if (field.settableOn(Addressed.ITEM)) {
                settable.put(field, value);
            }
        });

        boolean changed = applyEffectiveChanges(item, current, settable, false, actor);
        if (!changed) {
            // The whole point. No statement is issued, so the modification
            // date and the token stay where they are, and the change trail
            // keeps meaning what it says.
            return Written.unchanged(current);
        }

        items.flushAndRefresh(item);
        return new Written<>(project(item), item);
    }

    /**
     * Add one edge from this item to another, of a declared type.
     *
     * <p>The verb-shape of what {@link #applyRelations} does as a whole-set
     * write. Two callers legitimately want either — a caller updating an item
     * end-to-end sends the whole relation set, a caller adding one edge does
     * not want to know what the other edges are — and having both is what makes
     * the round-trip usable and one-edge writes possible in the same store.
     *
     * <p>Idempotent: asserting an already-asserted edge changes nothing and
     * writes nothing, exactly as the whole-set rewrite would treat the same
     * edge in a longer list. Asserting a cancelled edge again makes it active
     * on the row that was already there, since the key (from, to, type) admits
     * no second one; its end columns stay as the trace of its last
     * cancellation (TAR-0002 B5), and a read answers them for a cancelled edge
     * alone. Open in every phase but closed ({@link FieldClass#edgeAppendOpen}).
     *
     * <p>The conflict token this verb presents is the SOURCE item's, because
     * the source is the aggregate being written. The target is looked up
     * against the schema's foreign key, not held against a token — a caller
     * that had to present two tokens for one edge would be asked to prove that
     * nothing had moved on either item, which is a different rule from "this
     * change lands on top of the state I read".
     *
     * <p><strong>{@code duplicate_of} closes the item that carries it</strong>
     * (TAR-0002 B5, REA-0011 D18): in the same write the source item enters
     * the phase closed, moves into the target status the scope declared on
     * that type, and its {@code close_date} is set. Closing is open only where
     * the item is in the phase open and the target status is declared, not
     * withdrawn, of this scope, closed and not successful; otherwise the call
     * is refused with {@code TRANSITION_REFUSED} before anything is written,
     * so no edge is made and the token stays. An item in progress leaves its
     * phase through {@code close}, which takes the reason that requires, and
     * a draft through {@code submit} first.
     *
     * <p>A closed item takes no relation; the call is refused by state.
     */
    @Transactional
    public Written<Map<String, Object>, RelationWrite> relate(UUID scopeId, UUID itemId,
            String toItemAddress, String relationTypeName, String conflictToken) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (!FieldClass.edgeAppendOpen(item.phase())) {
            throw transitionRefused();
        }

        Item target = resolveItemAddress(scopeId, toItemAddress, TO_ITEM);
        if (item.id.equals(target.id)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(TO_ITEM));
        }
        RelationType type = resolveRelationTypeByName(scopeId, relationTypeName, TYPE);
        Optional<ItemStatus> closing = type.isDuplicateOf()
            ? Optional.of(closingStatus(item, type))
            : Optional.empty();

        ItemRelation edge = findEdge(item, target.number, type.pk).orElse(null);
        boolean edgeChanged = edge == null || !ItemRelation.ASSERTED.equals(edge.status);
        if (!edgeChanged && closing.isEmpty()) {
            return Written.unchanged(project(item));
        }

        item.stamp(clock.instant());
        closing.ifPresent(status -> {
            item.enter(Phase.CLOSED);
            item.statusPk = status.pk;
            item.closeDate = item.changedAt;
        });
        if (edge == null) {
            edge = new ItemRelation();
            edge.scopeId = scopeId;
            edge.fromItemNumber = item.number;
            edge.toItemNumber = target.number;
            edge.relationTypePk = type.pk;
            items.insertEdge(edge);
        } else if (edgeChanged) {
            edge.status = ItemRelation.ASSERTED;
        }
        items.flushAndRefresh(item);
        return new Written<>(project(item), new RelationWrite(item, target));
    }

    /**
     * The status a {@code duplicate_of} edge closes this item into, or the
     * refusal by state where closing is not open: the item is in another
     * phase than open, or the type names no target status that is declared,
     * not withdrawn, of the item's scope, closed and not successful
     * (REA-0011 D18).
     */
    private ItemStatus closingStatus(Item item, RelationType type) {
        if (item.phase() != Phase.OPEN) {
            throw transitionRefused();
        }
        return Optional.ofNullable(type.targetStatusPk)
            .flatMap(vocabulary::statusByPk)
            .filter(status -> status.scopeId.equals(item.scopeId))
            .filter(status -> DeclaredValue.DECLARED.equals(status.status))
            .filter(status -> status.closed && !status.successful)
            .orElseThrow(ItemService::transitionRefused);
    }

    /** A refusal by the item's state; the surface adds the state and the open calls. */
    static WorklistException transitionRefused() {
        return new WorklistException(WorklistException.Reason.TRANSITION_REFUSED, List.of());
    }

    /**
     * Refuses a write to a closed item (REA-0011 D6): it is final, and its
     * one open call is {@code read}. A booking is the one write a closed item
     * takes, and it does not come here.
     */
    static void refuseClosed(Item item) {
        if (item.phase() == Phase.CLOSED) {
            throw transitionRefused();
        }
    }

    /**
     * Cancel one edge from this item to another, of a declared type
     * (REA-0011 D15).
     *
     * <p>Cancellation, not deletion: the row remains, its status moves, and it
     * records the service's time, the caller and the reason as its end. That
     * matches {@link #applyRelations}; an edge is deleted only with a draft
     * {@link #discard} deletes. A read then answers the edge only with the
     * option for cancelled edges, and as a count otherwise, and a cancelled
     * blocking edge counts nowhere ({@link #validate}).
     *
     * <p>Open on a draft and an open item ({@link FieldClass#edgeCancelOpen}):
     * an item in progress refuses it by state, and its refusal names the open
     * calls, {@code return} among them (REA-0011 D8). A closed item takes no
     * write, so the edge of a {@code duplicate_of} that closed it stays, and
     * nothing reopens the item (REA-0011 D18).
     *
     * <p>An unknown edge answers {@code RELATION_UNKNOWN}, and an
     * already-cancelled one answers the same way — from a caller's side those
     * are one state, and the refusal names the triple so the caller knows
     * which of the three parts they got wrong.
     *
     * @param reason why the edge ends; the surface refuses a call without one
     *               before this is entered
     * @param actor  the calling subject, recorded as the one who ended it
     */
    @Transactional
    public Written<Map<String, Object>, RelationWrite> unrelate(UUID scopeId, UUID itemId,
            String toItemAddress, String relationTypeName, String reason, String actor,
            String conflictToken) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (!FieldClass.edgeCancelOpen(item.phase())) {
            throw transitionRefused();
        }
        String why = reason.strip();
        if (why.isEmpty()) {
            throw new WorklistException(WorklistException.Reason.INVALID_VALUE,
                List.of(REASON_ARGUMENT));
        }

        Item target = resolveItemAddress(scopeId, toItemAddress, TO_ITEM);
        RelationType type = resolveRelationTypeByName(scopeId, relationTypeName, TYPE);

        ItemRelation edge = findEdge(item, target.number, type.pk)
            .filter(found -> !ItemRelation.WITHDRAWN.equals(found.status))
            .orElseThrow(() -> new WorklistException(
                WorklistException.Reason.RELATION_UNKNOWN,
                List.of(TO_ITEM, TYPE)));

        java.time.Instant now = clock.instant();
        item.stamp(now);
        edge.cancel(microsOf(now), actor, why);
        items.flushAndRefresh(item);
        return new Written<>(project(item), new RelationWrite(item, target));
    }

    /** An instant at the microsecond the timestamp columns store (C20.1). */
    private static java.time.Instant microsOf(java.time.Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    private Optional<ItemRelation> findEdge(Item from, Long toItemNumber, Long relationTypePk) {
        for (ItemRelation edge : items.edgesOf(from)) {
            if (edge.toItemNumber.equals(toItemNumber)
                    && edge.relationTypePk.equals(relationTypePk)) {
                return Optional.of(edge);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------
    // The transitions (REA-0011 D1, TAR-0002 B20).
    // ------------------------------------------------------------------

    /**
     * Submit a draft: it moves to the phase open and keeps its status, which
     * belongs to that phase already.
     *
     * <p>Refused by state on an item in any other phase, and on a draft
     * {@link #submittable} says no to: one without a title or without a body
     * of work, which is its workstream (TAR-0002 B20).
     *
     * <p>The submit is the first act on the control fields of the item
     * (REA-0026 D11, D13): the item takes the version in force of its type,
     * and the act writes every field of its workspace, checked against that
     * version; a refusal of the check refuses the submit and leaves the draft
     * as it was. An undeclared value the read shows the caller answers {@code
     * CONTRACT_FIELD_UNDECLARED} first; then the type check over the declared
     * values, whose refusal at a field whose value the read filter withholds
     * from the caller answers {@code CONTRACT_FIELD_MISTYPED}, whatever the
     * check found; then an undeclared value the read leaves out answers {@code
     * CONTRACT_FIELD_MISTYPED} at {@code fields.values}, naming neither the name
     * nor the value (REA-0019 D21, D22).
     *
     * @param actor where the call comes from, as the surface derived it: the
     *              provenance of the act
     */
    @Transactional
    public Written<Map<String, Object>, Item> submit(UUID scopeId, UUID itemId,
            String conflictToken, Provenance actor) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (item.phase() != Phase.DRAFT || !submittable(item)) {
            throw transitionRefused();
        }
        Map<String, Object> workspace = controlFields.draftValues(item);
        item.enter(Phase.OPEN);
        item.stamp(clock.instant());
        controlFields.firstAct(item, ItemAct.Kind.SUBMIT, workspace, actor,
            addressOf(item, slugOf(item.scopeId)));
        items.flushAndRefresh(item);
        return new Written<>(project(item), item);
    }

    /**
     * Discard a draft: it is deleted, with what stands beside it, and its
     * number stays spent (REA-0011 D12, TAR-0002 B1).
     *
     * <p>Its references, criteria, tags and relations go with it, the
     * relations of other items that point at it included; an item whose
     * parent it was keeps no parent. Each such item moves its change time and
     * its token, since its read answer changes, and is locked for that, as
     * every write here locks what it writes. Refused by state on an item in
     * any other phase than draft.
     *
     * @return the draft as it stood before it was deleted; the answer names
     *         no call, since nothing stands at the address any more
     */
    @Transactional
    public Written<Map<String, Object>, Item> discard(UUID scopeId, UUID itemId,
            String conflictToken) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (item.phase() != Phase.DRAFT) {
            throw transitionRefused();
        }
        Map<String, Object> last = project(item);
        last.remove(Field.CONFLICT_TOKEN.canonicalName());

        // Each item that points at the draft is locked once: a second locking
        // read of one item would refresh it and drop the change made to it.
        java.time.Instant now = clock.instant();
        java.util.Set<UUID> children = new java.util.LinkedHashSet<>(items.childrenOf(item));
        java.util.Set<UUID> pointing = new java.util.LinkedHashSet<>(children);
        pointing.addAll(items.sourcesOf(item));
        for (UUID id : pointing) {
            items.lockById(id).ifPresent(other -> {
                if (children.contains(id)) {
                    other.parentNumber = null;
                }
                other.stamp(now);
            });
        }
        controlFields.discardDraft(item);
        items.delete(item);
        return new Written<>(last, item);
    }

    /**
     * Start an open item: it moves to the phase in progress (TAR-0002 B18).
     *
     * <p>Refused by state where the item is in another phase, where
     * {@link #startable} says no -- its status does not answer
     * {@code actionable}, or it carries no type -- and where the scope
     * declares no status of the phase in progress. The item takes the status
     * the call names ({@link #targetStatus}).
     *
     * @param statusName the status the call names; absent where it names none
     */
    @Transactional
    public Written<Map<String, Object>, Item> start(UUID scopeId, UUID itemId,
            String conflictToken, @Nullable String statusName) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (item.phase() != Phase.OPEN
                || !startable(vocabulary.requireStatus(scopeId, item.statusPk), typed(item))) {
            throw transitionRefused();
        }
        return move(item, Phase.IN_PROGRESS, targetStatus(scopeId, Phase.IN_PROGRESS, statusName));
    }

    /**
     * Return an item in progress to the phase open (TAR-0002 B19). The
     * reason is mandatory, and the surface refuses a call without one before
     * this is entered. Refused by state on an item in another phase.
     *
     * <p>Spelled {@code return_}: the verb's name is a keyword of Java.
     *
     * @param reason     why the work stops, checked and stored nowhere
     * @param statusName the status the call names; absent where it names none
     */
    @Transactional
    public Written<Map<String, Object>, Item> return_(UUID scopeId, UUID itemId,
            String conflictToken, String reason, @Nullable String statusName) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        if (item.phase() != Phase.IN_PROGRESS) {
            throw transitionRefused();
        }
        requireReason(reason);
        return move(item, Phase.OPEN, targetStatus(scopeId, Phase.OPEN, statusName));
    }

    /**
     * Close an open item or one in progress: it moves to the phase closed for
     * good, and its {@code close_date} is set (TAR-0002 B19). A reason is
     * mandatory where the item leaves the phase in progress, and is refused as
     * missing there; from the phase open it is optional. Refused by state on
     * a draft and on a closed item, and where the scope declares no status of
     * the phase closed.
     *
     * @param reason     why the item closes; absent where the call names none
     * @param statusName the status the call names; absent where it names none
     */
    @Transactional
    public Written<Map<String, Object>, Item> close(UUID scopeId, UUID itemId,
            String conflictToken, @Nullable String reason, @Nullable String statusName) {
        Item item = requireLocked(scopeId, itemId);
        item.requireCurrentToken(conflictToken);
        Phase phase = item.phase();
        if (phase != Phase.OPEN && phase != Phase.IN_PROGRESS) {
            throw transitionRefused();
        }
        if (phase == Phase.IN_PROGRESS) {
            requireReason(reason);
        }
        return move(item, Phase.CLOSED, targetStatus(scopeId, Phase.CLOSED, statusName));
    }

    /**
     * Refuses a transition out of the phase in progress without a reason
     * (TAR-0002 B19), naming {@code reason}.
     *
     * @param reason the reason the call gave; absent where it gave none
     */
    private static void requireReason(@Nullable String reason) {
        if (reason == null || reason.isBlank()) {
            throw new WorklistException(WorklistException.Reason.ARGUMENT_MISSING,
                List.of(REASON_ARGUMENT));
        }
    }

    /**
     * Moves an item into a phase and a status of it, in one write: the
     * change time and the token move, and entering the phase closed sets the
     * close date to that instant.
     */
    private Written<Map<String, Object>, Item> move(Item item, Phase phase, ItemStatus status) {
        item.enter(phase);
        item.statusPk = status.pk;
        item.stamp(clock.instant());
        if (phase == Phase.CLOSED) {
            item.closeDate = item.changedAt;
        }
        items.flushAndRefresh(item);
        return new Written<>(project(item), item);
    }

    /**
     * The status a transition sets on entering a phase: the one the call
     * names, where it belongs to that phase, and otherwise the first status
     * of that phase the scope declares, by rank. A named status the scope
     * does not declare is refused as undeclared, one of another phase as a
     * value the call does not take, both naming {@code status}. A scope with
     * no status of the phase refuses the transition by state, and the open
     * calls of its items do not name it.
     *
     * @param statusName the status the call names; absent where it names none
     */
    private ItemStatus targetStatus(UUID scopeId, Phase phase, @Nullable String statusName) {
        if (statusName != null) {
            ItemFields.refuseUuidShape(STATUS_ARGUMENT, statusName);
            ItemStatus named = vocabulary.statusByName(scopeId, statusName)
                .orElseThrow(() -> new WorklistException(
                    WorklistException.Reason.VALUE_UNDECLARED, List.of(STATUS_ARGUMENT)));
            if (named.phase() != phase) {
                throw new WorklistException(WorklistException.Reason.INVALID_VALUE,
                    List.of(STATUS_ARGUMENT));
            }
            return named;
        }
        return firstOf(vocabulary.statuses(scopeId), phase).orElseThrow(ItemService::transitionRefused);
    }

    /**
     * Whether a draft may be submitted: it carries a title and a body of
     * work, its workstream (TAR-0002 B20). One decision for {@link #submit},
     * for a create that submits, and for the open calls of the item.
     */
    static boolean submittable(Item item) {
        return item.title != null && !item.title.isBlank() && item.workstreamNumber != null;
    }

    /**
     * Whether an open item may be started: its status answers
     * {@code actionable} and the item carries a type (TAR-0002 B18). One
     * decision for {@link #start} and for the open calls of the item.
     *
     * @param typed whether the item carries a type ({@link #typed})
     */
    static boolean startable(ItemStatus status, boolean typed) {
        return status.actionable && typed;
    }

    /** Whether an item carries a type: an item type of its scope (REA-0026 D15). */
    static boolean typed(Item item) {
        return item.itemTypeId != null;
    }

    /**
     * The first status of a phase among the statuses of a scope, in the
     * order the scope declared them (by rank, then name), withdrawn ones
     * left out; absent where the scope declares none of that phase.
     */
    static Optional<ItemStatus> firstOf(List<ItemStatus> statuses, Phase phase) {
        return statuses.stream()
            .filter(status -> DeclaredValue.DECLARED.equals(status.status))
            .filter(status -> status.phase() == phase)
            .findFirst();
    }

    /**
     * Walk the scope and report every consistency the store guarantees.
     *
     * <p>Mutates nothing — the concept fixes that in one line — and reads the
     * store rather than a stored copy of the answer. A validation that wrote
     * would be a validation that could turn a red state green by re-writing it,
     * and a validation that consulted a stored answer would be a validation of
     * the writer that stored it.
     *
     * <h2>What is checked here today</h2>
     *
     * The one property of the graph no constraint expresses: acyclicity over
     * BLOCKING relations. The migration says so directly — "no constraint
     * expresses 'this graph is acyclic', it is enforced in the domain at write
     * time and it needs its own red probe, because a rule with no mechanism is
     * exactly the class this project keeps finding". The rule with no
     * mechanism sits here.
     *
     * <p>{@code create} and {@code update} do not check acyclicity today, and
     * that gap is what {@code validate} is for: it reports every cycle the
     * store currently holds, so a caller has an answer even before the
     * write-side check exists. When the write-side check is built, the answer
     * from a healthy scope becomes an empty list — which is what a
     * red-probed check that turns green looks like.
     *
     * <h2>What is deliberately NOT checked here</h2>
     *
     * References targeting non-existent items are impossible by construction
     * (foreign key). Undeclared status ids on items are impossible by
     * construction (foreign key). Whether an item's status COULD be
     * out-of-vocabulary in a scope with a withdrawn declaration is a question
     * about a state the store cannot enter, and answering it here would be
     * validating something no verb can produce.
     */
    @Transactional
    public Map<String, Object> validate(UUID scopeId) {
        List<Map<String, Object>> findings = new ArrayList<>();

        for (List<UUID> cycle : blockingCycles(scopeId)) {
            Map<String, Object> finding = new LinkedHashMap<>();
            finding.put("kind", "blocking_cycle");
            finding.put("items", cycle);
            finding.put("message", Notice.BLOCKING_CYCLE);
            findings.add(finding);
        }

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put(Field.SCOPE.canonicalName(), slugOf(scopeId));
        answer.put("findings", findings);
        answer.put("consistent", findings.isEmpty());
        return answer;
    }

    /**
     * Every cycle over blocking edges in a scope, as a list of item ids.
     *
     * <p>DFS from every item, following only active edges whose relation type
     * is {@code blocks}: a cancelled edge counts nowhere (REA-0011 D15), and
     * this walk is the one place the service evaluates blocking edges. A cycle is a return to a node already on the current
     * stack, and it is reported as the sequence from that node around to it —
     * the redundant closing node is left off, because the cycle is the ring
     * rather than a walk.
     *
     * <p>Reported cycles are deduplicated by their SET of nodes, so a triangle
     * discovered from three starting points is one finding and not three.
     */
    private List<List<UUID>> blockingCycles(UUID scopeId) {
        List<List<Item>> cycles = new ArrayList<>();
        java.util.Set<java.util.Set<Item>> seen = new java.util.HashSet<>();
        Map<Long, Item> byNumber = new java.util.HashMap<>();
        for (Item item : items.inScope(scopeId)) {
            byNumber.put(item.number, item);
        }

        for (Item item : byNumber.values().stream()
                .sorted(java.util.Comparator.comparing(i -> i.number)).toList()) {
            walkForCycles(item, byNumber, new ArrayList<>(), new java.util.HashSet<>(),
                cycles, seen);
        }
        // The finding names the items by their identity, as it always has; the
        // walk runs over the edges, which hold numbers (ADR-0042).
        return cycles.stream()
            .map(ring -> ring.stream().map(item -> item.id).toList())
            .toList();
    }

    private void walkForCycles(Item here, Map<Long, Item> byNumber, List<Item> path,
            java.util.Set<Item> onStack, List<List<Item>> cycles,
            java.util.Set<java.util.Set<Item>> seen) {
        if (onStack.contains(here)) {
            int at = path.indexOf(here);
            if (at < 0) {
                return;
            }
            List<Item> ring = new ArrayList<>(path.subList(at, path.size()));
            java.util.Set<Item> key = new java.util.HashSet<>(ring);
            if (seen.add(key)) {
                cycles.add(ring);
            }
            return;
        }
        path.add(here);
        onStack.add(here);
        for (ItemRelation edge : items.assertedRelations(here)) {
            boolean blocks = vocabulary.relationTypeByPk(edge.relationTypePk)
                .map(type -> type.blocks).orElse(false);
            Item next = byNumber.get(edge.toItemNumber);
            if (blocks && next != null) {
                walkForCycles(next, byNumber, path, onStack, cycles, seen);
            }
        }
        onStack.remove(here);
        path.remove(path.size() - 1);
    }

    // ------------------------------------------------------------------
    // The mechanisms the verbs above are made of.
    // ------------------------------------------------------------------

    /**
     * Refuse a read-only field that carries a DIFFERENT value, and accept one
     * that carries the value it already has.
     *
     * <p>The second half is what makes the round trip usable. A caller
     * sending a read answer back is sending {@code id}, {@code created_at}
     * and the rest along with it, and refusing all of those would mean the
     * canonical naming had bought a loud trap instead of a silent one.
     *
     * <p>{@link Field#CONFLICT_TOKEN} is exempt because it was already
     * checked, by {@link #requireCurrentToken}, which is a stricter test than
     * this one.
     */
    private static void refuseUnsettableChanges(Map<String, Object> current,
            Map<Field, Object> given) {
        List<String> refused = new ArrayList<>();
        given.forEach((field, value) -> {
            if (field.settableOn(Addressed.ITEM) || field == Field.CONFLICT_TOKEN) {
                return;
            }
            if (!ItemFields.unchangedAsText(current.get(field.canonicalName()), value)) {
                refused.add(field.path());
            }
        });

        if (!refused.isEmpty()) {
            throw new WorklistException(
                WorklistException.Reason.FIELD_NOT_SETTABLE,
                refused);
        }
    }

    /**
     * Refuse by state a change to a field whose class the item's phase has
     * frozen (REA-0011 D13, Annex A2), before anything is written.
     *
     * <p>A field carrying the value it holds is no change, as for a read-only
     * field: it is compared against the projection, in the form the write
     * itself normalises it to. A {@code null} is absent (C7.4) and changes
     * nothing.
     */
    private void refuseFrozenChanges(Item item, Map<String, Object> current,
            Map<Field, Object> given) {
        Phase phase = item.phase();
        for (Map.Entry<Field, Object> entry : given.entrySet()) {
            Field field = entry.getKey();
            Object value = entry.getValue();
            if (value == null) {
                continue;
            }
            boolean frozen = FieldClass.of(field)
                .filter(fieldClass -> !fieldClass.writableIn(phase))
                .isPresent() && changes(item, current, field, value);
            if (frozen) {
                throw transitionRefused();
            }
        }
    }

    /**
     * Refuse by state a reference or relation list that would cancel, change
     * or move an active entry where the item's phase only appends
     * ({@link FieldClass#edgeCancelOpen}; REA-0011 D15, TAR-0002 Annex A4),
     * before anything is written.
     *
     * <p>A list that keeps every active entry where it stands and adds behind
     * them is taken, and so is a read answer sent back as it came, which adds
     * nothing. A {@code null} is absent (C7.4) and changes nothing.
     */
    private void refuseCancelling(Item item, Map<Field, Object> given) {
        if (FieldClass.edgeCancelOpen(item.phase())) {
            return;
        }
        Object references = given.get(Field.REFERENCES);
        if (references != null && !ItemFields.referencePlan(assertedReferences(item),
                ItemFields.references(references)).appendsOnly()) {
            throw transitionRefused();
        }
        Object relations = given.get(Field.RELATIONS);
        if (relations != null) {
            List<ResolvedEdge> wanted = resolveEdges(item, ItemFields.relations(relations)).edges();
            for (ItemRelation edge : items.assertedRelations(item)) {
                if (!wanted.contains(new ResolvedEdge(edge.relationTypePk, edge.toItemNumber))) {
                    throw transitionRefused();
                }
            }
        }
    }

    /**
     * Whether a field's value differs from the one held, normalised as the
     * write normalises it: text trimmed, the empty text the absence of one,
     * the criteria by identifier and text.
     */
    private boolean changes(Item item, Map<String, Object> current, Field field, Object value) {
        Object held = current.get(field.canonicalName());
        return switch (field) {
            case TITLE, DESCRIPTION, WORKSTREAM_ID ->
                !ItemFields.unchangedAsText(held, ItemFields.text(field, value).orElse(null));
            case CRITERIA -> changesCriteria(item, value);
            default -> !ItemFields.unchangedAsText(held, value);
        };
    }

    /**
     * Whether a criteria list changes the living criteria: it does unless it
     * names each living criterion once, by its identifier, with the text it
     * holds, and names nothing else. An entry without an identifier is a new
     * criterion, and a living one the list leaves out would be withdrawn.
     */
    private boolean changesCriteria(Item item, Object value) {
        List<ItemFields.CriterionEntry> wanted =
            ItemFields.criteria(value, addressOf(item, slugOf(item.scopeId)));
        Map<Long, ItemCriterion> living = livingByNumber(items.criteriaOf(item));
        if (wanted.size() != living.size()) {
            return true;
        }
        for (ItemFields.CriterionEntry entry : wanted) {
            ItemCriterion held = entry.number() == null ? null : living.get(entry.number());
            if (held == null || !held.text.equals(entry.text())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The given fields without a fulfilment ledger that is the whole ledger
     * as the option of {@code read} answers it.
     *
     * <p>A read answers the ledger in one of two forms, and a read answer
     * sent back is accepted in either. The latest form is compared like every
     * read-only field, against the projection; the whole ledger is the other
     * form of the same value and is taken here. Any other value is left in,
     * and refused as a read-only field carrying a different value.
     */
    private Map<Field, Object> withoutEchoedLedger(Item item, Map<Field, Object> given) {
        if (!given.containsKey(Field.FULFILMENT)
                || !ItemFields.unchangedAsText(
                    fulfilmentOf(item, slugOf(item.scopeId), Ledger.ALL),
                    given.get(Field.FULFILMENT))) {
            return given;
        }
        Map<Field, Object> rest = new EnumMap<>(Field.class);
        rest.putAll(given);
        rest.remove(Field.FULFILMENT);
        return rest;
    }

    /**
     * The given fields without the cancelled references and relations where
     * they are sent back as the option of {@code read} answers them.
     *
     * <p>Every answer carries their counts, and only a read with the option
     * carries the entries; a read answer sent back is accepted in either
     * form, as the ledger is. A list that differs from the one the item holds
     * is left in, and refused as a read-only field carrying a different value.
     */
    private Map<Field, Object> withoutEchoedCancelled(Item item, Map<Field, Object> given) {
        Map<Field, Object> rest = new EnumMap<>(Field.class);
        rest.putAll(given);
        if (rest.containsKey(Field.CANCELLED_REFERENCES)
                && ItemFields.unchangedAsText(cancelledReferences(item),
                    rest.get(Field.CANCELLED_REFERENCES))) {
            rest.remove(Field.CANCELLED_REFERENCES);
        }
        if (rest.containsKey(Field.CANCELLED_RELATIONS)
                && ItemFields.unchangedAsText(cancelledRelations(item, slugOf(item.scopeId)),
                    rest.get(Field.CANCELLED_RELATIONS))) {
            rest.remove(Field.CANCELLED_RELATIONS);
        }
        return rest;
    }

    /**
     * Apply the settable fields that actually differ, and report whether any
     * did.
     *
     * <p>Field by field, comparing against the projection rather than against
     * the entity: the projection is what a caller READ, so comparing against
     * it is comparing like with like. Comparing against the entity would mean
     * comparing a token a caller sent with a uuid the row holds, and every
     * such comparison would report a change.
     *
     * <p>The item is stamped at the FIRST field that changes it, not after
     * the last. The fields after it resolve their values through queries, and
     * a query lets the persistence context flush the changed item first; an
     * item changed and not yet stamped is refused at that flush. So a caller
     * of this method does not stamp again.
     *
     * @param creating whether the item is being created, which decides how a
     *                 {@code duplicate_of} edge in the relations is refused
     * @param actor    where the call comes from: its subject is recorded as the
     *                 end of a reference or relation the write cancels, and the
     *                 whole is the provenance of an act on the control fields
     */
    private boolean applyEffectiveChanges(Item item, Map<String, Object> current,
            Map<Field, Object> settable, boolean creating, Provenance actor) {
        boolean changed = false;
        for (Map.Entry<Field, Object> entry : settable.entrySet()) {
            if (entry.getKey() == Field.TYPE || entry.getKey() == Field.VALUES) {
                continue;
            }
            if (applyOne(item, current, entry.getKey(), entry.getValue(), creating,
                    actor.actorSubject())
                    && !changed) {
                item.stamp(clock.instant());
                changed = true;
            }
        }
        if (settable.containsKey(Field.TYPE) || settable.containsKey(Field.VALUES)) {
            changed |= applyControlFields(item, settable.get(Field.TYPE),
                settable.get(Field.VALUES), actor, changed);
        }
        return changed;
    }

    /**
     * Writes the type and the control fields an update names (REA-0019 D8,
     * REA-0026 D12, D13), and reports whether anything changed.
     *
     * <p>In a draft both go into the draft, the type onto the item and the
     * values into its workspace, unchecked and without an act. In an open
     * item or one in progress the values are one act that writes exactly the
     * fields named, checked against the version of the item; a change of the
     * type of an open item is an act of its own, which takes the version in
     * force of the new type and writes the values named, checked against it.
     * A type the scope does not declare is not there. The item is stamped
     * before it changes, and once.
     *
     * @param stamped whether an earlier field of the write stamped the item already
     */
    private boolean applyControlFields(Item item, @Nullable Object typeGiven,
            @Nullable Object valuesGiven, Provenance actor, boolean stamped) {
        Optional<ItemType> type = typeOf(item.scopeId, typeGiven);
        Map<String, Object> values = ItemFields.values(valuesGiven);
        boolean retyped = type.isPresent() && !type.get().id.equals(item.itemTypeId);
        if (item.phase() == Phase.DRAFT) {
            boolean changed = false;
            if (retyped) {
                stampOnce(item, stamped);
                item.itemTypeId = type.get().id;
                changed = true;
            }
            if (controlFields.writeDraft(item, values)) {
                stampOnce(item, stamped || changed);
                changed = true;
            }
            return changed;
        }
        String address = addressOf(item, slugOf(item.scopeId));
        if (retyped) {
            stampOnce(item, stamped);
            controlFields.retype(item, type.get(), values, actor, address);
            return true;
        }
        if (valuesGiven != null && controlFields.update(item, values, actor, address)) {
            stampOnce(item, stamped);
            return true;
        }
        return false;
    }

    /**
     * The given fields with the control field values a caller may not write
     * refused, and those sent back as the read answered them left out
     * (REA-0019 D21, {@link ControlFieldService#unwithheld}): after the token,
     * the visibility and the state, before anything is written and before the
     * values are checked. In a draft whose type the same call changes, the
     * declaration of the new type decides, as it does for a read after the
     * write. A change of the type of an open item compares nothing and is left
     * as it is ({@link ControlFieldService#retype}).
     *
     * <p>The type is read as the write reads it ({@link #typeName}): a known
     * name with blanks around it is that type, and blank text names none, so
     * the item keeps its type for the check as for the write. A type that is
     * no text or that the scope does not declare, and values in a form the
     * write refuses, are left to the refusal they meet in {@link
     * #applyControlFields}, so that a call with several faults is answered as
     * before.
     */
    private Map<Field, Object> withoutWithheldValues(Item item, Map<Field, Object> given) {
        if (!(given.get(Field.VALUES) instanceof Map<?, ?>)) {
            return given;
        }
        Object typeGiven = given.get(Field.TYPE);
        if (typeGiven != null && !(typeGiven instanceof CharSequence)) {
            return given;
        }
        Optional<String> typeName = typeName(typeGiven);
        Optional<ItemType> type = typeName.flatMap(name -> types.typesIn(item.scopeId).stream()
            .filter(each -> each.name.equals(name)).findFirst());
        if (typeName.isPresent() && type.isEmpty()) {
            return given;
        }
        boolean retyped = type.isPresent() && !type.get().id.equals(item.itemTypeId);
        if (retyped && item.phase() != Phase.DRAFT) {
            return given;
        }
        Map<String, Object> values = ItemFields.values(given.get(Field.VALUES));
        Map<String, Object> kept = controlFields.unwithheld(item,
            retyped ? type.get().id : item.itemTypeId, values);
        if (kept.size() == values.size()) {
            return given;
        }
        Map<Field, Object> named = new EnumMap<>(Field.class);
        named.putAll(given);
        named.put(Field.VALUES, kept);
        return named;
    }

    private void stampOnce(Item item, boolean stamped) {
        if (!stamped) {
            item.stamp(clock.instant());
        }
    }

    /**
     * The item type a write names under {@code fields.type}, by its name; empty
     * where the write names none.
     *
     * @throws WorklistException {@code INVALID_VALUE} naming {@code fields.type}
     *                           for a value that is no text; {@code
     *                           ITEM_TYPE_UNKNOWN} for a type the scope does not
     *                           declare
     */
    private Optional<ItemType> typeOf(UUID scopeId, @Nullable Object given) {
        return typeName(given).map(name -> {
            ItemFields.refuseUuidShape(Field.TYPE.path(), name);
            return types.requireType(scopeId, name);
        });
    }

    /**
     * The name of the item type a write gives under {@code fields.type}, as
     * the write and the check of its values before it read it: the text with
     * the blanks around it removed; empty where the write gives none or blank
     * text, which names no type.
     *
     * @throws WorklistException {@code INVALID_VALUE} naming {@code fields.type}
     *                           for a value that is no text
     */
    private static Optional<String> typeName(@Nullable Object given) {
        return ItemFields.text(Field.TYPE, given);
    }

    private boolean applyOne(Item item, Map<String, Object> current, Field field,
            @Nullable Object value, boolean creating, String actor) {
        Object held = current.get(field.canonicalName());
        switch (field) {
            case TITLE -> {
                String title = ItemFields.text(field, value).orElseThrow(() -> new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(field.path())));
                if (Objects.equals(held, title)) {
                    return false;
                }
                item.title = title;
                return true;
            }
            case DESCRIPTION -> {
                String description = ItemFields.text(field, value).orElse(null);
                if (Objects.equals(held, description)) {
                    return false;
                }
                item.description = description;
                return true;
            }
            case CRITERIA -> {
                // A member sent as null is absent (C7.4): the criteria stay.
                return value != null && applyCriteria(item, value);
            }
            case STATUS -> {
                return applyStatus(item, held, field, value);
            }
            case MILESTONE_ID -> {
                return applyMilestone(item, held, field, value);
            }
            case WORKSTREAM_ID -> {
                return applyWorkstream(item, held, field, value);
            }
            case REFERENCES -> {
                return applyReferences(item, value, actor);
            }
            case RELATIONS -> {
                return applyRelations(item, value, creating, actor);
            }
            case CONTRIBUTOR -> {
                List<String> contributors = ItemFields.contributors(value);
                if (Objects.equals(held, contributors)) {
                    return false;
                }
                item.contributor = contributors.isEmpty() ? null : contributors;
                return true;
            }
            case PARENT -> {
                return applyParent(item, held, field, value);
            }
            case PRIORITY -> {
                String priority = ItemFields.oneOf(field, ItemFields.PRIORITIES, value).orElse(null);
                refuseUnused(item, ScopeUsage.Property.PRIORITY, field, priority);
                if (Objects.equals(held, priority)) {
                    return false;
                }
                item.priority = priority;
                return true;
            }
            case DUE_DATE -> {
                return applyDueDate(item, held, field, value);
            }
            case SEVERITY -> {
                String severity = ItemFields.oneOf(field, ItemFields.SEVERITIES, value).orElse(null);
                refuseUnused(item, ScopeUsage.Property.SEVERITY, field, severity);
                if (Objects.equals(held, severity)) {
                    return false;
                }
                item.severity = severity;
                return true;
            }
            default -> throw new IllegalStateException(
                field.canonicalName() + " is settable and has no application");
        }
    }

    /**
     * The due date: a calendar day, compared with the one held in the form a
     * read answers it, and the empty string removes it. A member sent as null
     * is absent (C7.4), and the due date stays.
     */
    private static boolean applyDueDate(Item item, @Nullable Object held, Field field,
            @Nullable Object value) {
        if (value == null) {
            return false;
        }
        Optional<LocalDate> dueDate = ItemFields.dueDate(field, value);
        if (Objects.equals(held, dueDate.map(LocalDate::toString).orElse(null))) {
            return false;
        }
        item.dueDate = dueDate.orElse(null);
        return true;
    }

    /**
     * Refuses a value for a property the item's scope does not use
     * (DEC-0037 C5): such an item carries none, so a write that gives it one
     * is {@code INVALID_VALUE} naming the field. The empty value passes, and
     * so does a read answer sent back, which names no value there; neither
     * changes a value the column holds from before the usage was declared.
     */
    private void refuseUnused(Item item, ScopeUsage.Property property, Field field,
            @Nullable String value) {
        if (value != null && !vocabulary.usages(item.scopeId).contains(property)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(field.path()));
        }
    }

    /**
     * The parent: the item this item is part of, named by its address as
     * {@code relate} names the other end, and an empty string clears it.
     *
     * <p>An address of another scope is refused as an item this scope does
     * not hold. The item itself, and an item whose own chain of parents
     * reaches this item, are refused as {@code INVALID_VALUE} naming the
     * field: either would make the chain a cycle.
     */
    private boolean applyParent(Item item, @Nullable Object held, Field field,
            @Nullable Object value) {
        Optional<String> wanted = ItemFields.text(field, value);
        if (ItemFields.unchangedAsText(held, wanted.orElse(null))) {
            return false;
        }
        if (wanted.isEmpty()) {
            item.parentNumber = null;
            return true;
        }
        Item parent = resolveItemAddress(item.scopeId, wanted.get(), field.path());
        refuseParentCycle(item, parent, field);
        item.parentNumber = parent.number;
        return true;
    }

    /**
     * Walks the chain up from the would-be parent and refuses where it reaches
     * the item. The chain in the store is free of cycles, because every write
     * of a parent passed this walk; the set of numbers seen ends the walk
     * anyway, so a chain planted around the domain cannot hold it forever.
     */
    private void refuseParentCycle(Item item, Item parent, Field field) {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        Optional<Item> at = Optional.of(parent);
        while (at.isPresent() && seen.add(at.get().number)) {
            if (at.get().number.equals(item.number)) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(field.path()));
            }
            Long up = at.get().parentNumber;
            at = up == null ? Optional.empty() : items.byAddress(item.scopeId, up);
        }
    }

    /**
     * The milestone assignment: resolved against the milestone's NUMBER in
     * the same scope, and an empty string clears it. A null would clear it as
     * well, but no caller reaches this method with one: a member of
     * {@code fields} sent as null is absent (C7.4), so the milestone stays as
     * it is.
     *
     * <p>The value travels as the number the scope allocated, never as a
     * title and never as a uuid — the read answer names the number, and the
     * write path takes it back. A title is a property the scope may change at
     * any moment; the platform's identity is not something the reader sees at
     * all any more. A value that is neither null, a positive integer nor an
     * empty string is a typed refusal that names the field.
     *
     * <p>Existence is checked before writing: a milestone that does not
     * exist, or that belongs to another scope, or that has been closed, is a
     * typed refusal. The three marker rows are legitimate targets: they are
     * milestones in the table and positions on the axis, and they are rows
     * for exactly that reason.
     */
    private boolean applyMilestone(Item item, @Nullable Object held, Field field,
            @Nullable Object value) {
        Optional<Long> wanted = milestoneNumberOrRefuse(field, value);
        if (ItemFields.unchangedAsText(held, wanted.orElse(null))) {
            return false;
        }
        if (wanted.isEmpty()) {
            item.milestoneNumber = null;
            return true;
        }
        Milestone milestone = planning.milestoneByNumber(item.scopeId, wanted.get()).orElse(null);
        if (milestone == null) {
            throw new WorklistException(
                WorklistException.Reason.MILESTONE_UNKNOWN,
                List.of(field.path()));
        }
        if (Milestone.CLOSED.equals(milestone.status)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(field.path()));
        }
        // The milestone-workstream edge is retracted (2026-09-09):
        // TAR-0002 section 4 states "none of the three carries an edge
        // to another", and REQ-0148 is marked obsolete. An item's
        // milestone is unconstrained by the item's workstream — several
        // workstreams reach one milestone together, and that is the
        // normal case.
        item.milestoneNumber = milestone.number;
        return true;
    }

    /**
     * A caller's value as a milestone number, empty when the field carries
     * the empty absence, or a typed refusal naming what was given.
     */
    private static Optional<Long> milestoneNumberOrRefuse(Field field, @Nullable Object raw) {
        if (raw == null) {
            return Optional.empty();
        }
        if (raw instanceof Number given) {
            long value = given.longValue();
            if (value <= 0) {
                throw milestoneFormRefusal(field);
            }
            return Optional.of(value);
        }
        String rendered = String.valueOf(raw).trim();
        if (rendered.isEmpty()) {
            return Optional.empty();
        }
        ItemFields.refuseUuidShape(field.path(), rendered);
        try {
            long value = Long.parseLong(rendered);
            if (value <= 0) {
                throw milestoneFormRefusal(field);
            }
            return Optional.of(value);
        } catch (NumberFormatException notANumber) {
            throw milestoneFormRefusal(field);
        }
    }

    private static WorklistException milestoneFormRefusal(Field field) {
        return new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(field.path()));
    }

    /**
     * Change the item's workstream.
     *
     * <p>The workstream is mandatory, so clearing is refused. The value
     * travels as the workstream's TOKEN — the string the caller reads back
     * in the projection. A uuid on the wire is a form refusal that names the
     * field: the platform's identity is not what a reader ever sees any
     * more. Setting checks existence and refuses a withdrawn one. A
     * milestone the item carries is unaffected: several workstreams reach
     * one milestone together (TAR-0002 section 4).
     */
    private boolean applyWorkstream(Item item, @Nullable Object held, Field field,
            @Nullable Object value) {
        String token = ItemFields.text(field, value).orElseThrow(() -> new WorklistException(
            WorklistException.Reason.ITEM_WORKSTREAM_MISSING,
            List.of(field.path())));
        ItemFields.refuseUuidShape(field.path(), token);
        if (ItemFields.unchangedAsText(held, token)) {
            return false;
        }
        Workstream workstream = workstreamByToken(item.scopeId, token, field.path());
        workstreams.refuseWithdrawn(workstream);

        item.workstreamNumber = workstream.number;
        return true;
    }

    /**
     * Resolve a workstream at item-create time.
     *
     * <p>Named by TOKEN → look up + refuse-withdrawn. Absent → the scope's
     * default. A withdrawn default would be a defect the service rules out and
     * {@code WorkstreamService.withdraw} refuses; the branch below trusts
     * that. A uuid is a typed refusal.
     */
    private Workstream resolveWorkstream(UUID scopeId, @Nullable Object value) {
        Optional<String> named = ItemFields.text(Field.WORKSTREAM_ID, value);
        if (named.isEmpty()) {
            return workstreams.requireDefault(scopeId);
        }
        String token = named.get();
        ItemFields.refuseUuidShape(Field.WORKSTREAM_ID.path(), token);
        Workstream workstream = workstreamByToken(scopeId, token, Field.WORKSTREAM_ID.path());
        workstreams.refuseWithdrawn(workstream);
        return workstream;
    }

    /**
     * The workstream a token names, for a write and for a filter alike.
     *
     * <p>A token that names no workstream is refused as {@code VALUE_UNDECLARED}
     * naming the argument, and not as {@code WORKSTREAM_UNKNOWN}. The token is
     * a value the caller supplied, not an address: {@code WORKSTREAM_UNKNOWN}
     * belongs to the not-found class, whose answer carries no data and a
     * sentence about membership, so a mistyped token used to come back as
     * "check that you are a member of the scope" with nothing naming the field.
     * An address that names no workstream still answers {@code NOT_FOUND}; that
     * refusal is {@link AddressRegistry}'s and is unchanged.
     *
     * @param argument the argument a refusal names — the field on a write,
     *                 {@code filter.workstream} on a query
     */
    private Workstream workstreamByToken(UUID scopeId, String token, String argument) {
        Workstream workstream = workstreamRepository.findByToken(scopeId, token).orElse(null);
        if (workstream == null) {
            throw new WorklistException(
                WorklistException.Reason.VALUE_UNDECLARED,
                List.of(argument));
        }
        return workstream;
    }

    /**
     * The status: resolved against the scope's own declared vocabulary by
     * its display NAME.
     *
     * <p>The value travels as the string the reader saw — the display name
     * the scope declared the status under. A uuid on the wire is a form
     * refusal, and an unknown name is refused as an undeclared value.
     *
     * <p>The status belongs to the phase the item's phase binds it to
     * ({@link Phase#statusPhase()}); one of another phase is refused by
     * state, since the phase moves through a transition alone (REA-0011 D11).
     * A status write never touches the close date: within one phase nothing
     * closes.
     */
    private boolean applyStatus(Item item, @Nullable Object held, Field field,
            @Nullable Object value) {
        String name = ItemFields.text(field, value).orElseThrow(() -> new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(field.path())));
        ItemFields.refuseUuidShape(field.path(), name);
        if (ItemFields.unchangedAsText(held, name)) {
            return false;
        }
        ItemStatus status = vocabulary.statusByName(item.scopeId, name)
            .orElseThrow(() -> new WorklistException(
                WorklistException.Reason.VALUE_UNDECLARED,
                List.of(field.path())));
        if (status.phase() != item.phase().statusPhase()) {
            throw transitionRefused();
        }
        item.statusPk = status.pk;
        return true;
    }

    /**
     * The status a draft is created with: the one the call names, where it
     * belongs to the phase open, and otherwise the first status of that phase
     * the scope declares, by rank.
     *
     * <p>A uuid is a typed refusal, and so is a value that is no text or
     * empty text, as for any field. A name the scope does not declare is
     * refused as undeclared, and so is the field where the scope declares no
     * status of the phase open at all.
     *
     * @param value the status the call names; absent where it names none
     */
    private ItemStatus draftStatus(UUID scopeId, @Nullable Object value) {
        if (value != null) {
            String name = ItemFields.text(Field.STATUS, value).orElseThrow(() ->
                new WorklistException(WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.STATUS.path())));
            ItemFields.refuseUuidShape(Field.STATUS.path(), name);
            ItemStatus named = vocabulary.statusByName(scopeId, name)
                .orElseThrow(() -> new WorklistException(
                    WorklistException.Reason.VALUE_UNDECLARED,
                    List.of(Field.STATUS.path())));
            if (named.phase() == Phase.OPEN) {
                return named;
            }
        }
        return firstOf(vocabulary.statuses(scopeId), Phase.OPEN)
            .orElseThrow(() -> new WorklistException(
                WorklistException.Reason.VALUE_UNDECLARED,
                List.of(Field.STATUS.path())));
    }

    /**
     * Set the active references to exactly the given entries, in the given
     * order, by cancelling and appending and never by rewriting (REA-0011
     * D15).
     *
     * <p><strong>An entry is matched by its content, never by its
     * position.</strong> Each wanted entry takes the living row of the same
     * label and target ({@link ItemFields#referencePlan}); one with no such
     * row is a new row; a living row no entry takes is cancelled, with the
     * service's time and the caller as its end. The label and the target of
     * a row are never overwritten, so an entry taken out of the middle of a
     * list cancels that entry alone and leaves the others as they were. The
     * ordinals of the living rows follow the wanted order.
     *
     * <p><strong>A cancelled row is never touched again.</strong> Not its
     * content, not its ordinal, not its status. A wanted entry equal to a
     * cancelled one is a new row beside it.
     *
     * <p><strong>Ordered in four flushes</strong>, because the partial unique
     * index {@code uq_item_reference_ordinal} of {@code V4__items.sql} holds one
     * living row per ordinal at every statement, and a
     * flush writes its inserts before its updates. The cancelled rows leave
     * the index first; a living row that moves is parked above every ordinal
     * in use, then set to its place; the new rows are inserted last, into
     * places no living row holds any more. A list sent back as it is held
     * writes nothing.
     *
     * @param value the references as the caller sent them; a member sent as
     *              null is absent (C7.4), and the references stay
     * @param actor the calling subject, recorded as the end of a cancelled row
     */
    private boolean applyReferences(Item item, @Nullable Object value, String actor) {
        if (value == null) {
            return false;
        }
        List<Map<String, Object>> wanted = ItemFields.references(value);
        List<ItemReference> living = items.assertedReferences(item);
        ItemFields.ReferencePlan plan =
            ItemFields.referencePlan(assertedReferences(item), wanted);

        java.time.Instant now = microsOf(clock.instant());
        for (int index : plan.cancelled()) {
            living.get(index).cancel(now, actor);
        }
        if (!plan.cancelled().isEmpty()) {
            items.flush();
        }

        boolean moved = moveLiving(living, plan, now);

        boolean appended = false;
        for (int position = 0; position < wanted.size(); position++) {
            if (plan.kept().get(position) < 0) {
                insertReference(item, position, wanted.get(position));
                appended = true;
            }
        }
        if (appended) {
            items.flush();
        }
        return appended || moved || !plan.cancelled().isEmpty();
    }

    /**
     * Moves each living reference the plan keeps to its place in the wanted
     * list, and reports whether any moved. A row that moves is parked above
     * every ordinal in use first, so that no two living rows share one at any
     * statement (the partial unique index of {@code V4__items.sql}).
     */
    private boolean moveLiving(List<ItemReference> living, ItemFields.ReferencePlan plan,
            java.time.Instant now) {
        Map<ItemReference, Integer> moving = new LinkedHashMap<>();
        for (int position = 0; position < plan.kept().size(); position++) {
            int index = plan.kept().get(position);
            if (index >= 0 && living.get(index).ordinal != position) {
                moving.put(living.get(index), position);
            }
        }
        if (moving.isEmpty()) {
            return false;
        }
        int parked = living.stream().mapToInt(row -> row.ordinal).max().orElse(0)
            + plan.kept().size() + 1;
        for (ItemReference row : moving.keySet()) {
            row.ordinal = parked++;
        }
        items.flush();
        moving.forEach((row, position) -> {
            row.ordinal = position;
            row.updatedAt = now;
        });
        items.flush();
        return true;
    }

    /** A new living reference of the item, at its place in the list. */
    private void insertReference(Item item, int position, Map<String, Object> entry) {
        // ItemFields.references refuses an entry without a target, so every
        // entry that reaches this line carries one.
        String target = (String) entry.get(ItemFields.TARGET);
        if (target == null) {
            throw new IllegalStateException("a normalised reference carries a target");
        }
        ItemReference row = new ItemReference();
        row.itemNumber = item.number;
        row.scopeId = item.scopeId;
        row.ordinal = position;
        row.label = (String) entry.get(ItemFields.LABEL);
        row.target = target;
        items.insertReference(row);
    }

    /**
     * Set the acceptance criteria to exactly the given entries (REA-0011 S12,
     * D14).
     *
     * <p><strong>Every identifier an entry names is checked before anything
     * is written.</strong> It must name a living criterion of this item; one
     * the item never issued, and one that was withdrawn, is
     * {@code INVALID_VALUE} naming the field, and the write stops there.
     *
     * <p>Then, in the caller's order: an entry with an identifier sets that
     * criterion's text where it differs; an entry without one is a new
     * criterion and gets the next identifier, one after the highest the item
     * ever issued, withdrawn criteria counted, so no identifier is issued
     * twice. A living criterion the list leaves out is withdrawn, keeps its
     * identifier and its text, and is no longer answered. The order of the
     * list decides nothing but the order new identifiers are given in: an
     * item answers its criteria by identifier.
     *
     * <p>Two writers on one item meet at the item's lock and conflict token
     * before they reach this method, so the next identifier is read and
     * issued by one of them at a time; the unique index of {@code V4__items.sql}
     * over every
     * criterion of the item is the second line.
     *
     * <p>A read answer sent back as it came names every living criterion with
     * its text and so changes nothing, which is what keeps the item's
     * timestamp and conflict token where they are.
     */
    private boolean applyCriteria(Item item, Object value) {
        List<ItemFields.CriterionEntry> wanted =
            ItemFields.criteria(value, addressOf(item, slugOf(item.scopeId)));
        List<ItemCriterion> every = items.criteriaOf(item);
        Map<Long, ItemCriterion> living = livingByNumber(every);
        refuseUnknownCriteria(wanted, living);

        java.time.Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        long next = ItemFields.nextCriterionNumber(every);
        java.util.Set<Long> kept = new java.util.HashSet<>();
        boolean changed = false;
        for (ItemFields.CriterionEntry entry : wanted) {
            Long named = entry.number();
            if (named == null) {
                insertCriterion(item, next++, entry.text());
                changed = true;
            } else {
                kept.add(named);
                changed |= setCriterionText(living, named, entry.text(), now);
            }
        }
        changed |= withdrawLeftOut(living.values(), kept, now);

        if (changed) {
            items.flush();
        }
        return changed;
    }

    /** The asserted criteria among these, keyed by their identifier. */
    private static Map<Long, ItemCriterion> livingByNumber(List<ItemCriterion> every) {
        Map<Long, ItemCriterion> living = new LinkedHashMap<>();
        for (ItemCriterion criterion : every) {
            if (ItemCriterion.ASSERTED.equals(criterion.status)) {
                living.put(criterion.number, criterion);
            }
        }
        return living;
    }

    /**
     * Refuses an entry naming an identifier that is not among the living
     * criteria -- one the item never issued, or one it withdrew -- before
     * anything is written.
     */
    private static void refuseUnknownCriteria(List<ItemFields.CriterionEntry> wanted,
            Map<Long, ItemCriterion> living) {
        for (ItemFields.CriterionEntry entry : wanted) {
            if (entry.number() != null && !living.containsKey(entry.number())) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.CRITERIA.path()));
            }
        }
    }

    /** A new criterion of the item under the identifier given. */
    private void insertCriterion(Item item, long number, String text) {
        ItemCriterion criterion = new ItemCriterion();
        criterion.scopeId = item.scopeId;
        criterion.itemNumber = item.number;
        criterion.number = number;
        criterion.text = text;
        items.insertCriterion(criterion);
    }

    /**
     * Sets the text of a living criterion where it differs, and reports
     * whether it did. The identifier was checked by
     * {@link #refuseUnknownCriteria}.
     */
    private static boolean setCriterionText(Map<Long, ItemCriterion> living, Long number,
            String text, java.time.Instant now) {
        ItemCriterion criterion = Optional.ofNullable(living.get(number))
            .orElseThrow(() -> new IllegalStateException("a named criterion was checked"));
        if (criterion.text.equals(text)) {
            return false;
        }
        criterion.text = text;
        criterion.updatedAt = now;
        return true;
    }

    /** Withdraws every living criterion the list left out, and reports whether any. */
    private static boolean withdrawLeftOut(java.util.Collection<ItemCriterion> living,
            java.util.Set<Long> kept, java.time.Instant now) {
        boolean changed = false;
        for (ItemCriterion criterion : living) {
            if (!kept.contains(criterion.number)) {
                criterion.status = ItemCriterion.WITHDRAWN;
                criterion.updatedAt = now;
                changed = true;
            }
        }
        return changed;
    }

    /**
     * The complete address of a stored item, {@code worklist://<scope>/item/<n>},
     * as its read answers it: what a booking names the item's criteria under.
     */
    String addressOf(Item item) {
        return addressOf(item, slugOf(item.scopeId));
    }

    /** The complete address of a stored item, which always has one. */
    private static String addressOf(Item item, String scopeSlug) {
        return itemAddressOf(scopeSlug, item.number)
            .orElseThrow(() -> new IllegalStateException("a stored item has an address"));
    }

    /**
     * Set the active relations to exactly the given set.
     *
     * <p>An edge that leaves the set is CANCELLED, never deleted (REA-0011
     * D15): its row stays with the service's time and the caller as its end,
     * and no reason, which an update does not carry. An edge is deleted only
     * with a draft {@link #discard} deletes. An edge that re-enters a set it
     * had left is asserted again on the row that was already there, its end
     * columns kept as the trace of its last cancellation. Where the item's
     * phase only appends, {@link #refuseCancelling} has refused a set that
     * leaves an active edge out before this is entered.
     *
     * <p>Entries arrive with the type as a display name and the item as its
     * canonical address; both are resolved here against the scope. A
     * reference to an item that does not exist is refused as
     * {@link WorklistException.Reason#ITEM_UNKNOWN}, and an undeclared type
     * is refused by {@link VocabularyRegistry}. A CYCLE over blocking
     * relations still can be written: no constraint expresses acyclicity,
     * the walk that finds one is a domain check with a red probe of its own,
     * and it is not built here.
     *
     * <p><strong>A {@code duplicate_of} edge is set and withdrawn by
     * {@code relate} and {@code unrelate} alone</strong> (REA-0011 D18):
     * setting it closes the item, and a whole-set write is an ordinary write
     * that performs no transition. A set that adds or removes such an edge is
     * refused before anything is written -- by state on an update, whose
     * refusal names the open calls, and as a value outside what the field
     * admits on a create, which has no object yet. An edge that stands and
     * comes back unchanged with a read answer changes nothing and is
     * accepted, so a read answer may go back as it came.
     *
     * @param value    the relations as the caller sent them; a member sent as
     *                 null is absent (C7.4), and the relations stay
     * @param creating whether the item is being created
     * @param actor    the calling subject, recorded as the end of a cancelled edge
     */
    private boolean applyRelations(Item item, @Nullable Object value, boolean creating,
            String actor) {
        if (value == null) {
            return false;
        }
        WantedEdges wantedEdges = resolveEdges(item, ItemFields.relations(value));
        List<ResolvedEdge> resolved = wantedEdges.edges();

        List<ItemRelation> edges = items.edgesOf(item);
        refuseDuplicateMoves(edges, resolved, wantedEdges.duplicateTypes(), creating);
        boolean changed = false;

        java.time.Instant now = microsOf(clock.instant());
        List<ResolvedEdge> present = new ArrayList<>();
        for (ItemRelation edge : edges) {
            ResolvedEdge key = new ResolvedEdge(edge.relationTypePk, edge.toItemNumber);
            present.add(key);
            boolean wantedHere = resolved.contains(key);
            boolean active = ItemRelation.ASSERTED.equals(edge.status);
            if (wantedHere && !active) {
                edge.status = ItemRelation.ASSERTED;
                edge.updatedAt = now;
                changed = true;
            } else if (!wantedHere && active) {
                edge.cancel(now, actor, null);
                changed = true;
            }
        }

        for (ResolvedEdge entry : resolved) {
            if (present.contains(entry)) {
                continue;
            }
            ItemRelation edge = new ItemRelation();
            edge.scopeId = item.scopeId;
            edge.fromItemNumber = item.number;
            edge.toItemNumber = entry.toItemNumber();
            edge.relationTypePk = entry.typePk();
            items.insertEdge(edge);
            changed = true;
        }

        if (changed) {
            items.flush();
        }
        return changed;
    }

    /**
     * Refuses a relation set that would assert or withdraw a
     * {@code duplicate_of} edge, comparing the wanted set with the edges the
     * item holds; an asserted edge wanted again is no move.
     *
     * @param duplicateTypes the surrogates of the wanted entries' types that
     *                       are {@code duplicate_of}
     */
    private void refuseDuplicateMoves(List<ItemRelation> edges, List<ResolvedEdge> resolved,
            java.util.Set<Long> duplicateTypes, boolean creating) {
        List<ResolvedEdge> asserted = new ArrayList<>();
        boolean moved = false;
        for (ItemRelation edge : edges) {
            if (!ItemRelation.ASSERTED.equals(edge.status)) {
                continue;
            }
            ResolvedEdge key = new ResolvedEdge(edge.relationTypePk, edge.toItemNumber);
            asserted.add(key);
            boolean duplicate = vocabulary.relationTypeByPk(edge.relationTypePk)
                .map(RelationType::isDuplicateOf).orElse(false);
            if (duplicate && !resolved.contains(key)) {
                moved = true;
            }
        }
        for (ResolvedEdge entry : resolved) {
            if (duplicateTypes.contains(entry.typePk()) && !asserted.contains(entry)) {
                moved = true;
            }
        }
        if (!moved) {
            return;
        }
        if (creating) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(Field.RELATIONS.path()));
        }
        throw transitionRefused();
    }

    /** One resolved edge, keyed for set membership. */
    private record ResolvedEdge(Long typePk, Long toItemNumber) {
    }

    /**
     * A wanted relation set, resolved against the scope.
     *
     * @param duplicateTypes the surrogates of the wanted entries' types that
     *                       are {@code duplicate_of}
     */
    private record WantedEdges(List<ResolvedEdge> edges, java.util.Set<Long> duplicateTypes) {
    }

    /**
     * Resolves each entry of a relation set: the type by its name, the other
     * end by its address, both in the item's scope. An edge to the item itself
     * is {@code INVALID_VALUE} naming the field; an undeclared type and an
     * unknown item are refused as {@link #resolveRelationTypeByName} and
     * {@link #resolveItemAddress} refuse them.
     */
    private WantedEdges resolveEdges(Item item, List<Map<String, Object>> wanted) {
        List<ResolvedEdge> resolved = new ArrayList<>(wanted.size());
        java.util.Set<Long> duplicateTypes = new java.util.HashSet<>();
        for (Map<String, Object> entry : wanted) {
            String typeName = (String) entry.get(ItemFields.TYPE);
            String itemAddress = (String) entry.get(ItemFields.ITEM);
            RelationType type = resolveRelationTypeByName(item.scopeId, typeName, RELATIONS);
            Item target = resolveItemAddress(item.scopeId, itemAddress, RELATIONS);
            if (item.id.equals(target.id)) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.RELATIONS.path()));
            }
            if (type.isDuplicateOf()) {
                duplicateTypes.add(type.pk);
            }
            resolved.add(new ResolvedEdge(type.pk, target.number));
        }
        return new WantedEdges(List.copyOf(resolved), java.util.Set.copyOf(duplicateTypes));
    }

    /**
     * Resolve a relation-type display name against the scope's declarations.
     *
     * <p>A uuid-shaped value is refused as a form error before the lookup
     * runs — the wire form is the name, and letting the platform's identity
     * through here would be the same silent-acceptance defect the name
     * regime exists to remove.
     */
    private RelationType resolveRelationTypeByName(UUID scopeId, @Nullable String name,
            String argument) {
        if (name == null || name.isBlank()) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(argument));
        }
        ItemFields.refuseUuidShape(argument, name);
        return vocabulary.relationTypeByName(scopeId, name)
            .orElseThrow(() -> new WorklistException(
                WorklistException.Reason.VALUE_UNDECLARED,
                List.of(argument)));
    }

    /**
     * Resolve an item address {@code worklist://<slug>/item/<number>} against
     * the scope this write is bound to.
     *
     * <p>The scope in the address must be the scope of the item being
     * written: an edge to another scope's item is refused rather than stored
     * dangling. The number is looked up against the item's own address
     * space; a number that names nothing is a not-found and not a form error.
     */
    private Item resolveItemAddress(UUID scopeId, @Nullable String address, String argument) {
        if (address == null || address.isBlank()) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(argument));
        }
        ItemFields.refuseUuidShape(argument, address);
        String scheme = "worklist://";
        if (!address.startsWith(scheme)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(argument));
        }
        String rest = address.substring(scheme.length());
        String[] parts = rest.split("/", -1);
        if (parts.length != 3 || !Selector.ITEM.equals(parts[1])
                || parts[0].isBlank() || parts[2].isBlank()) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(argument));
        }
        String targetSlug = parts[0];
        long number;
        try {
            number = Long.parseLong(parts[2]);
        } catch (NumberFormatException notANumber) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(argument));
        }
        String ownSlug = slugOf(scopeId);
        if (!ownSlug.equals(targetSlug)) {
            throw new WorklistException(
                WorklistException.Reason.ITEM_UNKNOWN,
                List.of(argument));
        }
        selectors.require(scopeId, Selector.ITEM);
        Item target = items.byAddress(scopeId, number).orElse(null);
        if (target == null) {
            throw new WorklistException(
                WorklistException.Reason.ITEM_UNKNOWN,
                List.of(argument));
        }
        return target;
    }

    private Item require(UUID scopeId, UUID itemId) {
        return requireIn(scopeId, items.byId(itemId).orElse(null));
    }

    /**
     * The item, locked and read as it stands under the lock, or a typed
     * refusal. Every write that checks the item's conflict token loads it
     * here, so the comparison and the write are atomic (C10.2, C11.1).
     */
    private Item requireLocked(UUID scopeId, UUID itemId) {
        return requireIn(scopeId, items.lockById(itemId).orElse(null));
    }

    /**
     * @param item the item the id named; absent where it names none, which is
     *             refused like an item of another scope
     */
    private static Item requireIn(UUID scopeId, @Nullable Item item) {
        if (item == null || !item.scopeId.equals(scopeId)) {
            throw new WorklistException(
                WorklistException.Reason.ITEM_UNKNOWN,
                List.of());
        }
        return item;
    }

    /**
     * The item as the canonical field map — the one answer shape, used by the
     * reads AND by the comparison the writes make.
     *
     * <p>That reuse is the point rather than an economy. If the read answer
     * and the value a write compares against were built separately, the two
     * could disagree, and a write would report a change where a reader saw
     * none — which is the class of defect this domain exists against.
     *
     * <p>The declaration lookups are per item, through the persistence
     * context, so a query over a scope resolves each distinct declaration once
     * whatever the item count. A projection built from a join would be faster
     * and is not worth a second query path while there is no reading surface
     * to make it matter.
     */
    private Map<String, Object> project(Item item) {
        String scopeSlug = slugOf(item.scopeId);
        Set<ScopeUsage.Property> used = vocabulary.usages(item.scopeId);
        Optional<ItemStatus> status = vocabulary.statusByPk(item.statusPk);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Field.ID.canonicalName(), item.id);
        fields.put(Field.SCOPE.canonicalName(), scopeSlug);
        fields.put(Field.SELECTOR.canonicalName(), Selector.ITEM);
        fields.put(Field.NUMBER.canonicalName(), item.number);
        fields.put(Field.TITLE.canonicalName(), item.title);
        fields.put(Field.DESCRIPTION.canonicalName(), item.description);
        fields.put(Field.CRITERIA.canonicalName(), assertedCriteria(item, scopeSlug));
        fields.put(Field.PHASE.canonicalName(), item.phase().token());
        fields.put(Field.STATUS.canonicalName(), status.map(s -> s.name).orElse(null));
        fields.put(Field.PREDICATES.canonicalName(),
            status.map(s -> predicatesOf(item.phase(), s, used)).orElse(null));
        fields.put(Field.TYPE.canonicalName(),
            item.itemTypeId == null ? null : types.type(item.itemTypeId).name);
        fields.put(Field.SCHEMA_VERSION.canonicalName(),
            controlFields.versionNumberOf(item).orElse(null));
        fields.put(Field.VALUES.canonicalName(), controlFields.valuesOf(item));
        fields.put(Field.REFERENCES.canonicalName(), assertedReferences(item));
        fields.put(Field.RELATIONS.canonicalName(), assertedRelations(item, scopeSlug));
        // Active edges alone above, and a count of the cancelled ones of each
        // kind here; a read with the option answers the entries (REA-0011 D15).
        fields.put(Field.CANCELLED_REFERENCES_COUNT.canonicalName(),
            items.cancelledReferences(item).size());
        fields.put(Field.CANCELLED_RELATIONS_COUNT.canonicalName(),
            items.cancelledRelations(item).size());
        fields.put(Field.TAGS.canonicalName(), tagsOf(item));
        fields.put(Field.FULFILMENT.canonicalName(), fulfilmentOf(item, scopeSlug, Ledger.LATEST));
        fields.put(Field.ADDENDA.canonicalName(), addendaOf(item));
        fields.put(Field.MILESTONE_ID.canonicalName(), item.milestoneNumber);
        fields.put(Field.WORKSTREAM_ID.canonicalName(),
            workstreamTokenOf(item.scopeId, item.workstreamNumber).orElse(null));
        // The property core. A value an item does not carry is answered
        // absent, so an item from before the core arrived reads as it did; the
        // contributors are a list, and empty where there are none, as the tags.
        // Priority and severity are answered only in a scope that uses them
        // (DEC-0037 C5); a value the column holds elsewhere stays unanswered.
        fields.put(Field.CREATOR.canonicalName(), item.creator);
        fields.put(Field.CONTRIBUTOR.canonicalName(),
            item.contributor == null ? List.of() : List.copyOf(item.contributor));
        fields.put(Field.PARENT.canonicalName(),
            itemAddressOf(scopeSlug, item.parentNumber).orElse(null));
        fields.put(Field.PRIORITY.canonicalName(),
            used.contains(ScopeUsage.Property.PRIORITY) ? item.priority : null);
        fields.put(Field.SEVERITY.canonicalName(),
            used.contains(ScopeUsage.Property.SEVERITY) ? item.severity : null);
        fields.put(Field.DUE_DATE.canonicalName(),
            item.dueDate == null ? null : item.dueDate.toString());
        fields.put(Field.CLOSE_DATE.canonicalName(), item.closeDate);
        fields.put(Field.CREATED_AT.canonicalName(), item.createdAt);
        fields.put(Field.CHANGED_AT.canonicalName(), item.changedAt);
        fields.put(Field.CONFLICT_TOKEN.canonicalName(), item.conflictToken().orElse(null));
        return fields;
    }

    /**
     * The slug of a scope, from the platform's read contract, or the scope's
     * own id rendered as a slug when the access row is absent — e.g. a probe
     * scope written directly without publishing to {@code platform.scope_access}
     * — or the read contract is not granted to the runtime role in this
     * environment. The fallback keeps the read answer and the address-resolving
     * write path agreeing on what to spell in the scope position; two answers
     * to "what is the slug" would put the two halves of a round trip on
     * different addresses.
     */
    private String slugOf(UUID scopeId) {
        return scopeAccess.slugOf(scopeId).orElse(String.valueOf(scopeId));
    }

    /**
     * The predicates an item in this phase and this status answers, in the
     * order of TAR-0002 Annex A1 (TAR-0002 B3, DEC-0037 C5).
     *
     * <p>{@code closed}, {@code actionable} and {@code in_progress} always;
     * {@code successful} only where {@code closed} holds; {@code reviewed},
     * {@code approved} and {@code verified} only where the scope uses them.
     * {@code closed} and {@code in_progress} are a projection of the item's
     * phase -- {@code closed} holds exactly in the phase closed,
     * {@code in_progress} exactly in the phase in progress -- and the others
     * are declared on the status word. One the item does not answer is left
     * out of the object rather than answered false: false would say the scope
     * asked and the answer is no.
     */
    static Map<String, Object> predicatesOf(Phase phase, ItemStatus status,
            Set<ScopeUsage.Property> used) {
        boolean closed = phase == Phase.CLOSED;
        Map<String, Object> predicates = new LinkedHashMap<>();
        predicates.put(ItemFields.CLOSED, closed);
        if (closed) {
            predicates.put(ItemFields.SUCCESSFUL, status.successful);
        }
        predicates.put(ItemFields.ACTIONABLE, status.actionable);
        predicates.put(ItemFields.IN_PROGRESS, phase == Phase.IN_PROGRESS);
        if (used.contains(ScopeUsage.Property.REVIEWED)) {
            predicates.put(ScopeUsage.Property.REVIEWED.token(), status.reviewed);
        }
        if (used.contains(ScopeUsage.Property.APPROVED)) {
            predicates.put(ScopeUsage.Property.APPROVED.token(), status.approved);
        }
        if (used.contains(ScopeUsage.Property.VERIFIED)) {
            predicates.put(ScopeUsage.Property.VERIFIED.token(), status.verified);
        }
        return Collections.unmodifiableMap(predicates);
    }

    /** The token of a workstream in a scope, if it has one. */
    private Optional<String> workstreamTokenOf(UUID scopeId, @Nullable Long workstreamNumber) {
        if (workstreamNumber == null) {
            return Optional.empty();
        }
        return workstreamRepository.findByNumber(scopeId, workstreamNumber)
            .map(workstream -> workstream.token);
    }

    /** The asserted pointers, in the reader's order. */
    private List<Map<String, Object>> assertedReferences(Item item) {
        List<Map<String, Object>> answer = new ArrayList<>();
        for (ItemReference reference : items.assertedReferences(item)) {
            // Unmodifiable rather than Map.copyOf, because the label is
            // optional and Map.copyOf refuses a null value. The read answer
            // and the normalised write value have to be the same shape or the
            // comparison behind "a write that changes nothing writes nothing"
            // compares two different things.
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(ItemFields.LABEL, reference.label);
            entry.put(ItemFields.TARGET, reference.target);
            answer.add(Collections.unmodifiableMap(entry));
        }
        return List.copyOf(answer);
    }

    /**
     * The living acceptance criteria, by identifier, each as its complete
     * address and its text: the entry form a write takes back, so a read
     * answer sent back as it came compares equal. A withdrawn criterion is
     * not answered; an item without criteria answers an empty list, as it
     * answers its references.
     */
    private List<Map<String, Object>> assertedCriteria(Item item, String scopeSlug) {
        List<ItemCriterion> asserted = items.assertedCriteria(item);
        if (asserted.isEmpty()) {
            return List.of();
        }
        String itemAddress = addressOf(item, scopeSlug);
        List<Map<String, Object>> answer = new ArrayList<>(asserted.size());
        for (ItemCriterion criterion : asserted) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(ItemFields.ADDRESS, ItemFields.criterionAddress(itemAddress, criterion.number));
            entry.put(ItemFields.CRITERION_TEXT, criterion.text);
            answer.add(Collections.unmodifiableMap(entry));
        }
        return List.copyOf(answer);
    }

    /**
     * The fulfilment ledger as an answer carries it: the latest entry per
     * criterion and instance, or every entry in booking order; an empty list
     * where nothing is booked, as the item answers its criteria.
     *
     * <p>Each entry names its criterion by the complete address the item
     * answers it under, and carries whether it was booked after the item's
     * current {@code close_date}: derived here from the two times and stored
     * nowhere, so the entries are marked against the date the item carries
     * now.
     */
    private List<Map<String, Object>> fulfilmentOf(Item item, String scopeSlug, Ledger ledger) {
        List<ItemFulfilment> booked = items.fulfilmentOf(item);
        if (booked.isEmpty()) {
            return List.of();
        }
        String itemAddress = addressOf(item, scopeSlug);
        List<ItemFulfilment> answered = ledger == Ledger.ALL ? booked : ItemFields.latest(booked);
        List<Map<String, Object>> answer = new ArrayList<>(answered.size());
        for (ItemFulfilment entry : answered) {
            Map<String, Object> rendered = new LinkedHashMap<>();
            rendered.put(ItemFields.LEDGER_CRITERION,
                ItemFields.criterionAddress(itemAddress, entry.criterionNumber));
            rendered.put(ItemFields.LEDGER_INSTANCE, entry.instance);
            rendered.put(ItemFields.LEDGER_STATUS, entry.status);
            rendered.put(ItemFields.LEDGER_EVIDENCE, entry.evidence);
            rendered.put(ItemFields.LEDGER_ACTOR, entry.actor);
            rendered.put(ItemFields.LEDGER_BOOKED_AT, entry.bookedAt);
            rendered.put(ItemFields.LEDGER_AFTER_CLOSE, ItemFields.afterClose(entry, item.closeDate));
            answer.add(Collections.unmodifiableMap(rendered));
        }
        return List.copyOf(answer);
    }

    /**
     * The addenda of the item in the order they were written, each with its
     * {@code text}, {@code author}, {@code delegated_identity} and
     * {@code written_at}; an empty list where there are none, as the item
     * answers its criteria. A delegated identity the row does not carry is
     * left out of the entry rather than answered empty (C6.5), so that a read
     * answer sent back through a transport that drops an absent member still
     * compares equal.
     */
    private List<Map<String, Object>> addendaOf(Item item) {
        List<ItemAddendum> written = items.addendaOf(item);
        if (written.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> answer = new ArrayList<>(written.size());
        for (ItemAddendum addendum : written) {
            Map<String, Object> rendered = new LinkedHashMap<>();
            rendered.put(ItemFields.ADDENDUM_TEXT, addendum.text);
            rendered.put(ItemFields.ADDENDUM_AUTHOR, addendum.author);
            if (addendum.delegatedIdentity != null) {
                rendered.put(ItemFields.ADDENDUM_DELEGATED_IDENTITY, addendum.delegatedIdentity);
            }
            rendered.put(ItemFields.ADDENDUM_WRITTEN_AT, addendum.writtenAt);
            answer.add(Collections.unmodifiableMap(rendered));
        }
        return List.copyOf(answer);
    }

    /**
     * The asserted edges only. A withdrawn edge is history, not a relation.
     *
     * <p>Sorted by the repository, in the same order the caller-facing
     * normalisation uses, so that a read answer sent straight back compares
     * equal rather than looking like a reordering.
     */
    private List<Map<String, Object>> assertedRelations(Item item, String scopeSlug) {
        List<Map<String, Object>> answer = new ArrayList<>();
        for (ItemRelation relation : items.assertedRelations(item)) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(ItemFields.TYPE, relationTypeNameOf(relation.relationTypePk).orElse(null));
            entry.put(ItemFields.ITEM, itemAddressOf(scopeSlug, relation.toItemNumber).orElse(null));
            answer.add(Collections.unmodifiableMap(entry));
        }
        return List.copyOf(answer);
    }

    /**
     * The cancelled references, by the place each last held in the list, each
     * as its entry form with its end: {@code label} where it carries one,
     * {@code target}, and {@code ended_at}, {@code ended_by} and
     * {@code end_reason} where the row records them. A value the row does not
     * record is left out of the entry rather than answered empty (C6.5), so
     * that a read answer sent back through a transport that drops an absent
     * member still compares equal.
     */
    private List<Map<String, Object>> cancelledReferences(Item item) {
        List<Map<String, Object>> answer = new ArrayList<>();
        for (ItemReference reference : items.cancelledReferences(item)) {
            Map<String, Object> entry = new LinkedHashMap<>();
            if (reference.label != null) {
                entry.put(ItemFields.LABEL, reference.label);
            }
            entry.put(ItemFields.TARGET, reference.target);
            putEnd(entry, reference.endedAt, reference.endedBy, reference.endReason);
            answer.add(Collections.unmodifiableMap(entry));
        }
        return List.copyOf(answer);
    }

    /**
     * The cancelled relations, in the order of the active ones, each as
     * {@code type} and {@code item} with its end, as
     * {@link #cancelledReferences}.
     */
    private List<Map<String, Object>> cancelledRelations(Item item, String scopeSlug) {
        List<Map<String, Object>> answer = new ArrayList<>();
        for (ItemRelation relation : items.cancelledRelations(item)) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(ItemFields.TYPE, relationTypeNameOf(relation.relationTypePk).orElse(null));
            entry.put(ItemFields.ITEM, itemAddressOf(scopeSlug, relation.toItemNumber).orElse(null));
            putEnd(entry, relation.endedAt, relation.endedBy, relation.endReason);
            answer.add(Collections.unmodifiableMap(entry));
        }
        return List.copyOf(answer);
    }

    /** The end values of a cancelled row that it records, each under its own key. */
    private static void putEnd(Map<String, Object> entry, java.time.@Nullable Instant endedAt,
            @Nullable String endedBy, @Nullable String endReason) {
        if (endedAt != null) {
            entry.put(ItemFields.ENDED_AT, endedAt);
        }
        if (endedBy != null) {
            entry.put(ItemFields.ENDED_BY, endedBy);
        }
        if (endReason != null) {
            entry.put(ItemFields.END_REASON, endReason);
        }
    }

    /**
     * The tokens of the tags the item carries, ascending, withdrawn ones
     * included.
     *
     * <p>The assignments are this schema's and the tokens the platform's, so
     * the view is read only where the item carries a tag at all: an item
     * without one answers its empty list from this schema alone.
     */
    private List<String> tagsOf(Item item) {
        List<UUID> attached = tags.attachedTo(item.scopeId, item.number);
        return attached.isEmpty() ? List.of() : List.copyOf(tags.tokensOf(attached));
    }

    /** The display name of a declared relation type, if it has one. */
    private Optional<String> relationTypeNameOf(@Nullable Long typePk) {
        if (typePk == null) {
            return Optional.empty();
        }
        return vocabulary.relationTypeByPk(typePk).map(type -> type.name);
    }

    /**
     * The canonical address of an item as {@code worklist://<slug>/item/<number>},
     * empty when either half is unavailable. An edge holds the other item's
     * number (ADR-0042), and an edge cannot leave its scope, so the address
     * needs no lookup.
     */
    private static Optional<String> itemAddressOf(@Nullable String scopeSlug,
            @Nullable Long toItemNumber) {
        if (toItemNumber == null || scopeSlug == null) {
            return Optional.empty();
        }
        return Optional.of("worklist://" + scopeSlug + "/" + Selector.ITEM + "/" + toItemNumber);
    }
}

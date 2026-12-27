/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Turning a caller's values into the shape the store compares and stores, and
 * back.
 *
 * <p>Separate from {@link ItemService} because none of it needs a database, and
 * because the comparison below is the mechanism behind two guarantees at once
 * — that a write changing nothing writes nothing, and that a read answer sent
 * straight back is accepted rather than silently discarded. Both rest on
 * being able to say whether two values are the same value, so that question
 * gets one implementation and one place to be wrong in.
 *
 * <h2>Why the multi-valued fields are normalised</h2>
 *
 * {@code relations} is a SET: an edge is asserted or it is not, and listing
 * it twice or in another order says nothing different. {@code references} is
 * a LIST — its order is the reader's order and is part of the value — but two
 * entries that differ only in a trailing space are the same entry.
 *
 * <p>Without normalisation, re-sending a read answer whose list came back in
 * another order would look like a change, and the item would take a new
 * modification date and a rotated conflict token for a write that changed
 * nothing — which is the exact defect this domain was built against, arriving
 * by a different road.
 */
final class ItemFields {

    /** The key of the optional display text of a reference entry. */
    static final String LABEL = "label";
    /** The key of the pointer itself. Positioned, never followed. */
    static final String TARGET = "target";
    /** The key of a relation entry's declared type, as its identity. */
    static final String TYPE = "type";
    /** The key of a relation entry's other end, as its identity. */
    static final String ITEM = "item";

    /** The key of a criterion entry's own address, which carries its identifier. */
    static final String ADDRESS = "address";
    /** The key of a criterion entry's text. */
    static final String CRITERION_TEXT = "text";
    /** The segment of a criterion's address beneath its item (D14). */
    static final String CRITERION = "criterion";

    /** The arguments of {@code book}, as a refusal of it names them. */
    static final String INSTANCE = "instance";
    static final String ENTRIES = "entries";

    /** The members of an entry of the fulfilment ledger, booked and answered. */
    static final String LEDGER_CRITERION = "criterion";
    static final String LEDGER_STATUS = "status";
    static final String LEDGER_EVIDENCE = "evidence";
    static final String LEDGER_INSTANCE = "instance";
    static final String LEDGER_ACTOR = "actor";
    static final String LEDGER_BOOKED_AT = "booked_at";
    static final String LEDGER_AFTER_CLOSE = "after_close";

    /**
     * The argument of {@code addendum}, as a refusal of it names it, and the
     * members of an addendum as an item answers it.
     */
    static final String ADDENDUM_TEXT = "text";
    static final String ADDENDUM_AUTHOR = "author";
    static final String ADDENDUM_DELEGATED_IDENTITY = "delegated_identity";
    static final String ADDENDUM_WRITTEN_AT = "written_at";

    /**
     * The members a cancelled reference or relation carries beside its own
     * (REA-0011 D15): when it ended, who ended it, and why.
     */
    static final String ENDED_AT = "ended_at";
    static final String ENDED_BY = "ended_by";
    static final String END_REASON = "end_reason";

    /** The keys of the predicates every scope answers (TAR-0002 Annex A1). */
    static final String CLOSED = "closed";
    static final String SUCCESSFUL = "successful";
    static final String ACTIONABLE = "actionable";
    static final String IN_PROGRESS = "in_progress";

    /**
     * A string that looks like a UUID.
     *
     * <p>Sprint 180.4 fixes the wire form of the four caller-facing declared
     * values — status, milestone, workstream and relation-type — to a NAME, a
     * NUMBER, a TOKEN, and a NAME respectively. A UUID in any of those fields
     * is a caller writing the platform's own identity, which is not something
     * that ever appears in a read answer any more; refusing it here as a form
     * error names the field and the shape that was expected, rather than
     * cascading into an undeclared-value refusal that reads as "the row is
     * missing" when the real problem is the shape of the argument.
     */
    static final Pattern UUID_SHAPE = Pattern.compile(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** Whether the rendered form of a value looks like a UUID. */
    static boolean looksLikeUuid(@Nullable Object raw) {
        if (raw == null) {
            return false;
        }
        return UUID_SHAPE.matcher(String.valueOf(raw)).matches();
    }

    /**
     * Refuse a caller value that renders as a UUID where a declared value is
     * named by its name, number or token.
     *
     * @param argument the declared argument path the value arrived on, which
     *                 the refusal names in place of the value (DEC-0043 R18)
     * @param value    the value, already normalised to text
     */
    static void refuseUuidShape(String argument, Object value) {
        if (!looksLikeUuid(value)) {
            return;
        }
        throw new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(argument));
    }

    /** The value set of {@code priority}, from the standard (DEC-0037 C3). */
    static final List<String> PRIORITIES = List.of("high", "medium", "low", "unassigned");

    /** The value set of {@code severity}, from the standard (DEC-0037 C3). */
    static final List<String> SEVERITIES =
        List.of("blocker", "critical", "major", "normal", "minor", "unassigned");

    /**
     * The form of a calendar day on the wire: four digits of the year, two of
     * the month and two of the day, joined by hyphens, and nothing around them.
     */
    private static final Pattern DAY_FORM = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    /**
     * A text as a calendar day of the form {@code YYYY-MM-DD}; empty for any
     * other text.
     *
     * <p>Read as it was written, never repaired: a blank around it, a month or
     * a day of one digit, another separator, a day the calendar does not have
     * ({@code 2026-02-30}) and the year 0000, which the store's date type does
     * not hold, are each no day. One reading for the due date an item carries
     * and for the bounds a listing of items takes, so that a day written to an
     * item is found by the same day in a filter.
     */
    static Optional<LocalDate> calendarDay(String text) {
        if (!DAY_FORM.matcher(text).matches()) {
            return Optional.empty();
        }
        try {
            LocalDate day = LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE);
            return day.getYear() < 1 ? Optional.empty() : Optional.of(day);
        } catch (DateTimeParseException noDay) {
            return Optional.empty();
        }
    }

    /**
     * A caller's due date: the day, or empty where the caller gave the empty
     * string, which removes the day an item carries as it removes its
     * priority.
     *
     * @throws WorklistException {@code INVALID_VALUE} naming the field for a
     *                           value that is no text, or text that is no
     *                           calendar day of the form {@code YYYY-MM-DD}
     */
    static Optional<LocalDate> dueDate(Field field, Object raw) {
        if (text(field, raw).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(calendarDay(raw.toString()).orElseThrow(() -> new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(field.path()))));
    }

    /** The most contributors one item names. */
    static final int CONTRIBUTORS_MAX = 50;

    /** The longest identity a contributor entry may be. */
    static final int CONTRIBUTOR_LENGTH_MAX = 255;

    private ItemFields() {
    }

    /**
     * A caller's value of a field with a fixed value set: the value, empty
     * where the caller gave the empty absence, or a refusal naming the field
     * for anything outside the set.
     */
    static Optional<String> oneOf(Field field, List<String> values, @Nullable Object raw) {
        Optional<String> given = text(field, raw);
        if (given.isPresent() && !values.contains(given.get())) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(field.path()));
        }
        return given;
    }

    /**
     * The contributors as the column holds them: the identities in the
     * caller's order, trimmed and distinct; an empty list where none is
     * given.
     *
     * <p>An identity is a string of at most {@link #CONTRIBUTOR_LENGTH_MAX}
     * characters, not blank, and a list holds at most
     * {@link #CONTRIBUTORS_MAX}. Which identities the platform knows is the
     * platform's to say and not this service's, so an identity is taken as
     * given.
     */
    static List<String> contributors(@Nullable Object raw) {
        List<String> out = new ArrayList<>();
        for (Object element : elements(Field.CONTRIBUTOR, raw)) {
            if (!(element instanceof CharSequence)) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.CONTRIBUTOR.path()));
            }
            String identity = element.toString().trim();
            if (identity.isEmpty() || identity.length() > CONTRIBUTOR_LENGTH_MAX) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.CONTRIBUTOR.path()));
            }
            if (!out.contains(identity)) {
                out.add(identity);
            }
        }
        if (out.size() > CONTRIBUTORS_MAX) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(Field.CONTRIBUTOR.path()));
        }
        return List.copyOf(out);
    }

    /**
     * A caller's value as text, if it carries any.
     *
     * <p>An empty or blank string is no text. A Markdown cell cannot tell the
     * two apart and so needed a filler token; here they are the same absence,
     * and accepting both spellings of it would mean two rows that differ only
     * in which spelling of "nothing" they carry.
     */
    static Optional<String> text(Field field, @Nullable Object raw) {
        if (raw == null) {
            return Optional.empty();
        }
        if (!(raw instanceof CharSequence)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(field.path()));
        }
        String value = raw.toString().trim();
        return value.isEmpty() ? Optional.empty() : Optional.of(value);
    }

    /**
     * A caller's value as a set of tokens: sorted, distinct, never null.
     *
     * <p>Accepts a collection or an array, because a caller that read the
     * answer back out of JSON has a list and one that read it out of the
     * entity has an array, and refusing either would make the round trip
     * depend on which route the value took.
     */
    static List<String> tokens(Field field, @Nullable Object raw) {
        List<String> out = new ArrayList<>(rawTokens(field, raw));
        out.sort(Comparator.naturalOrder());
        return List.copyOf(out);
    }

    /**
     * A caller's value as a sequence of tokens: distinct, and in the order
     * they were given.
     *
     * <p>The counterpart of {@link #tokens(Field, Object)}, which sorts
     * because what it normalises is a SET. Here the order is the value — an
     * iteration's membership sequence is what it is because of the order —
     * so sorting it would destroy the thing being written.
     */
    static List<String> tokensInOrder(Field field, @Nullable Object raw) {
        return List.copyOf(rawTokens(field, raw));
    }

    /**
     * The reference list as entries: label and target, in the caller's order.
     *
     * <p>The order is preserved and is NOT normalised away: it is the reader's
     * order and is part of what was written. What is normalised is each entry
     * — a blank label is the same absence as no label — so that a round trip
     * through JSON compares equal to what came out of the store.
     */
    static List<Map<String, Object>> references(@Nullable Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object element : elements(Field.REFERENCES, raw)) {
            Map<?, ?> entry = entry(Field.REFERENCES, element);
            String target = text(Field.REFERENCES, entry.get(TARGET))
                .orElseThrow(() -> new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.REFERENCES.path())));
            // An ordinary unmodifiable map rather than Map.copyOf: the label
            // is optional, and Map.copyOf refuses a null value outright. An
            // entry with no label would raise from inside the normalisation,
            // which reads as a broken conversion rather than as the absent
            // label it actually is.
            Map<String, Object> normalised = new LinkedHashMap<>();
            normalised.put(LABEL, text(Field.REFERENCES, entry.get(LABEL)).orElse(null));
            normalised.put(TARGET, target);
            out.add(Collections.unmodifiableMap(normalised));
        }
        return List.copyOf(out);
    }

    /**
     * How a wanted reference list meets the living one, matched by content
     * (REA-0011 D15).
     *
     * @param kept      per position of the wanted list, the index of the
     *                  living entry that stands there, or {@code -1} where
     *                  the position takes a new entry
     * @param cancelled the indices of the living entries the wanted list
     *                  leaves out, ascending
     */
    record ReferencePlan(List<Integer> kept, List<Integer> cancelled) {

        /**
         * Whether the wanted list keeps every living entry where it stands and
         * only adds behind them: the one change an item in progress takes.
         */
        boolean appendsOnly() {
            for (int position = 0; position < kept.size(); position++) {
                int index = kept.get(position);
                if (index != (position < livingCount() ? position : -1)) {
                    return false;
                }
            }
            return cancelled.isEmpty();
        }

        /** How many living entries the plan was made against. */
        private int livingCount() {
            return (int) kept.stream().filter(index -> index >= 0).count() + cancelled.size();
        }
    }

    /**
     * Matches a wanted reference list against the living one by content, the
     * label and the target together.
     *
     * <p>Each wanted entry, in order, takes the first living entry of the same
     * content that no earlier position took; one with no such entry is new.
     * A living entry no position took is cancelled. So an entry is never
     * rewritten into another: a changed label or target is the old entry
     * cancelled and a new one written. Both lists are in the normalised form
     * of {@link #references}.
     */
    static ReferencePlan referencePlan(List<Map<String, Object>> living,
            List<Map<String, Object>> wanted) {
        boolean[] taken = new boolean[living.size()];
        List<Integer> kept = new ArrayList<>(wanted.size());
        for (Map<String, Object> entry : wanted) {
            int match = -1;
            for (int index = 0; index < living.size() && match < 0; index++) {
                if (!taken[index] && living.get(index).equals(entry)) {
                    match = index;
                }
            }
            if (match >= 0) {
                taken[match] = true;
            }
            kept.add(match);
        }
        List<Integer> cancelled = new ArrayList<>();
        for (int index = 0; index < living.size(); index++) {
            if (!taken[index]) {
                cancelled.add(index);
            }
        }
        return new ReferencePlan(List.copyOf(kept), List.copyOf(cancelled));
    }

    /**
     * One entry of the criteria a write gives.
     *
     * @param number the identifier the entry names; absent for a new
     *               criterion, which the service gives the next identifier
     * @param text   what the criterion says, trimmed, never blank
     */
    record CriterionEntry(@Nullable Long number, String text) {
    }

    /**
     * The criteria a write gives, as entries in the caller's order.
     *
     * <p>An entry is the form a read answers: {@code address} and
     * {@code text}, and no other member, because a criterion carries its text
     * and nothing else (D14). The text is required and is not blank. The
     * address is optional; where it is given it is the complete address of a
     * criterion of THIS item, {@code <item address>/criterion/<k>} with
     * {@code k} a positive number spelled as the service spells it, and no
     * two entries name the same one. Every departure is
     * {@code INVALID_VALUE} naming the field. Whether the item carries a
     * living criterion of that number needs the store and is asked by the
     * domain.
     *
     * @param itemAddress the complete address of the item being written,
     *                    {@code worklist://<scope>/item/<n>}
     */
    static List<CriterionEntry> criteria(@Nullable Object raw, String itemAddress) {
        String prefix = itemAddress + "/" + CRITERION + "/";
        List<CriterionEntry> out = new ArrayList<>();
        List<Long> named = new ArrayList<>();
        for (Object element : elements(Field.CRITERIA, raw)) {
            Map<?, ?> entry = entry(Field.CRITERIA, element);
            for (Object key : entry.keySet()) {
                if (!ADDRESS.equals(key) && !CRITERION_TEXT.equals(key)) {
                    throw criteriaRefusal();
                }
            }
            String text = text(Field.CRITERIA, entry.get(CRITERION_TEXT)).orElseThrow(ItemFields::criteriaRefusal);
            Long number = null;
            Object address = entry.get(ADDRESS);
            if (address != null) {
                number = criterionNumber(address, prefix);
                if (named.contains(number)) {
                    throw criteriaRefusal();
                }
                named.add(number);
            }
            out.add(new CriterionEntry(number, text));
        }
        return List.copyOf(out);
    }

    /**
     * The identifier a criterion address names beneath the given item, or a
     * refusal: the address must be the item's own, followed by the number in
     * the spelling an answer carries (no sign, no leading zero).
     */
    private static long criterionNumber(Object address, String prefix) {
        if (!(address instanceof CharSequence)) {
            throw criteriaRefusal();
        }
        String given = address.toString();
        if (!given.startsWith(prefix)) {
            throw criteriaRefusal();
        }
        String rest = given.substring(prefix.length());
        long number;
        try {
            number = Long.parseLong(rest);
        } catch (NumberFormatException notANumber) {
            throw criteriaRefusal();
        }
        if (number < 1 || !String.valueOf(number).equals(rest)) {
            throw criteriaRefusal();
        }
        return number;
    }

    /**
     * The identifier the next new criterion of an item gets: one after the
     * highest the item ever issued, withdrawn criteria counted, so that no
     * identifier is issued twice (D14). The first is 1.
     *
     * @param every every criterion the item holds, asserted and withdrawn
     */
    static long nextCriterionNumber(Collection<ItemCriterion> every) {
        long highest = 0;
        for (ItemCriterion criterion : every) {
            highest = Math.max(highest, criterion.number);
        }
        return highest + 1;
    }

    /** The complete address of criterion {@code k} beneath an item's address (D14). */
    static String criterionAddress(String itemAddress, long number) {
        return itemAddress + "/" + CRITERION + "/" + number;
    }

    private static WorklistException criteriaRefusal() {
        return new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(Field.CRITERIA.path()));
    }

    /**
     * One entry of a booking.
     *
     * @param criterion the identifier {@code k} the entry names beneath the item
     * @param status    one of {@link ItemFulfilment#STATUSES}
     * @param evidence  the evidence reference, trimmed, never blank
     */
    record BookingEntry(long criterion, String status, String evidence) {
    }

    /**
     * The entries of a booking, in the caller's order.
     *
     * <p>A list of at least one entry, each an object of exactly
     * {@code criterion}, {@code status} and {@code evidence}. The criterion is
     * named in the form an item answers its criteria, the complete address
     * {@code <item address>/criterion/<k>}, or as the number {@code k} alone;
     * no two entries of one booking name the same one. The status is one of
     * {@code met}, {@code not_met} and {@code not_applicable}, the platform's
     * values and no scope's. The evidence reference is checked as a reference
     * target is: text, not blank, never resolved. Every departure is
     * {@code INVALID_VALUE} naming {@code entries}, and nothing of the booking
     * is written. Whether the item ever issued the identifier needs the store
     * and is asked by the domain.
     *
     * @param itemAddress the complete address of the item booked against,
     *                    {@code worklist://<scope>/item/<n>}
     */
    static List<BookingEntry> booking(@Nullable Object raw, String itemAddress) {
        if (!(raw instanceof Collection<?> given) || given.isEmpty()) {
            throw bookingRefusal(ENTRIES);
        }
        String prefix = itemAddress + "/" + CRITERION + "/";
        List<BookingEntry> out = new ArrayList<>();
        for (Object element : given) {
            BookingEntry entry = bookingEntry(element, prefix);
            if (out.stream().anyMatch(booked -> booked.criterion() == entry.criterion())) {
                throw bookingRefusal(ENTRIES);
            }
            out.add(entry);
        }
        return List.copyOf(out);
    }

    /**
     * One entry of a booking: an object of exactly {@code criterion},
     * {@code status} and {@code evidence}, each in its form, or the refusal
     * naming {@code entries}.
     */
    private static BookingEntry bookingEntry(Object element, String prefix) {
        if (!(element instanceof Map<?, ?> entry)
                || !List.of(LEDGER_CRITERION, LEDGER_STATUS, LEDGER_EVIDENCE)
                    .containsAll(entry.keySet())) {
            throw bookingRefusal(ENTRIES);
        }
        Object status = entry.get(LEDGER_STATUS);
        if (!(status instanceof CharSequence)
                || !ItemFulfilment.STATUSES.contains(status.toString())) {
            throw bookingRefusal(ENTRIES);
        }
        return new BookingEntry(bookedCriterion(entry.get(LEDGER_CRITERION), prefix),
            status.toString(), reference(ENTRIES, entry.get(LEDGER_EVIDENCE)));
    }

    /**
     * A reference a booking names -- an instance address, an evidence
     * reference -- checked as a reference target is: text, trimmed, not
     * blank. It is positioned and never followed: the service does not
     * resolve it and does not know the service it points into.
     *
     * @param argument the argument a refusal names
     */
    static String reference(String argument, @Nullable Object raw) {
        if (!(raw instanceof CharSequence given)) {
            throw bookingRefusal(argument);
        }
        String value = given.toString().trim();
        if (value.isEmpty()) {
            throw bookingRefusal(argument);
        }
        return value;
    }

    /**
     * The identifier an entry names: the number {@code k}, from 1, or the
     * complete address of a criterion of this item, in the spelling an answer
     * carries.
     */
    private static long bookedCriterion(@Nullable Object raw, String prefix) {
        if (raw instanceof Integer || raw instanceof Long) {
            long number = ((Number) raw).longValue();
            if (number < 1) {
                throw bookingRefusal(ENTRIES);
            }
            return number;
        }
        if (raw instanceof CharSequence address) {
            String given = address.toString();
            if (!given.startsWith(prefix)) {
                throw bookingRefusal(ENTRIES);
            }
            String rest = given.substring(prefix.length());
            try {
                long number = Long.parseLong(rest);
                if (number >= 1 && String.valueOf(number).equals(rest)) {
                    return number;
                }
            } catch (NumberFormatException notANumber) {
                // Refused below, as every other spelling that names no criterion.
            }
        }
        throw bookingRefusal(ENTRIES);
    }

    /**
     * The latest entry per criterion and instance, by criterion and then by
     * instance.
     *
     * <p>Latest by the order the ledger is read in -- booking time, then the
     * row's surrogate where two share an instant -- so of two entries for one
     * criterion and instance the later booking holds, and of two booked at
     * the same instant the one the store took second.
     *
     * @param inBookingOrder every entry of one item, in booking order
     */
    static List<ItemFulfilment> latest(List<ItemFulfilment> inBookingOrder) {
        Map<String, ItemFulfilment> latest = new LinkedHashMap<>();
        for (ItemFulfilment entry : inBookingOrder) {
            latest.put(entry.criterionNumber + "\n" + entry.instance, entry);
        }
        List<ItemFulfilment> out = new ArrayList<>(latest.values());
        out.sort(Comparator.<ItemFulfilment>comparingLong(entry -> entry.criterionNumber)
            .thenComparing(entry -> entry.instance));
        return List.copyOf(out);
    }

    /**
     * Whether an entry was booked after the item closed: derived from the two
     * times at the read and stored nowhere. An item without a
     * {@code close_date} marks no entry.
     *
     * @param closeDate the item's current {@code close_date}; absent where it
     *                  carries none
     */
    static boolean afterClose(ItemFulfilment entry, java.time.@Nullable Instant closeDate) {
        return closeDate != null && entry.bookedAt.isAfter(closeDate);
    }

    private static WorklistException bookingRefusal(String argument) {
        return new WorklistException(WorklistException.Reason.INVALID_VALUE, List.of(argument));
    }

    /**
     * The relation set as entries: the declared type as its display NAME, the
     * other end as its canonical ADDRESS, both carried unchanged, sorted and
     * distinct.
     *
     * <p>Sorted because it is a set and its order carries nothing. Without
     * that, a caller re-sending a read answer would present the same edges in
     * another order and the comparison would report a change nobody made.
     *
     * <p><strong>Neither the type nor the item is resolved here.</strong> The
     * lookup — name to relation-type row, address to item row — needs the
     * scope, which this class does not have. The domain resolves each entry
     * as it applies the set, and this method only turns the caller's value
     * into the shape the domain reads: two strings per entry, in a stable
     * order.
     */
    static List<Map<String, Object>> relations(@Nullable Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object element : elements(Field.RELATIONS, raw)) {
            Map<?, ?> entry = entry(Field.RELATIONS, element);
            Optional<String> type = text(Field.RELATIONS, entry.get(TYPE));
            Optional<String> item = text(Field.RELATIONS, entry.get(ITEM));
            if (type.isEmpty() || item.isEmpty()) {
                throw new WorklistException(
                    WorklistException.Reason.INVALID_VALUE,
                    List.of(Field.RELATIONS.path()));
            }
            refuseUuidShape(Field.RELATIONS.path(), type.get());
            refuseUuidShape(Field.RELATIONS.path(), item.get());
            Map<String, Object> normalised = new LinkedHashMap<>();
            normalised.put(TYPE, type.get());
            normalised.put(ITEM, item.get());
            Map<String, Object> frozen = Map.copyOf(normalised);
            if (!out.contains(frozen)) {
                out.add(frozen);
            }
        }
        out.sort(Comparator
            .comparing((Map<String, Object> e) -> String.valueOf(e.get(ITEM)))
            .thenComparing(e -> String.valueOf(e.get(TYPE))));
        return List.copyOf(out);
    }

    /**
     * The control fields a write names under {@code fields.values}, by field
     * name, in the order given; a field given as {@code null} is one the write
     * does not name (C7.4). Empty where the write names none.
     *
     * @throws WorklistException {@code INVALID_VALUE} naming {@code fields.values}
     *                           for a value that is no object
     */
    static Map<String, Object> values(@Nullable Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> given)) {
            throw new WorklistException(
                WorklistException.Reason.INVALID_VALUE,
                List.of(Field.VALUES.path()));
        }
        Map<String, Object> values = new LinkedHashMap<>();
        given.forEach((name, value) -> {
            if (value != null) {
                values.put(String.valueOf(name), value);
            }
        });
        return Collections.unmodifiableMap(values);
    }

    /**
     * Whether a caller's value is the value already held.
     *
     * <p>Read-only fields are compared as text. A caller echoing a read
     * answer back may have carried a uuid through JSON as a string and an
     * instant as its ISO form, and treating those as different values would
     * turn every honest round trip into a refusal.
     *
     * <p>Two maps are compared as maps, so an object such as
     * {@code predicates} that comes back with its members in another order
     * is still the value held.
     */
    static boolean unchangedAsText(@Nullable Object current, @Nullable Object incoming) {
        if (current instanceof Map<?, ?> held && incoming instanceof Map<?, ?> given) {
            return held.equals(given);
        }
        return Objects.equals(
            current == null ? null : String.valueOf(current),
            incoming == null ? null : String.valueOf(incoming));
    }

    /** A collection or an array as elements, or a refusal naming the field. */
    private static Collection<?> elements(Field field, @Nullable Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw instanceof Collection<?> collection) {
            return collection;
        }
        if (raw instanceof Object[] array) {
            return List.of(array);
        }
        throw new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(field.path()));
    }

    /** One entry of a composite list, as a map. */
    private static Map<?, ?> entry(Field field, Object element) {
        if (element instanceof Map<?, ?> map) {
            return map;
        }
        throw new WorklistException(
            WorklistException.Reason.INVALID_VALUE,
            List.of(field.path()));
    }

    /** The distinct, trimmed, non-empty renderings of a caller's collection. */
    private static List<String> rawTokens(Field field, @Nullable Object raw) {
        List<String> out = new ArrayList<>();
        for (Object element : elements(field, raw)) {
            // Rendered rather than type-checked, unlike a scalar field. A
            // caller echoing a read answer back may hold the elements as
            // uuids or as the strings they became in transit, and refusing
            // one of those would make the round trip depend on which route
            // the value took.
            String token = element == null ? null : String.valueOf(element).trim();
            if (token != null && !token.isEmpty() && !out.contains(token)) {
                out.add(token);
            }
        }
        return out;
    }
}

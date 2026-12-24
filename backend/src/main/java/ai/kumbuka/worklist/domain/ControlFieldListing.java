/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.ItemRepository;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

/**
 * What a listing of items filters and sorts by when it names a control field
 * as {@code fields.<name>} (REA-0019 D7, D9; REA-0026 D16; DEC-0056/C21 to
 * C23): the name read against the declarations of the scope's item types, the
 * value read in the type of each field of that name, and the column a sort
 * walks.
 *
 * <h2>Each item in the type of its own field</h2>
 *
 * The key names, on each item, the field of that name the version of the item
 * declares. A filter is therefore one alternative per version that declares
 * the name and whose field can read the value: the item must be of that
 * version, and its value in force of that field -- or a member of its list in
 * force, for a field marked many -- must equal the value read in the field's
 * type. An item whose version declares no field of the name, or holds no value
 * of it, matches no alternative. A name two item types declare with different
 * types is compared on each item in the type of its own field, never refused.
 *
 * <h2>What is refused</h2>
 *
 * A name no version of an item type of the scope declares is {@code
 * PREDICATE_UNKNOWN}, naming the argument {@code filter} and the filters the
 * view accepts, the declared fields among them, never the name sent -- a name
 * declared only as a member of a record is such a name, and no member is
 * among the names accepted; a value no declaring field can read is {@code
 * ARGUMENT_INVALID} naming {@code filter.fields.<name>} -- a number the store's
 * NUMERIC cannot hold is read by no field of the type number -- and a field with
 * members declared under it reads none, since nothing of a record is
 * projected (REA-0027 D5), nor does a field of a type outside {@link
 * ControlField#PROJECTED_TYPES}, whose values are not projected either (D24,
 * D25); a sort by a field a version marks many is {@code SORT_UNDECLARED}
 * naming {@code sort} and the field, and so is a sort by a field no version
 * projects -- every version declares it with members or with a type outside
 * the projected ones (D5, D24), however many types it is declared with --
 * while a sort by a name projected by one version and not by another, by a
 * name at least one version projects and that is declared with more than one
 * type or with a type that has no order, or by a name declared not at all, is
 * {@code SORT_UNDECLARED} naming {@code sort}. Between the first of these and
 * the rest stands the
 * refusal of a field the read filter does not let the caller list by: {@code
 * ROLE_INSUFFICIENT}, below. None carries a value (DEC-0056/C21); nothing
 * here logs.
 *
 * <h2>Who may filter</h2>
 *
 * The permission to read the control fields of an item is its read permission
 * (REA-0019 D7), which the door of {@code query} has decided for the whole
 * scope before this is reached. Whether the caller may list by a field is then
 * the read filter's to answer ({@link #requireListable}, REA-0019 D15), asked
 * with the facts of the call before a value is read, its type or the sort is
 * checked, the filter of a cursor is bound or a row of the items is read, so
 * that belonging to the answer tells nothing of a value the caller may not
 * list by (REA-0027 D14). A field it refuses is {@code ROLE_INSUFFICIENT},
 * naming the field by its path and nothing of the value or the reason. The
 * community filter lets every field be listed by: in the community build every
 * item a caller may list is one whose fields it may read (DEC-0056/C23).
 *
 * <h2>One read of the declarations per listing</h2>
 *
 * The declarations are read once per listing, by {@link #requireListable},
 * and what it read and asked about is the {@link Admitted} it answers. {@link
 * #matches} and {@link #sortedBy} take that value and read nothing themselves:
 * the refusal of a name, the question, the alternatives of a filter and the
 * check of a sort come from the one read, and a version put in force while
 * the listing runs adds no name and no alternative to it. The fields a sort
 * walks are the declarations of its name in that read ({@link
 * ItemRepository.SortedBy#fieldIds}), so a value under a declaration made
 * later counts as no value.
 */
@ApplicationScoped
@TenantBound
public class ControlFieldListing {

    /** The types a sort orders, each by the column of the projection it walks. */
    private static final Map<String, String> SORTED_BY = Map.of(
        "number", ItemRepository.NUMBER, "date", ItemRepository.DATE,
        ControlField.CHOICE, ItemRepository.CHOICE_ORDINAL,
        "boolean", ItemRepository.BOOLEAN);

    private static final String SORT = QuerySpec.SORT_ARGUMENT;

    @Inject ItemTypeService types;
    @Inject ControlFieldReadFilter readFilter;
    @Inject ControlFieldService controlFields;

    /**
     * One declaration of a name: the field, and the version that declares it.
     *
     * @param projected whether the values of the field are projected, which a
     *                  field with members declared under it, or of a type outside
     *                  {@link ControlField#PROJECTED_TYPES}, never is
     */
    private record Declared(ControlField field, DeclaredVersion version, boolean projected) {
    }

    /**
     * The declarations of a scope as one listing read them, before the read
     * filter was asked about the names the listing gives: the only source of
     * {@link #matches} and {@link #sortedBy}. Made by {@link #requireListable}
     * alone.
     */
    public static final class Admitted {

        /** What a listing that names no control field admits: nothing was read. */
        private static final Admitted NONE = new Admitted(Map.of());

        private final Map<String, List<Declared>> declared;

        private Admitted(Map<String, List<Declared>> declared) {
            this.declared = declared;
        }
    }

    /**
     * Asks the read filter whether the caller may list by each control field
     * the call names (REA-0019 D15), before a value, the filter of a cursor,
     * the sort or a row of the items is read: once per name, the names under
     * {@code filter} in the order the surface hands them over -- the order of
     * the call over MCP; over REST the
     * order of the framework's map of query parameters -- then the name in
     * {@code sort}, a name at both places once, each
     * with every declaration of the name at the top of a schema and the facts
     * of the call. A name under {@code filter} no version declares there is
     * refused first, as {@link #matches} refuses it, and nothing is asked; a
     * name in {@code sort} no version declares there is asked nothing and
     * left to {@link #sortedBy}. The declarations read here are the answer,
     * for the rest of the listing.
     *
     * @param fields    the names under {@code filter}, in the order the surface hands
     *                  them over
     * @param sortField the name in {@code sort}; absent where the sort names no field
     * @return the declarations read, which the filter was asked about
     * @throws WorklistException {@code PREDICATE_UNKNOWN} for a name under
     *         {@code filter} no version declares; {@code LISTING_REFUSED} for the
     *         first name the filter refuses, naming {@code filter.fields.<name>},
     *         or {@code sort} and {@code fields.<name>} for a name in the sort alone
     */
    @Transactional
    public Admitted requireListable(UUID scopeId, Collection<String> fields,
                                    @Nullable String sortField) {
        if (fields.isEmpty() && sortField == null) {
            return Admitted.NONE;
        }
        Map<String, List<Declared>> declared = declared(scopeId);
        refuseUndeclared(declared, fields);
        Map<String, List<String>> asked = new LinkedHashMap<>();
        fields.forEach(name -> asked.put(name, List.of(QueryFilter.FILTER_ARGUMENT + "."
            + PageCursor.FIELD_SORT + name)));
        if (sortField != null && declared.containsKey(sortField)) {
            asked.putIfAbsent(sortField, List.of(SORT, PageCursor.FIELD_SORT + sortField));
        }
        if (asked.isEmpty()) {
            return new Admitted(declared);
        }
        CallerFacts caller = controlFields.callerFacts(scopeId);
        asked.forEach((name, path) -> {
            List<ControlField> declarations = declared.getOrDefault(name, List.of()).stream()
                .map(Declared::field).toList();
            if (!readFilter.listable(declarations, caller)) {
                throw WorklistException.listingRefused(path);
            }
        });
        return new Admitted(declared);
    }

    /**
     * The filters a listing of items narrows by its control fields: one
     * match per name, each with an alternative per declaring field that reads
     * the value, of the declarations the listing read and asked about.
     *
     * @param admitted the declarations {@link #requireListable} read for this listing
     * @param fields   the names and the values as the caller sent them
     * @throws WorklistException {@code PREDICATE_UNKNOWN} for a name no version
     *         declares; {@code ARGUMENT_INVALID} for a value no declaring field reads
     */
    public List<ItemRepository.FieldMatch> matches(Admitted admitted, Map<String, Object> fields) {
        if (fields.isEmpty()) {
            return List.of();
        }
        Map<String, List<Declared>> declared = admitted.declared;
        refuseUndeclared(declared, fields.keySet());
        List<ItemRepository.FieldMatch> matches = new ArrayList<>();
        fields.forEach((name, value) -> {
            List<ItemRepository.Alternative> alternatives = new ArrayList<>();
            for (Declared one : declared.getOrDefault(name, List.of())) {
                if (!one.projected()) {
                    continue;
                }
                read(one, value).ifPresent(typed -> alternatives.add(
                    new ItemRepository.Alternative(one.version().version().id,
                        one.version().type().id, one.field().id, name, one.field().type,
                        one.field().many, typed)));
            }
            if (alternatives.isEmpty()) {
                throw new WorklistException(WorklistException.Reason.ARGUMENT_INVALID,
                    List.of(QueryFilter.FILTER_ARGUMENT + "." + PageCursor.FIELD_SORT + name));
            }
            matches.add(new ItemRepository.FieldMatch(name, alternatives));
        });
        return List.copyOf(matches);
    }

    /**
     * The values of the filters a listing of items narrows by its control
     * fields, each in one canonical text: per name the readings of every
     * declaration that reads the value, each by the type of its field and the
     * value in the canonical form of that type -- a number as an exact decimal
     * without trailing zeros, a day in ISO-8601, a flag as {@code true} or
     * {@code false}, a text, a ref, a secret reference and a choice as sent.
     * Two spellings of the same value read alike are the same filter; a value
     * one declaration reads as a number and another as a text keeps its
     * spelling in the text.
     *
     * @param matches the filters as {@link #matches} read them
     * @param fields  the names and the values as the caller sent them
     */
    public static Map<String, Object> canonical(List<ItemRepository.FieldMatch> matches,
                                                Map<String, Object> fields) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        for (ItemRepository.FieldMatch match : matches) {
            Object sent = fields.get(match.name());
            SortedSet<String> readings = new TreeSet<>();
            for (ItemRepository.Alternative alternative : match.alternatives()) {
                readings.add(alternative.type() + ":" + switch (alternative.value()) {
                    case BigDecimal number -> number.stripTrailingZeros().toPlainString();
                    case LocalDate day -> day.toString();
                    case Boolean flag -> flag.toString();
                    default -> String.valueOf(sent);
                });
            }
            canonical.put(match.name(), String.join(",", readings));
        }
        return canonical;
    }

    /**
     * The column a listing of items sorted by the field named walks, and the
     * fields of that name it walks: admitted only where every field of that
     * name in every version of every item type of the scope, as the listing
     * read them, holds one value and all are of one type that has an order.
     *
     * @param admitted the declarations {@link #requireListable} read for this listing
     * @throws WorklistException {@code SORT_UNDECLARED} naming {@code sort} and
     *         the field where a version marks it many (DEC-0060/C9) and, after
     *         that, where no version projects it, every declaration having
     *         members or a type outside {@link ControlField#PROJECTED_TYPES}
     *         (REA-0027 D5, D24); naming {@code sort} alone for a name one
     *         version projects and another does not, for a name a version
     *         projects that is declared with two types or with a type without
     *         an order, and for a name declared not at all
     */
    public ItemRepository.SortedBy sortedBy(Admitted admitted, String name) {
        List<Declared> declared = admitted.declared.getOrDefault(name, List.of());
        if (declared.stream().anyMatch(one -> one.field().many)) {
            throw new WorklistException(WorklistException.Reason.SORT_UNDECLARED,
                List.of(SORT, PageCursor.FIELD_SORT + name));
        }
        if (!declared.isEmpty() && declared.stream().noneMatch(Declared::projected)) {
            throw new WorklistException(WorklistException.Reason.SORT_UNDECLARED,
                List.of(SORT, PageCursor.FIELD_SORT + name));
        }
        List<String> typed = declared.stream().map(one -> one.field().type).distinct().toList();
        if (typed.size() != 1 || !SORTED_BY.containsKey(typed.get(0))
                || declared.stream().anyMatch(one -> !one.projected())) {
            throw new WorklistException(WorklistException.Reason.SORT_UNDECLARED,
                List.of(SORT));
        }
        return new ItemRepository.SortedBy(name, SORTED_BY.get(typed.get(0)),
            declared.stream().map(one -> one.field().id).toList());
    }

    /**
     * Refuses a name under {@code filter} no version of an item type of the
     * scope declares at the top of its schema, naming the argument and the
     * filters the view accepts, the declared fields among them, never the name
     * sent.
     */
    private static void refuseUndeclared(Map<String, List<Declared>> declared,
                                         Collection<String> names) {
        for (String name : names) {
            if (!declared.containsKey(name)) {
                List<String> accepts = new ArrayList<>(QueryFilter.of(Selector.ITEM).stream()
                    .map(QueryFilter::offenderName).toList());
                declared.keySet().forEach(known -> accepts.add(QueryFilter.FILTER_ARGUMENT + "."
                    + PageCursor.FIELD_SORT + known));
                throw new WorklistException(WorklistException.Reason.PREDICATE_UNKNOWN,
                    List.of(QueryFilter.FILTER_ARGUMENT), accepts);
            }
        }
    }

    /**
     * Every field at the top of a schema, by name, with every declaration of
     * the name: one per version of an item type of the scope that declares it.
     * A member of a record is no field a listing filters or sorts by.
     */
    private Map<String, List<Declared>> declared(UUID scopeId) {
        Map<String, List<Declared>> declared = new LinkedHashMap<>();
        for (DeclaredVersion version : types.versionsIn(scopeId)) {
            for (ControlField field : version.topFields()) {
                declared.computeIfAbsent(field.name, name -> new ArrayList<>())
                    .add(new Declared(field, version, !version.hasMembers(field)
                        && ControlField.PROJECTED_TYPES.contains(field.type)));
            }
        }
        return declared;
    }

    /**
     * A value as one declaration compares it: of the Java type of the column
     * of the field's type; empty where the field cannot read it. A value
     * arrives as JSON carries it or, on REST, as text: a flag as {@code true}
     * or {@code false}, a number as an exact decimal or its digits, a day as
     * {@code yyyy-MM-dd}, a choice as the name of a value of the field's
     * enumeration, a text, a ref and a secret reference as text.
     */
    private static Optional<Object> read(Declared one, Object value) {
        @Nullable String text = value instanceof String string ? string : null;
        return switch (one.field().type) {
            case "boolean" -> flag(value).map(Object.class::cast);
            case "number" -> number(value).map(Object.class::cast);
            case "date" -> date(text).map(Object.class::cast);
            case "text", "ref", "secret_ref" -> Optional.ofNullable(text);
            case ControlField.CHOICE -> text == null ? Optional.empty()
                : one.field().enumeration()
                    .flatMap(enumeration -> one.version().value(enumeration, text))
                    .map(declared -> (Object) declared.id);
            default -> Optional.empty();
        };
    }

    private static Optional<Boolean> flag(Object value) {
        if (value instanceof Boolean flag) {
            return Optional.of(flag);
        }
        return "true".equals(value) || "false".equals(value)
            ? Optional.of(Boolean.valueOf((String) value)) : Optional.empty();
    }

    /**
     * A number as a field of the type number reads it: an exact decimal the
     * store's NUMERIC can hold, decided before it is ever written out in its
     * digits ({@link TypedValue#numeric}); empty for any other value.
     */
    private static Optional<BigDecimal> number(Object value) {
        try {
            Optional<BigDecimal> read = switch (value) {
                case BigDecimal exact -> Optional.of(exact);
                case BigInteger whole -> Optional.of(new BigDecimal(whole));
                case Integer whole -> Optional.of(BigDecimal.valueOf(whole));
                case Long whole -> Optional.of(BigDecimal.valueOf(whole));
                case Double inexact -> Optional.of(new BigDecimal(inexact.toString()));
                case String digits -> Optional.of(new BigDecimal(digits.strip()));
                default -> Optional.empty();
            };
            return read.flatMap(TypedValue::numeric);
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }

    private static Optional<LocalDate> date(@Nullable String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(text));
        } catch (DateTimeParseException notADay) {
            return Optional.empty();
        }
    }
}

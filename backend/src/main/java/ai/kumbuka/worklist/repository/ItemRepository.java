/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.repository;

import ai.kumbuka.worklist.domain.Item;
import ai.kumbuka.worklist.domain.ItemAddendum;
import ai.kumbuka.worklist.domain.ItemCriterion;
import ai.kumbuka.worklist.domain.ItemFulfilment;
import ai.kumbuka.worklist.domain.ItemReference;
import ai.kumbuka.worklist.domain.ItemRelation;
import ai.kumbuka.worklist.domain.PageRequest;
import ai.kumbuka.worklist.domain.Phase;
import ai.kumbuka.worklist.domain.SortKey;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Every statement issued against the item tables.
 *
 * <p>The class exists so that "JPA lives in one package" is a sentence a test
 * can check. Before it, the entity manager was reachable from the domain
 * service, both registries and the platform directory, and the boundary was
 * maintained by searching the tree — which is not a boundary.
 *
 * <h2>What is here and what is deliberately not</h2>
 *
 * Queries and writes are here. <strong>Refusals are not.</strong> A lookup
 * that finds nothing returns null, and the caller decides whether that is
 * {@code ITEM_UNKNOWN}, an ordinary absence, or a token that simply has no
 * name yet. Those are three different things a caller is told, and telling
 * them apart needs why the row was asked for.
 *
 * <p>The methods carry {@code @Transactional} and the class is
 * {@link TenantBound}, matching the callers rather than replacing them. Every
 * entry point is already inside a transaction, so the annotation joins that
 * one and starts none; what it buys is that the guard over tenant-bound
 * classes covers this one too, and a future caller that forgot its own
 * transaction fails loudly here instead of reading under no tenant at all.
 */
@ApplicationScoped
@TenantBound
public class ItemRepository {

    private static final String P_SCOPE = "scope";

    private static final String P_ITEM = "item";

    private static final String P_STATUS = "status";

    private static final String P_SORTED = "sorted";
    private static final String P_SORTED_FIELDS = "sortedFields";

    /** The filter keys {@link #inScope(UUID, java.util.Map, Item, int)} narrows on. */
    public static final String BY_STATUS = "status_pk";
    public static final String BY_MILESTONE = "milestone_number";
    public static final String BY_WORKSTREAM = "workstream_number";
    /** The items carrying one tag, by the platform's identity of the tag. */
    public static final String BY_TAG = "tag_id";
    /** The items in one phase, by its token. */
    public static final String BY_PHASE = "phase";
    /** The items created strictly before an instant. */
    public static final String BY_CREATED_BEFORE = "created_before";
    /** The items due on a day or after it; an item without a due date is never among them. */
    public static final String BY_DUE_FROM = "due_from";
    /** The items due on a day or before it; an item without a due date is never among them. */
    public static final String BY_DUE_UNTIL = "due_until";
    /**
     * The items overdue on a day: due strictly before it and not in the phase
     * closed; an item without a due date is never among them.
     */
    public static final String BY_OVERDUE_ON = "overdue_on";

    @Inject EntityManager em;
    @Inject Clock clock;

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /**
     * Every item of a scope, oldest first.
     *
     * <p>Ordering by creation and not by a sort a caller names: the sorts of
     * a listing, a control field of the item's type among them, are the paged
     * read's below, and this read answers the whole set the domain reads for
     * itself.
     *
     * <p>Ties on the creation instant are broken by the number, which is unique
     * in a scope and allocated in creation order — not by the id, which is
     * random and would order an imported batch sharing one instant at random.
     * The paged read below orders the same way, so a walk over its pages and
     * this whole-set read answer the same sequence.
     */
    @Transactional
    public List<Item> inScope(UUID scopeId) {
        return em.createQuery(
                "SELECT i FROM Item i WHERE i.scopeId = :scope ORDER BY i.createdAt, i.number",
                Item.class)
            .setParameter(P_SCOPE, scopeId)
            .getResultList();
    }

    /**
     * One page of the items of a scope that match the given filter, in the
     * request's sort, continuing after the request's position.
     *
     * <p>Kept separate from {@link #inScope(UUID)} so the calling paths are
     * obviously two: one for the whole set the domain reads for itself, and
     * one for a page a caller reads.
     *
     * <p><strong>Enumerated columns only</strong>, each an equality on a key the
     * domain resolved from the caller's name, number or token:
     * {@link #BY_STATUS}, {@link #BY_MILESTONE}, {@link #BY_WORKSTREAM},
     * {@link #BY_PHASE}, {@link #BY_TAG}, which asks whether an assignment of
     * that tag stands for the item, and {@link #BY_CREATED_BEFORE}, a bound
     * on the creation instant; besides them the bounds on the due date,
     * {@link #BY_DUE_FROM} and {@link #BY_DUE_UNTIL}, both inclusive, and
     * {@link #BY_OVERDUE_ON}, due before the day and not closed, none of which
     * an item without a due date holds. A key not among them is a defect of the caller
     * above and fails loudly rather than being dropped, because a dropped
     * filter answers the whole set. The filters combine by AND.
     *
     * <p>The continuation, the order and the bound are {@link KeysetClause}'s:
     * the page starts strictly after the position the cursor carries, whether
     * or not the item there still passes the filter.
     */
    @Transactional
    public List<Item> page(UUID scopeId, java.util.Map<String, Object> filter,
                           PageRequest request) {
        return page(scopeId, filter, List.of(), request);
    }

    /**
     * One page as {@link #page(UUID, java.util.Map, PageRequest)} reads it,
     * narrowed besides by control fields: each match holds where the item
     * holds any of its alternatives (REA-0019 D9). The projections are read,
     * never the acts.
     */
    @Transactional
    public List<Item> page(UUID scopeId, java.util.Map<String, Object> filter,
                           List<FieldMatch> fields, PageRequest request) {
        StringBuilder jpql = new StringBuilder(
            "SELECT i FROM Item i WHERE i.scopeId = :scope");
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put(P_SCOPE, scopeId);
        narrow(jpql, params, filter, fields);
        KeysetClause.continueAndOrder(jpql, params, "i", request);
        var query = em.createQuery(jpql.toString(), Item.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(KeysetClause.bound(request)).getResultList();
    }

    /**
     * Appends the filters of a listing of items to a query over {@code i}
     * whose WHERE clause is open for {@code AND}: the enumerated columns, and
     * the control fields.
     */
    private static void narrow(StringBuilder jpql, java.util.Map<String, Object> params,
                               java.util.Map<String, Object> filter, List<FieldMatch> fields) {
        for (java.util.Map.Entry<String, Object> entry : filter.entrySet()) {
            String param = "f_" + params.size();
            String predicate = switch (entry.getKey()) {
                case BY_STATUS -> "i.statusPk = :" + param;
                case BY_MILESTONE -> "i.milestoneNumber = :" + param;
                case BY_WORKSTREAM -> "i.workstreamNumber = :" + param;
                case BY_PHASE -> "i.phaseToken = :" + param;
                case BY_CREATED_BEFORE -> "i.createdAt < :" + param;
                case BY_DUE_FROM -> "i.dueDate >= :" + param;
                case BY_DUE_UNTIL -> "i.dueDate <= :" + param;
                case BY_OVERDUE_ON -> "i.dueDate < :" + param
                    + " AND i.phaseToken <> '" + Phase.CLOSED.token() + "'";
                case BY_TAG -> "i.number IN (SELECT t.itemNumber FROM ItemTag t "
                    + "WHERE t.scopeId = i.scopeId AND t.tagId = :" + param + ")";
                default -> throw new IllegalArgumentException(
                    "the filter key '" + entry.getKey() + "' is not one this query "
                        + "narrows on — the domain must refuse it above rather than "
                        + "sending it here");
            };
            jpql.append(" AND ").append(predicate);
            params.put(param, entry.getValue());
        }
        for (int f = 0; f < fields.size(); f++) {
            List<String> alternatives = new ArrayList<>();
            List<Alternative> given = fields.get(f).alternatives();
            for (int a = 0; a < given.size(); a++) {
                alternatives.add(alternative(params, given.get(a), "x" + f + "a" + a));
            }
            jpql.append(" AND (").append(String.join(" OR ", alternatives)).append(')');
        }
    }

    /**
     * The condition that an item holds one alternative of a filter by a
     * control field, under the alias given: that it is of the version that
     * declares the field, and that its value in force of the field equals the
     * value, or, for a field marked many, that its list in force holds it.
     *
     * <p>A list is asked in the form the partial index of its type answers
     * (REA-0026 D16): the tenant the persistence layer adds, the scope, the
     * copies of the item type and the field's name, the type as a constant,
     * the value -- a text, a ref and a secret reference by its digest and then
     * by the text itself -- and the item by its number, which the index ends
     * on. The item is named by the copy of its number, unique within a scope
     * like its identity, so that the walk of the index finds it.
     */
    private static String alternative(java.util.Map<String, Object> params, Alternative given,
                                      String alias) {
        params.put(alias + "v", given.versionId());
        params.put(alias + "f", given.fieldId());
        params.put(alias + "x", given.value());
        String column = alias + "." + column(given.type());
        String compared = column + " = :" + alias + "x";
        String exists;
        if (given.many()) {
            if (TEXT.equals(column(given.type()))) {
                compared = DIGEST_OF + column + ") = " + DIGEST_OF + ":" + alias + "x) AND "
                    + compared;
            }
            params.put(alias + "t", given.typeId());
            params.put(alias + "n", given.name());
            exists = "EXISTS (SELECT " + alias + " FROM ItemFieldMember " + alias + " WHERE "
                + alias + ".scopeId = :scope AND " + alias + ".itemTypeId = :" + alias + "t AND "
                + alias + ".fieldName = :" + alias + "n AND " + alias + ".valueType = '"
                + given.type() + "' AND " + compared + " AND " + alias + ".itemNumber = i.number"
                + " AND " + alias + ".controlFieldId = :" + alias + "f)";
        } else {
            exists = "EXISTS (SELECT " + alias + " FROM ItemFieldValue " + alias + " WHERE "
                + alias + ".scopeId = :scope AND " + alias + ".itemId = i.id AND "
                + alias + ".controlFieldId = :" + alias + "f AND " + compared + ")";
        }
        return "(i.typeSchemaVersionId = :" + alias + "v AND " + exists + ")";
    }

    /** The column of the projections a value of a type compares in. */
    private static String column(String type) {
        return switch (type) {
            case "boolean" -> BOOLEAN;
            case "number" -> NUMBER;
            case "date" -> DATE;
            case "choice" -> "choiceValueId";
            case "text", "ref", "secret_ref" -> TEXT;
            default -> throw new IllegalArgumentException(
                "the listing compares no value of the type '" + type + "'");
        };
    }

    // ------------------------------------------------------------------
    // A listing of items by a control field
    // ------------------------------------------------------------------

    /** The typed columns of a value in force, as the projections name them. */
    public static final String BOOLEAN = "booleanValue";
    public static final String NUMBER = "numberValue";
    public static final String DATE = "dateValue";
    public static final String TEXT = "textValue";
    /** The place of a choice in its enumeration, which a sort by a choice walks. */
    public static final String CHOICE_ORDINAL = "choiceOrdinal";

    /**
     * The digest of a text as the indexes of the members over {@code
     * text_value} write it, whose one place takes the text: the expression of
     * an index is matched by its text (REA-0026 D16).
     */
    static final String DIGEST = "sha256(replace(?, '\\', '\\\\')::bytea)";

    /**
     * The opening of {@link #DIGEST} as a native fragment of a statement of
     * the persistence layer, which has no form of its own for the cast; the
     * operand follows, then the closing parenthesis.
     */
    private static final String DIGEST_OF = "sql('" + DIGEST.replace("'", "''") + "', ";

    /**
     * One way an item matches a filter by a control field: of the version
     * given, its value in force of the field given -- or a member of its list
     * in force, for a field marked many -- equals the value.
     *
     * @param versionId the version of the item type that declares the field
     * @param typeId    the item type of that version
     * @param fieldId   the field
     * @param name      the name of the field
     * @param type      the type of the field
     * @param many      whether the field is marked many
     * @param value     the value, of the Java type of the column of its type
     */
    public record Alternative(long versionId, long typeId, long fieldId, String name,
                              String type, boolean many, Object value) {
    }

    /** A filter by one control field: any of its alternatives holds. */
    public record FieldMatch(String name, List<Alternative> alternatives) {

        public FieldMatch {
            alternatives = List.copyOf(alternatives);
            if (alternatives.isEmpty()) {
                throw new IllegalArgumentException("a filter compares at least one value");
            }
        }
    }

    /**
     * The control field a listing of items is sorted by.
     *
     * @param field    the name of the field, as its value in force copies it
     * @param column   the column of the projection its type sorts by
     * @param fieldIds the declarations of the name the listing read and asked
     *                 about: a value of a field outside them is no value of the sort
     */
    public record SortedBy(String field, String column, List<Long> fieldIds) {

        public SortedBy {
            if (!List.of(BOOLEAN, NUMBER, DATE, CHOICE_ORDINAL).contains(column)) {
                throw new IllegalArgumentException("no sorted column " + column);
            }
            fieldIds = List.copyOf(fieldIds);
            if (fieldIds.isEmpty()) {
                throw new IllegalArgumentException("a sort walks at least one field");
            }
        }
    }

    /** An item of a page sorted by a control field, with the value it was listed by. */
    public record Valued(Item item, Object value) {
    }

    /**
     * Where the first part of a page sorted by a control field continues:
     * after the item of this number, listed with this value.
     *
     * @param value  the value, of the Java type of the sorted column
     * @param number the number of the item
     */
    public record ValuedAfter(Object value, long number) {
    }

    /**
     * One page's rows of the first part of a listing of items sorted by a
     * control field: the items with a value in force of the field under the
     * version they are of, by the value and then the number, in the direction
     * of the request, after the position given. A value counts only where its
     * field is one of the declarations the sort was admitted with ({@link
     * SortedBy#fieldIds}); the condition on the name stays beside it as it
     * was.
     *
     * @param rows  how many rows to read at most
     * @param after the position the rows continue after; absent for the first rows
     */
    @Transactional
    public List<Valued> valued(UUID scopeId, java.util.Map<String, Object> filter,
                               List<FieldMatch> fields, PageRequest request, SortedBy sorted,
                               int rows, @Nullable ValuedAfter after) {
        String value = "v." + sorted.column();
        StringBuilder jpql = new StringBuilder("SELECT i, " + value
            + " FROM ItemFieldValue v, Item i, ControlField c"
            + " WHERE v.scopeId = :scope AND v.fieldName = :sorted AND " + value + " IS NOT NULL"
            + " AND v.controlFieldId IN :sortedFields"
            + " AND i.scopeId = :scope AND i.id = v.itemId"
            + " AND c.id = v.controlFieldId AND c.definitionVersionId = i.typeSchemaVersionId");
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put(P_SCOPE, scopeId);
        params.put(P_SORTED, sorted.field());
        params.put(P_SORTED_FIELDS, sorted.fieldIds());
        narrow(jpql, params, filter, fields);
        boolean ascending = request.direction() == SortKey.Direction.ASC;
        String beyond = ascending ? " > " : " < ";
        String direction = ascending ? " ASC" : " DESC";
        if (after != null) {
            jpql.append(" AND (").append(value).append(", i.number)").append(beyond)
                .append("(:afterValue, :afterNumber)");
            params.put("afterValue", after.value());
            params.put("afterNumber", after.number());
        }
        jpql.append(" ORDER BY ").append(value).append(direction).append(", i.number")
            .append(direction);
        var query = em.createQuery(jpql.toString(), Object[].class);
        params.forEach(query::setParameter);
        return query.setMaxResults(rows).getResultList().stream()
            .map(row -> new Valued((Item) row[0], row[1]))
            .toList();
    }

    /**
     * One page's rows of the second part of a listing of items sorted by a
     * control field: the items without a value in force of the field under the
     * version they are of, by their number in the direction of the request,
     * after the number given; so that each item is listed once. A value of a
     * field outside the declarations the sort was admitted with is no value
     * here either, as in {@link #valued}: an item that holds only such a value
     * is listed here.
     *
     * @param rows  how many rows to read at most
     * @param after the number the rows continue after; absent for the first rows
     */
    @Transactional
    public List<Item> unvalued(UUID scopeId, java.util.Map<String, Object> filter,
                               List<FieldMatch> fields, PageRequest request, SortedBy sorted,
                               int rows, @Nullable Long after) {
        StringBuilder jpql = new StringBuilder("SELECT i FROM Item i WHERE i.scopeId = :scope"
            + " AND NOT EXISTS (SELECT w FROM ItemFieldValue w, ControlField c"
            + " WHERE w.scopeId = :scope AND w.itemId = i.id AND w.fieldName = :sorted"
            + " AND w." + sorted.column() + " IS NOT NULL AND w.controlFieldId IN :sortedFields"
            + " AND c.id = w.controlFieldId AND c.definitionVersionId = i.typeSchemaVersionId)");
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put(P_SCOPE, scopeId);
        params.put(P_SORTED, sorted.field());
        params.put(P_SORTED_FIELDS, sorted.fieldIds());
        narrow(jpql, params, filter, fields);
        boolean ascending = request.direction() == SortKey.Direction.ASC;
        if (after != null) {
            jpql.append(" AND i.number").append(ascending ? " > " : " < ").append(":afterNumber");
            params.put("afterNumber", after);
        }
        jpql.append(" ORDER BY i.number").append(ascending ? " ASC" : " DESC");
        var query = em.createQuery(jpql.toString(), Item.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(rows).getResultList();
    }

    /**
     * The item of that id, if there is one. Scope membership is checked by the
     * caller.
     *
     * @param itemId the id, or absent where the caller holds none; an absent
     *               id names no item
     */
    @Transactional
    public Optional<Item> byId(@Nullable UUID itemId) {
        return itemId == null ? Optional.empty() : Optional.ofNullable(em.find(Item.class, itemId));
    }

    /**
     * The item of that id, locked for the caller's transaction and read as it
     * stands under the lock, if there is one (C10.2, C11.1).
     *
     * <p>Every write that checks the item's conflict token loads it here. Two
     * writers with one token then decide one after the other, and the second
     * compares against what the first wrote.
     *
     * @param itemId the id, or absent where the caller holds none; an absent
     *               id names no item
     */
    @Transactional
    public Optional<Item> lockById(@Nullable UUID itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(em.find(Item.class, itemId, LockModeType.PESSIMISTIC_WRITE))
            .map(this::underLock);
    }

    /**
     * The item at one address, if there is one.
     *
     * <p>The store is keyed by a surrogate id and the surface addresses by
     * number, so something has to turn the second into the first. It is here
     * rather than in the surface because a lookup by a stored value is a read
     * of this schema, and a surface that reconstructed it by walking the
     * scope's items would be a second reader of the same index — one that gets
     * slower with the corpus and answers the same question worse.
     *
     * <p>An item's number is unique within its scope ({@code V4__items.sql}), so scope and
     * number name one item; the view selector takes no part in it any more.
     */
    @Transactional
    public Optional<Item> byAddress(UUID scopeId, long number) {
        return em.createQuery(
                "SELECT i FROM Item i WHERE i.scopeId = :scope AND i.number = :number",
                Item.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter("number", number)
            .getResultStream()
            .findFirst();
    }

    /** The ids of the items of the scope whose parent this item is. */
    @Transactional
    public List<UUID> childrenOf(Item item) {
        return em.createQuery(
                "SELECT i.id FROM Item i WHERE i.scopeId = :scope AND i.parentNumber = :item "
                    + "ORDER BY i.number, i.id", UUID.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    /**
     * The ids of the other items of the scope with an asserted relation to
     * this one: the items whose read answer names it.
     */
    @Transactional
    public List<UUID> sourcesOf(Item item) {
        return em.createQuery("""
                SELECT DISTINCT i.id, i.number FROM Item i, ItemRelation r
                WHERE i.scopeId = :scope AND r.scopeId = i.scopeId
                  AND r.fromItemNumber = i.number AND r.toItemNumber = :item
                  AND r.status = :status AND i.number <> :item
                ORDER BY i.number""", Object[].class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .setParameter(P_STATUS, ItemRelation.ASSERTED)
            .getResultStream()
            .map(row -> (UUID) row[0])
            .toList();
    }

    /** Every relation out of an item, asserted and withdrawn alike. */
    @Transactional
    public List<ItemRelation> edgesOf(Item item) {
        return em.createQuery(
                "SELECT r FROM ItemRelation r WHERE r.scopeId = :scope "
                    + "AND r.fromItemNumber = :item", ItemRelation.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    /**
     * The asserted relations only, sorted. A withdrawn edge is history, not a
     * relation.
     *
     * <p>Sorted in the query, so that the answer is stable across reads.
     * Without that, a caller who re-sent a read answer would present the same
     * set in another order, and a comparison would report a change the caller
     * never made — the item would take a fresh modification date and a rotated
     * token for a write that changed nothing.
     *
     * <p>By target then type, which is the order the caller-facing
     * normalisation uses too. Two orders would be two places for the same
     * comparison to disagree.
     */
    @Transactional
    public List<ItemRelation> assertedRelations(Item item) {
        return relationsIn(item, ItemRelation.ASSERTED);
    }

    /**
     * The cancelled relations only, in the order of {@link #assertedRelations}:
     * what a read answers with the option for cancelled edges, and counts
     * otherwise.
     */
    @Transactional
    public List<ItemRelation> cancelledRelations(Item item) {
        return relationsIn(item, ItemRelation.WITHDRAWN);
    }

    /** The relations out of an item in one status, by target then type. */
    private List<ItemRelation> relationsIn(Item item, String status) {
        return em.createQuery(
                "SELECT r FROM ItemRelation r "
                    + "WHERE r.scopeId = :" + P_SCOPE
                    + " AND r.fromItemNumber = :" + P_ITEM
                    + " AND r.status = :" + P_STATUS
                    + " ORDER BY r.toItemNumber, r.relationTypePk", ItemRelation.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .setParameter(P_STATUS, status)
            .getResultList();
    }

    /** Every external pointer of an item, asserted and withdrawn alike. */
    @Transactional
    public List<ItemReference> referencesOf(Item item) {
        return em.createQuery(
                "SELECT r FROM ItemReference r WHERE r.scopeId = :scope "
                    + "AND r.itemNumber = :item ORDER BY r.ordinal", ItemReference.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    /** The asserted pointers only, in the reader's order. */
    @Transactional
    public List<ItemReference> assertedReferences(Item item) {
        return referencesIn(item, ItemReference.ASSERTED);
    }

    /**
     * The cancelled pointers only, by the place each last held in the list,
     * and in the order they were written where two held the same place.
     */
    @Transactional
    public List<ItemReference> cancelledReferences(Item item) {
        return referencesIn(item, ItemReference.WITHDRAWN);
    }

    /**
     * The pointers of an item in one status, by ordinal, and by the row's
     * surrogate where two share one -- which only cancelled rows can.
     */
    private List<ItemReference> referencesIn(Item item, String status) {
        return em.createQuery(
                "SELECT r FROM ItemReference r "
                    + "WHERE r.scopeId = :" + P_SCOPE
                    + " AND r.itemNumber = :" + P_ITEM
                    + " AND r.status = :" + P_STATUS + " ORDER BY r.ordinal, r.pk",
                ItemReference.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .setParameter(P_STATUS, status)
            .getResultList();
    }

    /**
     * Every acceptance criterion of an item, asserted and withdrawn alike, by
     * number. The allocation of the next number reads this, because a number
     * a withdrawn criterion holds is spent.
     */
    @Transactional
    public List<ItemCriterion> criteriaOf(Item item) {
        return em.createQuery(
                "SELECT c FROM ItemCriterion c WHERE c.scopeId = :" + P_SCOPE
                    + " AND c.itemNumber = :" + P_ITEM + " ORDER BY c.number",
                ItemCriterion.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    /** The asserted criteria only, by number: what an item answers. */
    @Transactional
    public List<ItemCriterion> assertedCriteria(Item item) {
        return em.createQuery(
                "SELECT c FROM ItemCriterion c "
                    + "WHERE c.scopeId = :" + P_SCOPE
                    + " AND c.itemNumber = :" + P_ITEM
                    + " AND c.status = :" + P_STATUS + " ORDER BY c.number",
                ItemCriterion.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .setParameter(P_STATUS, ItemCriterion.ASSERTED)
            .getResultList();
    }

    /**
     * The fulfilment ledger of an item, every entry, in booking order: by
     * the time of the booking, and by the row's surrogate where two share an
     * instant.
     */
    @Transactional
    public List<ItemFulfilment> fulfilmentOf(Item item) {
        return em.createQuery(
                "SELECT f FROM ItemFulfilment f WHERE f.scopeId = :" + P_SCOPE
                    + " AND f.itemNumber = :" + P_ITEM + " ORDER BY f.bookedAt, f.pk",
                ItemFulfilment.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    /**
     * The addenda of an item, every one, in the order they were written: by
     * time, and by the row's surrogate where two share an instant.
     */
    @Transactional
    public List<ItemAddendum> addendaOf(Item item) {
        return em.createQuery(
                "SELECT a FROM ItemAddendum a WHERE a.scopeId = :" + P_SCOPE
                    + " AND a.itemNumber = :" + P_ITEM + " ORDER BY a.writtenAt, a.pk",
                ItemAddendum.class)
            .setParameter(P_SCOPE, item.scopeId)
            .setParameter(P_ITEM, item.number)
            .getResultList();
    }

    // ------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------

    /**
     * Inserts an item and flushes, so a constraint the table holds is reported
     * at the call site rather than at commit — which is on the far side of the
     * typed refusal model.
     */
    @Transactional
    public Item insert(Item item) {
        item.born(now());
        em.persist(item);
        em.flush();
        return item;
    }

    /** Inserts a relation. Flushed by the caller, once, after the whole set. */
    @Transactional
    public void insertEdge(ItemRelation edge) {
        edge.createdAt = now();
        edge.updatedAt = edge.createdAt;
        em.persist(edge);
    }

    /**
     * Inserts a reference entry. Flushed by the caller, once, after the list.
     *
     * <p>No write removes one: an entry a list leaves out is cancelled and
     * stays, and an entry is never rewritten -- see {@code ItemService} on
     * how a list is matched by content. The rows go only with the draft they
     * belong to, in {@link #delete}.
     */
    @Transactional
    public void insertReference(ItemReference reference) {
        reference.createdAt = now();
        reference.updatedAt = reference.createdAt;
        em.persist(reference);
    }

    /**
     * Inserts an acceptance criterion. Flushed by the caller, once, after the
     * list. As for a reference, nothing removes one: a criterion that leaves
     * the list is withdrawn and keeps its number.
     */
    @Transactional
    public void insertCriterion(ItemCriterion criterion) {
        criterion.createdAt = now();
        criterion.updatedAt = criterion.createdAt;
        em.persist(criterion);
    }

    /**
     * Inserts the entries of one booking, in their order, and flushes, so a
     * constraint the table holds is reported at the call site. There is no
     * counterpart that changes or removes an entry, and there cannot be:
     * {@code V4__items.sql} grants SELECT and INSERT on the ledger and nothing else.
     */
    @Transactional
    public void insertFulfilment(List<ItemFulfilment> entries) {
        entries.forEach(em::persist);
        em.flush();
    }

    /**
     * Inserts one addendum and flushes, so a constraint the table holds is
     * reported at the call site. There is no counterpart that changes or
     * removes an addendum, and there cannot be: {@code V4__items.sql} grants
     * SELECT and INSERT on the table and nothing else.
     */
    @Transactional
    public void insertAddendum(ItemAddendum addendum) {
        em.persist(addendum);
        em.flush();
    }

    /**
     * Deletes an item and what stands beside it: its relations in both
     * directions, withdrawn ones included, its references and its criteria,
     * and, by the cascade of {@code fk_item_tag_item}, its tags. The one delete
     * of this schema beside a tag's, granted by {@code V4__items.sql} for
     * {@code discard}, which deletes a
     * draft; a draft is never planned and never booked, so nothing else
     * refers to it. Flushed, so a constraint is reported at the call site.
     */
    @Transactional
    public void delete(Item item) {
        em.flush();
        for (String statement : List.of(
                "DELETE FROM ItemRelation r WHERE r.scopeId = :scope "
                    + "AND (r.fromItemNumber = :item OR r.toItemNumber = :item)",
                "DELETE FROM ItemReference r WHERE r.scopeId = :scope AND r.itemNumber = :item",
                "DELETE FROM ItemCriterion c WHERE c.scopeId = :scope AND c.itemNumber = :item")) {
            em.createQuery(statement)
                .setParameter(P_SCOPE, item.scopeId)
                .setParameter(P_ITEM, item.number)
                .executeUpdate();
        }
        em.remove(item);
        em.flush();
    }

    /** Flushes pending changes for the same reason {@link #insert} does. */
    @Transactional
    public void flush() {
        em.flush();
    }

    /**
     * Flushes, then re-reads the row.
     *
     * <p>Both, and in this order. The columns the database fills — the
     * modification date above all — are not in the persistence context until
     * the statement has run, and a projection taken before the refresh would
     * report the values the caller sent rather than the ones that were stored.
     */
    @Transactional
    public void flushAndRefresh(Item item) {
        em.flush();
        em.refresh(item);
    }

    /**
     * The entity as its row stands under the lock this transaction holds.
     *
     * <p>A locking read takes the lock on the current row, but where this
     * transaction already holds the entity, the persistence context answers
     * the object it read earlier and not what the database found. A token
     * compared against that object is compared against a row that may have
     * moved since, and the write that follows overwrites the move (C11.1).
     * The refresh reads the locked row again; it would drop a change not yet
     * flushed, and every write of this service flushes in the call that
     * makes it.
     */
    private <T> T underLock(T entity) {
        em.refresh(entity);
        return entity;
    }

    /** The clock's instant at the microsecond the timestamp columns store (C20.1). */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}

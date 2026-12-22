/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.repository;

import ai.kumbuka.worklist.domain.ControlField;
import ai.kumbuka.worklist.domain.Enumeration;
import ai.kumbuka.worklist.domain.FieldValue;
import ai.kumbuka.worklist.domain.ItemAct;
import ai.kumbuka.worklist.domain.EnumerationValue;
import ai.kumbuka.worklist.domain.ItemDraftFields;
import ai.kumbuka.worklist.domain.ItemFieldList;
import ai.kumbuka.worklist.domain.ItemFieldListElement;
import ai.kumbuka.worklist.domain.ItemFieldValue;
import ai.kumbuka.worklist.domain.ItemType;
import ai.kumbuka.worklist.domain.TypeSchemaVersion;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The item types, the versions of their schemas, and the acts and values of
 * the control fields of an item (REA-0026 D10 to D16), through JPQL alone.
 *
 * <p>Every row of the schema, of an act and of its values is inserted and
 * never updated; the store grants nothing else. Two rows move: the three
 * columns of a version {@code activate} moves, and the projected columns of
 * {@code item_field_value}, whose entities map no other column as updatable.
 * The rows of {@code item_field_member} of a field are deleted and written
 * again by the act that replaces its list, and the draft workspace is the one
 * changeable place.
 */
@ApplicationScoped
@TenantBound
public class ControlFieldRepository {

    private static final String P_SCOPE = "scope";
    private static final String P_TYPE = "type";
    private static final String P_ITEM = "item";
    private static final String P_VERSION = "version";
    private static final String P_FIELD = "field";

    @Inject EntityManager em;

    // ------------------------------------------------------------------
    // Item types and their versions
    // ------------------------------------------------------------------

    /** The item type of that name in the scope, if the scope declares one. */
    @Transactional
    public Optional<ItemType> typeByName(UUID scopeId, String name) {
        return em.createQuery(
                "SELECT t FROM ItemType t WHERE t.scopeId = :scope AND t.name = :name",
                ItemType.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter("name", name)
            .getResultStream()
            .findFirst();
    }

    /** Every item type the scope declares, by name. */
    @Transactional
    public List<ItemType> typesIn(UUID scopeId) {
        return em.createQuery(
                "SELECT t FROM ItemType t WHERE t.scopeId = :scope ORDER BY t.name",
                ItemType.class)
            .setParameter(P_SCOPE, scopeId)
            .getResultList();
    }

    /** The item type of that identity, if there is one. */
    @Transactional
    public Optional<ItemType> typeById(long id) {
        return Optional.ofNullable(em.find(ItemType.class, id));
    }

    /** Every version of a type, by number. */
    @Transactional
    public List<TypeSchemaVersion> versionsOf(UUID scopeId, long typeId) {
        return em.createQuery(
                "SELECT v FROM TypeSchemaVersion v WHERE v.scopeId = :scope "
                    + "AND v.itemTypeId = :type ORDER BY v.version", TypeSchemaVersion.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter(P_TYPE, typeId)
            .getResultList();
    }

    /**
     * The item type of that name in the scope, its row locked for the
     * transaction: {@code define} and {@code activate} of one type are
     * serialized on it, as acts on one item are on the row of the item.
     */
    @Transactional
    public Optional<ItemType> lockTypeByName(UUID scopeId, String name) {
        return em.createQuery(
                "SELECT t FROM ItemType t WHERE t.scopeId = :scope AND t.name = :name",
                ItemType.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter("name", name)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultStream()
            .findFirst()
            .map(this::underLock);
    }

    /**
     * The place of the last act on the schema of a type among the acts of the
     * type; 0 where the type has none, as a type the provisioning of a scope
     * declared has none before its first call. Read under the lock of the
     * type's row, which every writer of such an act holds.
     */
    @Transactional
    public int lastTypeActSequence(UUID scopeId, long typeId) {
        Integer last = em.createQuery(
                "SELECT MAX(a.sequence) FROM ItemTypeAct a WHERE a.scopeId = :scope "
                    + "AND a.itemTypeId = :type", Integer.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter(P_TYPE, typeId)
            .getSingleResult();
        return last == null ? 0 : last;
    }

    /**
     * Every version of a type, by number, locked for the transaction: {@code
     * activate} of two versions of one type is serialized on the rows it moves.
     */
    @Transactional
    public List<TypeSchemaVersion> lockVersionsOf(UUID scopeId, long typeId) {
        return em.createQuery(
                "SELECT v FROM TypeSchemaVersion v WHERE v.scopeId = :scope "
                    + "AND v.itemTypeId = :type ORDER BY v.version", TypeSchemaVersion.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter(P_TYPE, typeId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultList()
            .stream()
            .map(this::underLock)
            .toList();
    }

    /** A row as it stands under the lock the query took. */
    private <T> T underLock(T entity) {
        em.refresh(entity);
        return entity;
    }

    /** The version in force of a type, if one is. */
    @Transactional
    public Optional<TypeSchemaVersion> versionInForce(UUID scopeId, long typeId) {
        return em.createQuery(
                "SELECT v FROM TypeSchemaVersion v WHERE v.scopeId = :scope "
                    + "AND v.itemTypeId = :type AND v.state = :state", TypeSchemaVersion.class)
            .setParameter(P_SCOPE, scopeId)
            .setParameter(P_TYPE, typeId)
            .setParameter("state", TypeSchemaVersion.ACTIVE)
            .getResultStream()
            .findFirst();
    }

    /** The version of that identity, if there is one. */
    @Transactional
    public Optional<TypeSchemaVersion> versionById(long id) {
        return Optional.ofNullable(em.find(TypeSchemaVersion.class, id));
    }

    /** The fields a version declares, in the order {@code define} wrote them. */
    @Transactional
    public List<ControlField> fieldsOf(long versionId) {
        return em.createQuery(
                "SELECT f FROM ControlField f WHERE f.definitionVersionId = :version "
                    + "ORDER BY f.id", ControlField.class)
            .setParameter(P_VERSION, versionId)
            .getResultList();
    }

    /** The enumerations a version declares, in the order {@code define} wrote them. */
    @Transactional
    public List<Enumeration> enumerationsOf(long versionId) {
        return em.createQuery(
                "SELECT e FROM Enumeration e WHERE e.definitionVersionId = :version "
                    + "ORDER BY e.id", Enumeration.class)
            .setParameter(P_VERSION, versionId)
            .getResultList();
    }

    /** The values of the enumerations of a version, by enumeration and place. */
    @Transactional
    public List<EnumerationValue> valuesOf(long versionId) {
        return em.createQuery(
                "SELECT v FROM EnumerationValue v, Enumeration e "
                    + "WHERE e.id = v.enumerationId AND e.definitionVersionId = :version "
                    + "ORDER BY e.id, v.ordinal", EnumerationValue.class)
            .setParameter(P_VERSION, versionId)
            .getResultList();
    }

    // ------------------------------------------------------------------
    // Acts, values and projections
    // ------------------------------------------------------------------

    /** The projections of the single values in force of an item, by field. */
    @Transactional
    public Map<Long, ItemFieldValue> projectedValuesOf(UUID itemId) {
        Map<Long, ItemFieldValue> byField = new LinkedHashMap<>();
        em.createQuery(
                "SELECT v FROM ItemFieldValue v WHERE v.itemId = :item ORDER BY v.id",
                ItemFieldValue.class)
            .setParameter(P_ITEM, itemId)
            .getResultList()
            .forEach(value -> byField.put(value.controlFieldId, value));
        return byField;
    }

    /**
     * The list in force of each of these fields of an item: the list the act
     * with the highest id wrote for it. A field no act wrote has none.
     */
    @Transactional
    public Map<Long, ItemFieldList> listsInForce(UUID itemId, Collection<Long> fieldIds) {
        Map<Long, ItemFieldList> byField = new LinkedHashMap<>();
        if (fieldIds.isEmpty()) {
            return byField;
        }
        em.createQuery(
                "SELECT l FROM ItemFieldList l, ItemAct a WHERE a.id = l.actId "
                    + "AND a.itemId = :item AND l.controlFieldId IN :fields "
                    + "ORDER BY a.id DESC", ItemFieldList.class)
            .setParameter(P_ITEM, itemId)
            .setParameter("fields", fieldIds)
            .getResultList()
            .forEach(list -> byField.putIfAbsent(list.controlFieldId, list));
        return byField;
    }

    /** The elements of a list, by place. */
    @Transactional
    public List<ItemFieldListElement> elementsOf(long listId) {
        return em.createQuery(
                "SELECT e FROM ItemFieldListElement e WHERE e.fieldListId = :list "
                    + "ORDER BY e.ordinal", ItemFieldListElement.class)
            .setParameter("list", listId)
            .getResultList();
    }

    /** The identities of the acts on an item, in the order they were written. */
    @Transactional
    public List<Long> actsOf(UUID itemId) {
        return em.createQuery(
                "SELECT a.id FROM ItemAct a WHERE a.itemId = :item ORDER BY a.id", Long.class)
            .setParameter(P_ITEM, itemId)
            .getResultList();
    }

    /**
     * The acts on an item that wrote a value of a field not marked many, each
     * with the value it wrote, oldest first, after the act given: what the
     * history of the field reads, from the acts and never from the projection.
     *
     * @param after the act the rows continue after; absent for the first rows
     * @param rows  how many rows to read at most
     */
    @Transactional
    public List<WrittenBy<FieldValue>> valuesWritten(UUID itemId, long fieldId,
                                                   @Nullable Long after, int rows) {
        return em.createQuery(
                "SELECT a, v FROM ItemAct a, FieldValue v WHERE a.itemId = :item "
                    + "AND v.actId = a.id AND v.controlFieldId = :field"
                    + " AND a.id > :after ORDER BY a.id",
                Object[].class)
            .setParameter(P_ITEM, itemId)
            .setParameter(P_FIELD, fieldId)
            .setParameter("after", after == null ? 0L : after)
            .setMaxResults(rows)
            .getResultList()
            .stream()
            .map(row -> new WrittenBy<>((ItemAct) row[0], (FieldValue) row[1]))
            .toList();
    }

    /**
     * The acts on an item that wrote a list of a field marked many, each with
     * the list it wrote, oldest first, after the act given.
     *
     * @param after the act the rows continue after; absent for the first rows
     * @param rows  how many rows to read at most
     */
    @Transactional
    public List<WrittenBy<ItemFieldList>> listsWritten(UUID itemId, long fieldId,
                                                     @Nullable Long after, int rows) {
        return em.createQuery(
                "SELECT a, l FROM ItemAct a, ItemFieldList l WHERE a.itemId = :item "
                    + "AND l.actId = a.id AND l.controlFieldId = :field"
                    + " AND a.id > :after ORDER BY a.id",
                Object[].class)
            .setParameter(P_ITEM, itemId)
            .setParameter(P_FIELD, fieldId)
            .setParameter("after", after == null ? 0L : after)
            .setMaxResults(rows)
            .getResultList()
            .stream()
            .map(row -> new WrittenBy<>((ItemAct) row[0], (ItemFieldList) row[1]))
            .toList();
    }

    /** What one act wrote for one field: a value or a list. */
    public record WrittenBy<T>(ItemAct act, T written) {
    }

    /** Deletes the projected elements of the list in force of a field of an item. */
    @Transactional
    public void deleteMembers(UUID itemId, long fieldId) {
        em.createQuery(
                "DELETE FROM ItemFieldMember m WHERE m.itemId = :item "
                    + "AND m.controlFieldId = :field")
            .setParameter(P_ITEM, itemId)
            .setParameter(P_FIELD, fieldId)
            .executeUpdate();
    }

    /** Writes a row, and the store assigns its identity. */
    @Transactional
    public <T> T insert(T row) {
        em.persist(row);
        em.flush();
        return row;
    }

    /** Writes what changed on the rows the persistence context holds. */
    @Transactional
    public void flush() {
        em.flush();
    }

    // ------------------------------------------------------------------
    // The draft workspace
    // ------------------------------------------------------------------

    /** The workspace of a draft, if it holds one. */
    @Transactional
    public Optional<ItemDraftFields> draftOf(UUID itemId) {
        return em.createQuery(
                "SELECT d FROM ItemDraftFields d WHERE d.itemId = :item", ItemDraftFields.class)
            .setParameter(P_ITEM, itemId)
            .getResultStream()
            .findFirst();
    }

    /** Deletes the workspace of a draft, where it holds one. */
    @Transactional
    public void deleteDraft(UUID itemId) {
        em.createQuery("DELETE FROM ItemDraftFields d WHERE d.itemId = :item")
            .setParameter(P_ITEM, itemId)
            .executeUpdate();
    }
}

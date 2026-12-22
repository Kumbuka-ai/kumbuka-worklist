/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One element of a list an act writes, at its place, never changed
 * (REA-0027 D2, D25).
 *
 * <p>An element of the kind value holds one value in the typed column its
 * type names; one of the kind record or list holds none and is the parent of
 * its children. An element at the top of its list has neither parent nor
 * member; a nested one has both, its member being the declaration whose type
 * it carries. The column {@code typed_field_id} the store derives from these
 * is not mapped. Which elements an act writes, and of which kind, is {@link
 * FieldTree}'s.
 */
@Entity
@Immutable
@Table(name = "item_field_list_element", schema = "worklist")
public class ItemFieldListElement extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The list the element belongs to. */
    @Column(name = "field_list_id", nullable = false, updatable = false)
    public Long fieldListId;

    /** The field of the list, carried into the key that binds the element to it. */
    @Column(name = "control_field_id", nullable = false, updatable = false)
    public Long controlFieldId;

    /** The place of the element among the children of its parent, or at the top, from 0. */
    @Column(name = "ordinal", nullable = false, updatable = false)
    public Integer ordinal;

    /** The element it is a child of, written before it; absent at the top of its list. */
    @Column(name = "parent_element_id", updatable = false)
    public @Nullable Long parentElementId;

    /** The member it holds a value of; absent at the top, where the field of the list is it. */
    @Column(name = "member_field_id", updatable = false)
    public @Nullable Long memberFieldId;

    /** Its kind: value, record or list. */
    @Convert(converter = ElementKindConverter.class)
    @Column(name = "node_kind", nullable = false, updatable = false)
    public ElementKind kind;

    /** The type of its declaration, unread, carried into the keys that bind it. */
    @Column(name = "value_type", nullable = false, updatable = false)
    public String valueType;

    /** The enumeration of a choice declaration; absent for every other type. */
    @Column(name = "enumeration_id", updatable = false)
    public @Nullable Long enumerationId;

    @Column(name = "boolean_value", updatable = false)
    public @Nullable Boolean booleanValue;

    @Column(name = "number_value", updatable = false)
    public @Nullable BigDecimal numberValue;

    @Column(name = "date_value", updatable = false)
    public @Nullable LocalDate dateValue;

    @Column(name = "text_value", updatable = false)
    public @Nullable String textValue;

    @Column(name = "choice_value_id", updatable = false)
    public @Nullable Long choiceValueId;

    /**
     * An element of a list at its place, of the type and enumeration of its
     * declaration.
     *
     * @param declaration the field of the list for an element at the top, the
     *                    member it holds for a nested one
     * @param parent      the element it is a child of, written before it; absent at the top
     * @param ordinal     its place among the children of its parent, or at the top, from 0
     * @param value       its value, for the kind value; absent for the other kinds
     */
    static ItemFieldListElement of(UUID scopeId, ItemFieldList list, ControlField declaration,
                                   @Nullable ItemFieldListElement parent, int ordinal,
                                   ElementKind kind, @Nullable TypedValue value) {
        if ((kind == ElementKind.VALUE) != (value != null)) {
            throw new IllegalStateException("an element of the kind value holds one value, "
                + "and one of another kind none");
        }
        ItemFieldListElement element = new ItemFieldListElement();
        element.scopeId = scopeId;
        element.fieldListId = list.id;
        element.controlFieldId = list.controlFieldId;
        element.ordinal = ordinal;
        element.parentElementId = parent == null ? null : parent.id;
        element.memberFieldId = parent == null ? null : declaration.id;
        element.kind = kind;
        element.valueType = declaration.type;
        element.enumerationId = declaration.enumerationId;
        if (value != null) {
            element.booleanValue = value.booleanValue();
            element.numberValue = value.numberValue();
            element.dateValue = value.dateValue();
            element.textValue = value.textValue();
            element.choiceValueId = value.choiceId();
        }
        return element;
    }

    /** The value, in the type of its declaration, of an element of the kind value. */
    public TypedValue typed() {
        if (kind != ElementKind.VALUE) {
            throw new IllegalStateException("an element of the kind value holds a value");
        }
        return new TypedValue(booleanValue, numberValue, dateValue, textValue, choiceValueId);
    }
}

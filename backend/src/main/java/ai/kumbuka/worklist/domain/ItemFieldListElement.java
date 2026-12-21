/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One element of a list an act writes, at its place, never changed.
 *
 * <p>The community build writes elements that are values, at the top of their
 * list. The store carries the structure of a record -- a parent element, a
 * member declaration and the kinds record and list -- in every build, and the
 * mapping leaves those columns to their defaults and the store's generated
 * column.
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

    /** The place of the element in its list, from 0. */
    @Column(name = "ordinal", nullable = false, updatable = false)
    public Integer ordinal;

    /** The type of the field, carried into the keys that bind it. */
    @Column(name = "value_type", nullable = false, updatable = false)
    public String valueType;

    /** The enumeration of a choice; absent for every other type. */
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

    /** The value, in the type of its field. */
    public TypedValue typed() {
        return new TypedValue(booleanValue, numberValue, dateValue, textValue, choiceValueId);
    }
}

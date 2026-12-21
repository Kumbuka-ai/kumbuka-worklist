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
 * The value an act writes for one control field not marked many, in the one
 * column its type names. Written with its act and never changed: the store
 * grants SELECT and INSERT on the table and nothing else (DEC-0056).
 */
@Entity
@Immutable
@Table(name = "field_value", schema = "worklist")
public class FieldValue extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The act that wrote the value. */
    @Column(name = "act_id", nullable = false, updatable = false)
    public Long actId;

    @Column(name = "control_field_id", nullable = false, updatable = false)
    public Long controlFieldId;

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

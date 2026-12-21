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
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The projection of the value in force of a field not marked many of an
 * item, one row per item and field (REA-0026 D16), written in the transaction
 * of every act that writes the field.
 *
 * <p>A later act moves the projected columns -- the value, its row and its
 * act -- and nothing else: the store grants UPDATE of those columns alone,
 * and the mapping writes the columns that changed and no other, so that the
 * statement the persistence provider issues names only those.
 */
@Entity
@DynamicUpdate
@Table(name = "item_field_value", schema = "worklist")
public class ItemFieldValue extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    @Column(name = "item_id", nullable = false, updatable = false)
    public UUID itemId;

    @Column(name = "control_field_id", nullable = false, updatable = false)
    public Long controlFieldId;

    /** The value row of the act in force. */
    @Column(name = "field_value_id", nullable = false)
    public Long fieldValueId;

    /** The last act that wrote the field. */
    @Column(name = "act_id")
    public Long actId;

    @Column(name = "boolean_value")
    public @Nullable Boolean booleanValue;

    @Column(name = "number_value")
    public @Nullable BigDecimal numberValue;

    @Column(name = "date_value")
    public @Nullable LocalDate dateValue;

    @Column(name = "text_value")
    public @Nullable String textValue;

    @Column(name = "choice_value_id")
    public @Nullable Long choiceValueId;

    /** The place of a choice in its enumeration, for a sort; absent for every other type. */
    @Column(name = "choice_ordinal")
    public @Nullable Integer choiceOrdinal;

    /** A copy of the item's type, for a listing. */
    @Column(name = "item_type_id", updatable = false)
    public @Nullable Long itemTypeId;

    /** A copy of the item's number, for a listing. */
    @Column(name = "item_number", updatable = false)
    public Long itemNumber;

    /** A copy of the field's name, for a listing. */
    @Column(name = "field_name", updatable = false)
    public String fieldName;

    /** The value in force, in the type of its field. */
    public TypedValue typed() {
        return new TypedValue(booleanValue, numberValue, dateValue, textValue, choiceValueId);
    }

    /** Moves the projection to a value written by a later act. */
    void move(FieldValue written, @Nullable Integer ordinal) {
        fieldValueId = written.id;
        actId = written.actId;
        booleanValue = written.booleanValue;
        numberValue = written.numberValue;
        dateValue = written.dateValue;
        textValue = written.textValue;
        choiceValueId = written.choiceValueId;
        choiceOrdinal = ordinal;
    }
}

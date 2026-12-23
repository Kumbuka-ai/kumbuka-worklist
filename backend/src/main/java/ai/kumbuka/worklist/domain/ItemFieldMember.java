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
import java.util.UUID;

/**
 * The projection of one element of the list in force of a field marked many
 * of an item (REA-0026 D16), written in the transaction of every act that
 * writes the field: a later act deletes the rows of the field and writes its
 * own. An empty list in force has no row here, and neither has a field with
 * members or of a type outside {@link ControlField#PROJECTED_TYPES} (REA-0027
 * D5, D24, D25).
 */
@Entity
@Immutable
@Table(name = "item_field_member", schema = "worklist")
public class ItemFieldMember extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    @Column(name = "item_id", nullable = false, updatable = false)
    public UUID itemId;

    @Column(name = "control_field_id", nullable = false, updatable = false)
    public Long controlFieldId;

    /** The list in force the element belongs to. */
    @Column(name = "field_list_id", nullable = false, updatable = false)
    public Long fieldListId;

    /** The place of the element in its list, from 0. */
    @Column(name = "ordinal", nullable = false, updatable = false)
    public Integer ordinal;

    @Column(name = "value_type", nullable = false, updatable = false)
    public String valueType;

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

    /** A copy of the item's type, for a listing. */
    @Column(name = "item_type_id", nullable = false, updatable = false)
    public Long itemTypeId;

    /** A copy of the item's number, for a listing. */
    @Column(name = "item_number", nullable = false, updatable = false)
    public Long itemNumber;

    /** A copy of the field's name, for a listing. */
    @Column(name = "field_name", nullable = false, updatable = false)
    public String fieldName;
}

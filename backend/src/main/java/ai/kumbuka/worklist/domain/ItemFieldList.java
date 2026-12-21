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

/**
 * The list an act writes for one control field marked many, written whole
 * (DEC-0060/C3): its elements stand in {@link ItemFieldListElement}, and a
 * list without elements is the empty list, distinct from a field never
 * written. Never changed.
 */
@Entity
@Immutable
@Table(name = "item_field_list", schema = "worklist")
public class ItemFieldList extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The act that wrote the list. */
    @Column(name = "act_id", nullable = false, updatable = false)
    public Long actId;

    @Column(name = "control_field_id", nullable = false, updatable = false)
    public Long controlFieldId;

    /** The type of the field, carried into the key that binds it. */
    @Column(name = "value_type", nullable = false, updatable = false)
    public String valueType;
}

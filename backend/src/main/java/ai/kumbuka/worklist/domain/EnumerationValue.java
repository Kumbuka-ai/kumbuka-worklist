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
 * One value of an enumeration, by its text and its place in the list, from 1.
 * Written by {@code define} and never changed.
 */
@Entity
@Immutable
@Table(name = "enumeration_value", schema = "worklist")
public class EnumerationValue extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The enumeration the value belongs to. */
    @Column(name = "enumeration_id", nullable = false, updatable = false)
    public Long enumerationId;

    /** The text a choice names the value by. */
    @Column(name = "value", nullable = false, updatable = false)
    public String value;

    /** The place of the value in its enumeration, from 1. */
    @Column(name = "ordinal", nullable = false, updatable = false)
    public Integer ordinal;
}

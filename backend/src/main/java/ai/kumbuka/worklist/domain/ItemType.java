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

import java.time.Instant;

/**
 * A type of item a scope declares (REA-0026 D15): the owner of a schema in
 * versions ({@link TypeSchemaVersion}).
 *
 * <p>Declared by {@code type_declare} alone and never minted by {@code define}
 * or by use (ADR-0012); its name is unique in its scope and never changes.
 * Withdrawing a type is not built. Every column is insert-only: the store
 * grants the runtime role SELECT and INSERT on the table, and UPDATE of the
 * one column {@link #createdAt}, which the service never writes. That column
 * grant is there for the lock of {@code define} and {@code activate} on the
 * row of their type, which PostgreSQL takes only for a role holding UPDATE of
 * a column of the table.
 */
@Entity
@Table(name = "item_type", schema = "worklist")
public class ItemType extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The name a caller names the type by, as {@code fields.type}. */
    @Column(name = "name", nullable = false, updatable = false)
    public String name;

    /** When the type was declared, by the service's clock. */
    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;
}

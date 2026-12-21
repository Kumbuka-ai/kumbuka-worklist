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

import java.time.Instant;

/**
 * One version of the schema of an item type (REA-0026 D13): its control
 * fields with their enumerations, numbered from 1 per type.
 *
 * <p>A version is written whole by {@code define} as a draft and enters force
 * once, through {@code activate}, which takes the version in force before it
 * out of force at the same instant; a version that is or was in force is
 * never put in force again. At most one version of a type is active, which
 * the store holds by a partial unique index. The three columns {@code
 * activate} moves are the only ones the runtime role may update.
 */
@Entity
@DynamicUpdate
@Table(name = "type_schema_version", schema = "worklist")
public class TypeSchemaVersion extends TenantScoped {

    /** A version written by {@code define} and not yet in force. */
    public static final String DRAFT = "draft";

    /** The version in force of its type. */
    public static final String ACTIVE = "active";

    /** A version that was in force and left it. */
    public static final String RETIRED = "retired";

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The item type whose schema this is a version of. */
    @Column(name = "item_type_id", nullable = false, updatable = false)
    public Long itemTypeId;

    /** The number of the version within its type, from 1. */
    @Column(name = "version", nullable = false, updatable = false)
    public Integer version;

    /** One of {@link #DRAFT}, {@link #ACTIVE}, {@link #RETIRED}. */
    @Column(name = "state", nullable = false)
    public String state;

    /** When the version was put in force; absent while it is a draft. */
    @Column(name = "activated_at")
    public @Nullable Instant activatedAt;

    /** When the version left force; absent while it never left it. */
    @Column(name = "left_force_at")
    public @Nullable Instant leftForceAt;

    /** When {@code define} wrote the version, by the service's clock. */
    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    /** Whether the version may be put in force: a draft that never was. */
    public boolean activatable() {
        return DRAFT.equals(state) && activatedAt == null;
    }

    /** Whether the version is the one in force of its type. */
    public boolean inForce() {
        return ACTIVE.equals(state);
    }

    /** Puts the version in force at the instant given. */
    void activate(Instant at) {
        state = ACTIVE;
        activatedAt = at;
    }

    /** Takes the version out of force at the instant given. */
    void leaveForce(Instant at) {
        state = RETIRED;
        leftForceAt = at;
    }
}

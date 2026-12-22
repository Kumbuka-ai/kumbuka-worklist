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

import java.time.Instant;
import java.util.UUID;

/**
 * An act on the control fields of an item (REA-0026 D11): its kind, its
 * time, and its provenance -- its actor, on whose behalf it acted, the
 * permission the call was checked for, its path and its authentication level
 * ({@link Provenance}).
 *
 * <p>Recorded for submit, for intake (create and submit in one act) and for
 * every later write of control fields; a draft writes none. The values an act
 * writes hang on it and are never changed, and the value in force of a field
 * is the one of the act with the highest id (DEC-0056/C10). Acts on one item
 * are serialized by a lock on the row of the item. Insert-only.
 */
@Entity
@Immutable
@Table(name = "item_act", schema = "worklist")
public class ItemAct extends TenantScoped {

    /** The kinds of act, as the store's check names them. */
    public enum Kind {
        /** The first act of an item, at its submit. */
        SUBMIT,
        /** The first act of an item created and submitted in one act. */
        INTAKE,
        /** A later write of the fields an update names. */
        UPDATE,
        /** The change of the type of an open item, with the fields it writes. */
        RETYPE;

        /** The kind as the store holds it. */
        public String token() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** The row's identity inside this service, allocated by the store; orders the acts. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The item the act writes. */
    @Column(name = "item_id", nullable = false, updatable = false)
    public UUID itemId;

    /** The kind, as {@link Kind#token()} names it. */
    @Column(name = "kind", nullable = false, updatable = false)
    public String kind;

    /** The calling subject, as the service derived it from the token. */
    @Column(name = "actor_subject", nullable = false, updatable = false)
    public String actorSubject;

    /** The person the acting identity belongs to; absent where the person acted directly. */
    @Column(name = "actor_owner_subject", updatable = false)
    public @Nullable String actorOwnerSubject;

    /** The permission the call was checked for. */
    @Column(name = "permission", updatable = false)
    public String permission;

    /** The path the act came by. */
    @Column(name = "path", nullable = false, updatable = false)
    public String path;

    /** The authentication level of the session the call came from; absent where it carried none. */
    @Column(name = "authentication_level", updatable = false)
    public @Nullable String authenticationLevel;

    /** When the act was written, by the service's clock. */
    @Column(name = "at", nullable = false, updatable = false)
    public Instant at;

    /** Records where the act comes from, as the surface derived it. */
    void attribute(Provenance provenance) {
        actorSubject = provenance.actorSubject();
        actorOwnerSubject = provenance.actorOwnerSubject();
        permission = provenance.permission();
        path = provenance.path().wireName();
        authenticationLevel = provenance.authenticationLevel();
    }
}

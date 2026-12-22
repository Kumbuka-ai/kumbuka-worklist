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
import java.util.Locale;

/**
 * An act on the schema of an item type (REA-0019 D12): a row of {@code
 * worklist.item_type_act}, appended by every committed {@code type_declare},
 * {@code define} and {@code activate}, one each.
 *
 * <p>Carries the provenance an act on an item carries: who made the call, on
 * whose behalf, by which permission, by which path and at which
 * authentication level, derived by the server and never accepted from a
 * caller ({@link Provenance}). No field value and no count. Written once, at
 * the insert, and never changed: the runtime role holds no {@code UPDATE} on
 * the table. No call of the service reads it.
 */
@Entity
@Immutable
@Table(name = "item_type_act", schema = "worklist")
public class ItemTypeAct extends TenantScoped {

    /** The three kinds of act on a schema, as the store names them. */
    public enum Kind {

        /** {@code type_declare}: the type came into being. */
        DECLARE,

        /** {@code define}: a version of its schema was written. */
        DEFINE,

        /** {@code activate}: a version of its schema was put in force. */
        ACTIVATE;

        /** The kind as the store writes it. */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The item type the act is on. */
    @Column(name = "item_type_id", nullable = false, updatable = false)
    public Long itemTypeId;

    /** The version the act defined or put in force; absent for a declaration. */
    @Column(name = "definition_version_id", updatable = false)
    public @Nullable Long definitionVersionId;

    /** The place of this act among the acts of its item type, from 1. */
    @Column(name = "sequence", nullable = false, updatable = false)
    public Integer sequence;

    /** The kind, as {@link Kind#wireName()} names it. */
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

    /** The path the call came by. */
    @Column(name = "path", updatable = false)
    public String path;

    /** The authentication level of the session the call came from; absent where it carried none. */
    @Column(name = "authentication_level", updatable = false)
    public @Nullable String authenticationLevel;

    /** The instant the call wrote into the type or the version it acted on. */
    @Column(name = "at", nullable = false, updatable = false)
    public Instant at;

    /**
     * An act of the kind given on an item type, at its place among the acts
     * of the type and at its instant.
     *
     * @param version  the version the act defined or put in force; absent for
     *                 {@link Kind#DECLARE}
     * @param sequence the place among the acts of the type, from 1
     */
    static ItemTypeAct of(ItemType type, @Nullable TypeSchemaVersion version, int sequence,
                          Kind kind, Provenance provenance, Instant at) {
        ItemTypeAct act = new ItemTypeAct();
        act.scopeId = type.scopeId;
        act.itemTypeId = type.id;
        act.definitionVersionId = version == null ? null : version.id;
        act.sequence = sequence;
        act.kind = kind.wireName();
        act.actorSubject = provenance.actorSubject();
        act.actorOwnerSubject = provenance.actorOwnerSubject();
        act.permission = provenance.permission();
        act.path = provenance.path().wireName();
        act.authenticationLevel = provenance.authenticationLevel();
        act.at = at;
        return act;
    }
}

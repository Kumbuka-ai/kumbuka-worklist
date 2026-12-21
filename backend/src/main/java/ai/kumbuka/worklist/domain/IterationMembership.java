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
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One item's membership of one iteration.
 *
 * <h2>Membership is an entity, not a column on the item</h2>
 *
 * That is what makes {@code planned} a QUERY rather than a status value, and
 * the orphan class — an item reading planned with no membership —
 * structurally impossible rather than merely forbidden. It was observed twice
 * in the predecessor, whose pair of columns exists only because a markdown
 * table cannot join.
 *
 * <h2>It is not an aggregate root, and it owns no conflict token</h2>
 *
 * A membership is ADDRESSED at its own address — the verb catalogue's mapping
 * table says {@code update} carries membership status addressed at the
 * membership — and it nevertheless presents the token of its
 * {@link Iteration}. Addressing and token ownership are two different things,
 * and this is the row where they come apart.
 *
 * <p>A token of its own would invert the ratification: the aggregate would be
 * the row again, and a reorder of twelve memberships would have to present
 * twelve tokens instead of the iteration's one.
 *
 * <h2>Its status is not the item's status, and it is not spelled the same</h2>
 *
 * {@code done} on a membership means completed IN THIS ITERATION; done on an
 * item means finished. The two carry different field names on the wire —
 * {@code membership_status} against {@code status} — and different
 * vocabularies, so that the two cannot be confused in a call.
 *
 * <p>The four states here are a small fixed set rather than a declared
 * vocabulary, and that asymmetry is deliberate: they are the platform's own
 * planning mechanism, not a scope's way of describing its work.
 *
 * <h2>Position is dense and rewritten as a whole on reorder</h2>
 *
 * A membership is addressed by its item and never by its position, so a
 * reorder moves nothing a caller is holding.
 */
@Entity
@Table(name = "iteration_membership", schema = "worklist")
@IdClass(IterationMembership.Key.class)
public class IterationMembership extends ScopeKeyed {

    /** In this iteration and not yet started. */
    public static final String TODO = "todo";
    /** Being worked. At most one per iteration, held by a partial unique index. */
    public static final String ACTIVE = "active";
    /** Completed in this iteration. Terminal. */
    public static final String DONE = "done";
    /** Taken out of this iteration's work without being completed. Terminal. */
    public static final String DROPPED = "dropped";

    /**
     * Every value {@link #status} admits, in the order the check constraint of
     * {@code V4__items.sql} lists them.
     */
    public static final List<String> STATUSES = List.of(TODO, ACTIVE, DONE, DROPPED);

    /**
     * The two that end this membership's part in the iteration.
     *
     * <p>What terminal means here is "this iteration is done with the item",
     * which is a different assertion from the item being finished — the item
     * may well be planned into the next iteration.
     */
    public static final Set<String> TERMINAL = Set.of(DONE, DROPPED);

    /** The iteration. Half of the identity, and the owner of the conflict token. */
    @Id
    @Column(name = "iteration_number", nullable = false)
    public Long iterationNumber;

    /** The item. The other half, and the address a caller holds. */
    @Id
    @Column(name = "item_number", nullable = false)
    public Long itemNumber;

    /** Dense within the iteration, rewritten as a whole on reorder. */
    @Column(name = "position", nullable = false)
    public int position;

    /** One of the four states above, and never one of the item's. */
    @Column(name = "status", nullable = false)
    public String status = TODO;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;

    /** Whether this iteration is still expected to do something with the item. */
    public boolean live() {
        return !TERMINAL.contains(status);
    }

    /**
     * The composite key, without the tenancy axis.
     *
     * <p>The table's primary key includes {@code tenant_id}, and this class
     * deliberately does not. The tenancy column is the aspect's: it is set by
     * the tenant resolver and appended to every lookup by Hibernate, so
     * naming it in the Java key would put it into signatures no caller
     * supplies it through. Within one tenant the pair below is unique, which
     * is the property a key needs.
     */
    public static class Key implements Serializable {

        private static final long serialVersionUID = 1L;

        /*
         * Absent only in the instance the persistence provider builds through
         * the no-argument constructor before it sets the key from the row.
         */
        public @Nullable UUID scopeId;
        public @Nullable Long iterationNumber;
        public @Nullable Long itemNumber;

        public Key() {
        }

        public Key(UUID scopeId, Long iterationNumber, Long itemNumber) {
            this.scopeId = scopeId;
            this.iterationNumber = iterationNumber;
            this.itemNumber = itemNumber;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key
                && Objects.equals(scopeId, key.scopeId)
                && Objects.equals(iterationNumber, key.iterationNumber)
                && Objects.equals(itemNumber, key.itemNumber);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scopeId, iterationNumber, itemNumber);
        }
    }
}

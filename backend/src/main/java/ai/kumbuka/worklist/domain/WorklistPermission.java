/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.util.Set;

/**
 * The permissions of this service, in the platform's catalogue spelling
 * {@code service.object.act}.
 *
 * <p>Constants rather than an enum, because a declaration names its permission
 * in an annotation, and an annotation takes a constant. Twelve, one per kind
 * of object and effect (catalogue A.3.3): reading every view, the six acts on
 * an item (create, update, withdraw, claim, accept and tag), the three acts on
 * the plan -- iterations, milestones and the memberships of an iteration --,
 * keeping a scope's vocabulary, and managing the schemas of its item types
 * ({@link #SCHEMA_MANAGE}: {@code type_declare}, {@code define} and
 * {@code activate}).
 * {@link #ITEM_CLAIM} and {@link #ITEM_ACCEPT} belong to verbs this service
 * has not built; no method declares them yet, and the role mapping grants them
 * all the same, as the catalogue does.
 *
 * <p>The transitions of an item have no permission of their own until the
 * catalogue gives each one (REA-0011 S15). Until then {@code discard}, which
 * deletes a draft, declares {@link #ITEM_WITHDRAW}, and {@code submit},
 * {@code start}, {@code return}, {@code close} of an item and {@code addendum}
 * declare {@link #ITEM_UPDATE}.
 *
 * <p>What a permission is held by is not decided here. Which roles carry which
 * of these is the role mapping of the edition ({@code platform.SystemRoles} in
 * the open core), and whether a call holds the permission its method declares
 * is decided once, by the permission check, before the method runs.
 */
public final class WorklistPermission {

    /** {@code read}, {@code query} and {@code validate}, on every view. */
    public static final String VIEW_READ = "worklist.view.read";

    /** {@code create} of an item. */
    public static final String ITEM_CREATE = "worklist.item.create";

    /**
     * {@code update} of an item, {@code relate}, {@code unrelate} and
     * {@code book}; until a permission per transition exists, {@code submit},
     * {@code start}, {@code return}, {@code close} of an item and
     * {@code addendum}.
     */
    public static final String ITEM_UPDATE = "worklist.item.update";

    /**
     * {@code withdraw} of an item, not built; until a permission per
     * transition exists, {@code discard} of a draft.
     */
    public static final String ITEM_WITHDRAW = "worklist.item.withdraw";

    /** {@code claim} of an item; not built. */
    public static final String ITEM_CLAIM = "worklist.item.claim";

    /** {@code accept} of an item; not built. */
    public static final String ITEM_ACCEPT = "worklist.item.accept";

    /** {@code tag_attach} and {@code tag_detach}. */
    public static final String ITEM_TAG = "worklist.item.tag";

    /** {@code create} of an iteration or a milestone. */
    public static final String PLAN_CREATE = "worklist.plan.create";

    /**
     * {@code update} of an iteration, a milestone or a membership, {@code plan},
     * {@code unplan} and {@code advance}: the acts on the plan.
     */
    public static final String PLAN_UPDATE = "worklist.plan.update";

    /** {@code close} of an iteration or a milestone. */
    public static final String PLAN_CLOSE = "worklist.plan.close";

    /**
     * Keeping a scope's vocabulary through the administration surface, and
     * reading it there: no verb, the REST resources under
     * {@code /api/{scope}/admin}. It addresses a scope; no scope role carries
     * it.
     */
    public static final String VOCABULARY_MANAGE = "worklist.vocabulary.manage";

    /**
     * {@code type_declare}, {@code define} and {@code activate}: declaring the
     * item types of a scope and writing and putting in force the versions of
     * their schemas (REA-0019 D7). Reading the control fields of an item is
     * {@link #VIEW_READ}.
     */
    public static final String SCHEMA_MANAGE = "worklist.schema.manage";

    /**
     * The argument a declaring method carries the addressed scope's slug in.
     * The check reads it by this name, so every such method names its
     * parameter {@code scope}.
     */
    public static final String SCOPE_ARGUMENT = "scope";

    /**
     * The core's catalogue: the twelve permissions above. A permission a
     * build checks without a call of its own is never one of these
     * (REA-0019 D19), which the start-up check of the declaration holds.
     */
    public static final Set<String> CATALOGUE = Set.of(VIEW_READ, ITEM_CREATE, ITEM_UPDATE,
        ITEM_WITHDRAW, ITEM_CLAIM, ITEM_ACCEPT, ITEM_TAG, PLAN_CREATE, PLAN_UPDATE, PLAN_CLOSE,
        VOCABULARY_MANAGE, SCHEMA_MANAGE);

    private WorklistPermission() {
        // Constants only; nothing to instantiate.
    }

    /**
     * The permission a call open on an object declares, by the table of the
     * declared doors: what an answer may offer under {@code next}, and never
     * what a call is allowed.
     */
    public static String of(OpenCallService.Call call) {
        return switch (call.verb()) {
            case READ, HISTORY -> VIEW_READ;
            case UPDATE -> call.member() == null && Selector.ITEM.equals(call.view())
                ? ITEM_UPDATE : PLAN_UPDATE;
            case CLOSE -> Selector.ITEM.equals(call.view()) ? ITEM_UPDATE : PLAN_CLOSE;
            case ADVANCE, PLAN, UNPLAN -> PLAN_UPDATE;
            case RELATE, UNRELATE, BOOK, ADDENDUM, SUBMIT, START, RETURN -> ITEM_UPDATE;
            case DISCARD -> ITEM_WITHDRAW;
            case TAG_ATTACH, TAG_DETACH -> ITEM_TAG;
        };
    }
}

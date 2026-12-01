/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * The permissions of this service, in the platform's catalogue spelling
 * {@code service.object.act}.
 *
 * <p>Constants rather than an enum, because a declaration names its permission
 * in an annotation, and an annotation takes a constant. Ten, one per kind of
 * object and effect (catalogue A.3.3): reading every view, the five acts on an
 * item, and the three acts on the plan -- iterations, milestones and the
 * memberships of an iteration. {@link #ITEM_WITHDRAW}, {@link #ITEM_CLAIM} and
 * {@link #ITEM_ACCEPT} belong to verbs this service has not built; no method
 * declares them yet, and the role mapping grants them all the same, as the
 * catalogue does.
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

    /** {@code update} of an item, {@code relate}, {@code unrelate} and {@code book}. */
    public static final String ITEM_UPDATE = "worklist.item.update";

    /** {@code withdraw} of an item; not built. */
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
     * The argument a declaring method carries the addressed scope's slug in.
     * The check reads it by this name, so every such method names its
     * parameter {@code scope}.
     */
    public static final String SCOPE_ARGUMENT = "scope";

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
            case READ -> VIEW_READ;
            case UPDATE -> call.member() == null && Selector.ITEM.equals(call.view())
                ? ITEM_UPDATE : PLAN_UPDATE;
            case CLOSE -> PLAN_CLOSE;
            case ADVANCE, PLAN, UNPLAN -> PLAN_UPDATE;
            case RELATE, UNRELATE, BOOK -> ITEM_UPDATE;
            case TAG_ATTACH, TAG_DETACH -> ITEM_TAG;
        };
    }
}

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.security.quarkus.CurrentCallFacts;
import ai.kumbuka.security.quarkus.ScopePermission;
import ai.kumbuka.worklist.domain.WorklistPermission;
import ai.kumbuka.worklist.platform.ScopeDirectory;
import ai.kumbuka.worklist.platform.ScopeDirectory.Access;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The declared doors into a scope: one per verb and the selector it acts on,
 * each declaring the one permission the catalogue gives it.
 *
 * <p>Every path of a verb passes exactly one of these before anything about
 * the scope is read, and none reaches the domain past them: the scope's
 * technical identity, which every domain call takes, is handed out here and
 * nowhere else, because this is the one class of the surface that asks the
 * scope directory. The permission check of the binding decides the declared
 * permission against the facts of the call before a door opens -- a scope
 * outside the call's set is answered as one that does not exist, a missing
 * permission as a refused one -- and the door then resolves the scope and keeps
 * its object rules: a private scope is none this service serves, and a locked
 * one refuses a write. No door looks at a role, a permission or a write right
 * of its own.
 *
 * <p>The doors stand apart from the verbs, because the verbs hold the grammar
 * of an address and the grammar answers before the scope is looked at: the
 * check runs before the method it guards, and a declaration on a verb would
 * answer a malformed address on a scope the caller cannot see with
 * {@code NOT_FOUND} rather than with the grammar's own refusal.
 *
 * <p>Each door addresses the scope through its argument {@code scope}, the
 * slug the call named; the check reads no technical identity. The table, from
 * the permission catalogue:
 *
 * <ul>
 *   <li>{@code read}, {@code query}, {@code validate} on every view, and
 *       {@code readMembership}: {@code worklist.view.read};</li>
 *   <li>{@code createItem}: {@code worklist.item.create};
 *       {@code createIteration}, {@code createMilestone}:
 *       {@code worklist.plan.create};</li>
 *   <li>{@code updateItem}, {@code relate}, {@code unrelate}, {@code book}:
 *       {@code worklist.item.update};</li>
 *   <li>the transitions of an item -- {@code submit}, {@code start},
 *       {@code returnItem}, {@code closeItem} -- and {@code addendum}:
 *       {@code worklist.item.update}; {@code discard}:
 *       {@code worklist.item.withdraw}. Both until the catalogue gives each
 *       transition a permission of its own (REA-0011 S15);</li>
 *   <li>{@code updateIteration}, {@code updateMilestone},
 *       {@code updateMembership}, {@code plan}, {@code unplan},
 *       {@code advance}: {@code worklist.plan.update};</li>
 *   <li>{@code closeIteration}, {@code closeMilestone}:
 *       {@code worklist.plan.close};</li>
 *   <li>{@code tagAttach}, {@code tagDetach}: {@code worklist.item.tag};</li>
 *   <li>{@code declareType}, {@code define}, {@code activate}, the item
 *       types of a scope and the versions of their schemas:
 *       {@code worklist.schema.manage};</li>
 *   <li>{@code readVocabulary}, {@code keepVocabulary}, the administration
 *       surface of a scope's vocabulary: {@code worklist.vocabulary.manage};</li>
 *   <li>the paths that only refuse -- {@code uncarried} (a verb of another
 *       scheme, or a verb at a view that does not carry it, such as
 *       {@code close} at a workstream), {@code unbuilt} and
 *       {@code requireVisible}: {@code worklist.view.read}.</li>
 * </ul>
 */
@ApplicationScoped
public class ScopeEntrance {

    /** The permission of each door, by its name, read once from its declaration. */
    private static final Map<String, String> DECLARED = new ConcurrentHashMap<>();

    @Inject ScopeDirectory scopes;
    @Inject CurrentCallFacts facts;

    /**
     * A scope the call was admitted to, as the verbs go on with it.
     *
     * @param scopeId     the scope's technical identity, which the domain
     *                    takes
     * @param writable    whether the scope's own state admits a write: it is
     *                    unlocked
     * @param permissions the permissions the call holds in this service, from
     *                    the facts the check decided on: what an answer may
     *                    offer, never what a call may do
     * @param checked     the one permission the door declares and the call was
     *                    checked for, which an act of the call records as its
     *                    permission
     */
    public record Entered(UUID scopeId, boolean writable, Set<String> permissions,
                          String checked) {
    }

    // ----------------------------------------------------------------------
    // Reading
    // ----------------------------------------------------------------------

    /**
     * {@code read}, on every view, and {@code history}, the history of a
     * control field of an item: the permission to read the control fields of
     * an item and their history is the read permission of the item
     * (REA-0019 D7), so both pass through one door.
     */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered read(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /** {@code query}, on every view. */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered query(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /** {@code validate}, on every view. */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered validate(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /** {@code read} of a membership. */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered readMembership(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    // ----------------------------------------------------------------------
    // Creating
    // ----------------------------------------------------------------------

    /** {@code create} of an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_CREATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered createItem(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code create} of an iteration. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_CREATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered createIteration(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code create} of a milestone. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_CREATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered createMilestone(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The acts on an item
    // ----------------------------------------------------------------------

    /** {@code update} of an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered updateItem(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code relate}, at an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered relate(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code unrelate}, at an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered unrelate(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /**
     * {@code book}, at an item: an entry of the item's fulfilment ledger, which
     * is part of the item, so an update of it (catalogue N2, N4).
     */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered book(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code addendum}, at an item: a text beside its frozen content. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered addendum(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code tag_attach}, at an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_TAG, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered tagAttach(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code tag_detach}, at an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_TAG, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered tagDetach(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The transitions of an item
    // ----------------------------------------------------------------------

    /** {@code submit} of a draft. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered submit(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code discard} of a draft, which deletes it. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_WITHDRAW,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered discard(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code start} of an open item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered start(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code return} of an item in progress. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered returnItem(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code close} of an item. */
    @PermissionsAllowed(value = WorklistPermission.ITEM_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered closeItem(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The acts on the plan
    // ----------------------------------------------------------------------

    /** {@code update} of an iteration. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered updateIteration(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code update} of a milestone. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered updateMilestone(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /**
     * {@code update} of a membership: {@code plan} and {@code unplan} change
     * the membership of the iteration and are acts on the plan, and so is
     * changing one.
     */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered updateMembership(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code plan}, at an iteration. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered plan(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code unplan}, at an iteration. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered unplan(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code advance}, at the iteration view. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_UPDATE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered advance(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code close} of an iteration. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_CLOSE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered closeIteration(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code close} of a milestone. */
    @PermissionsAllowed(value = WorklistPermission.PLAN_CLOSE, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered closeMilestone(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The item types and the versions of their schemas
    // ----------------------------------------------------------------------

    /** {@code type_declare}, at the item view. */
    @PermissionsAllowed(value = WorklistPermission.SCHEMA_MANAGE,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered declareType(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code define}, at the item view. */
    @PermissionsAllowed(value = WorklistPermission.SCHEMA_MANAGE,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered define(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    /** {@code activate}, at the item view. */
    @PermissionsAllowed(value = WorklistPermission.SCHEMA_MANAGE,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered activate(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The administration surface
    // ----------------------------------------------------------------------

    /** A read of the scope's vocabulary on the administration surface. */
    @PermissionsAllowed(value = WorklistPermission.VOCABULARY_MANAGE,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered readVocabulary(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /**
     * A write of the scope's vocabulary on the administration surface: a
     * declaration, a withdrawal, a setting.
     */
    @PermissionsAllowed(value = WorklistPermission.VOCABULARY_MANAGE,
        permission = ScopePermission.class, params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered keepVocabulary(String subject, String scope) {
        return entered(subject, scope, Access.WRITE);
    }

    // ----------------------------------------------------------------------
    // The paths that only refuse
    // ----------------------------------------------------------------------

    /**
     * A verb this address does not carry: a verb of another scheme, or a verb
     * of this one at a view that does not carry it. Its refusal follows the
     * door, behind the scope's visibility, as every refusal about a scope does.
     */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered uncarried(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /** A verb of this scheme this service has not built. */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered unbuilt(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    /**
     * The scope's visibility alone, before an adapter refuses an argument the
     * call left out: a stranger is told the scope is not there first.
     */
    @PermissionsAllowed(value = WorklistPermission.VIEW_READ, permission = ScopePermission.class,
        params = WorklistPermission.SCOPE_ARGUMENT)
    public Entered requireVisible(String subject, String scope) {
        return entered(subject, scope, Access.READ);
    }

    // ----------------------------------------------------------------------

    /**
     * The scope behind an open door, with its object rules kept, and the
     * permission the door declares.
     *
     * <p>The permission is read from the declaration of the door that called
     * this, the method of this class right above it on the stack, and from
     * nothing else: the declaration is what the check decided on, so an act
     * records the permission it was checked for, and a door whose declaration
     * changes changes what its acts record with it, with no second list to
     * keep in step.
     */
    private Entered entered(String subject, String scope, Access access) {
        ScopeDirectory.ScopeAccess resolved = scopes.resolve(subject, scope, access);
        return new Entered(resolved.scopeId(), resolved.writable(),
            Set.copyOf(facts.facts().permissions()), declaredByCaller());
    }

    /** The permission the door that called {@link #entered} declares. */
    private static String declaredByCaller() {
        String door = StackWalker.getInstance().walk(frames -> frames
            .skip(2)
            .filter(frame -> frame.getClassName().equals(ScopeEntrance.class.getName()))
            .findFirst()
            .map(StackWalker.StackFrame::getMethodName)
            .orElseThrow(() -> new IllegalStateException("a door of the scope entrance "
                + "opens a scope")));
        return declared(door);
    }

    /**
     * The permission the door of that name declares, as its
     * {@link PermissionsAllowed} names it.
     *
     * @throws IllegalStateException where no door of that name declares exactly one
     */
    static String declared(String door) {
        return DECLARED.computeIfAbsent(door, name -> {
            for (Method method : ScopeEntrance.class.getDeclaredMethods()) {
                PermissionsAllowed declaration = method.getAnnotation(PermissionsAllowed.class);
                if (method.getName().equals(name) && declaration != null
                        && declaration.value().length == 1) {
                    return declaration.value()[0];
                }
            }
            throw new IllegalStateException("a door declares one permission: " + name);
        });
    }
}

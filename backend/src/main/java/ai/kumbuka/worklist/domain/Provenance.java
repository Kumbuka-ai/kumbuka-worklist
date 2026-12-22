/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * Where an act comes from: who made the call, on whose behalf, by which
 * permission, by which path, and at which authentication level.
 *
 * <p>An act on the control fields of an item ({@link ItemAct}) and an act on
 * the schema of an item type ({@link ItemTypeAct}) carry it. It is built by
 * the surface from the verified identity of the call and the permission the
 * declared door of the call was checked for, and never from an argument of
 * the caller (ADR-0022/C2, C5). Nothing here decides whether the permission
 * was held or the path admits the act: the writer records what it is handed,
 * and the store refuses a combination its checks do not admit, an
 * authentication level on the path {@code interface} among them.
 *
 * <p>In the community edition every call arrives over an interface, so the
 * owner and the authentication level are empty and the path is
 * {@link Path#INTERFACE} ({@link #ofInterface}).
 *
 * @param actorSubject        the subject of the identity that made the call, from
 *                            its token
 * @param actorOwnerSubject   the subject of the person the acting identity belongs
 *                            to; absent where the person acted directly
 * @param permission          the one permission the call was checked for, in the
 *                            catalogue spelling of {@link WorklistPermission}
 * @param path                the path the call arrived by
 * @param authenticationLevel the authentication level of the session the call came
 *                            from; absent where the call carried none
 */
public record Provenance(String actorSubject, @Nullable String actorOwnerSubject,
                         String permission, Path path, @Nullable String authenticationLevel) {

    /** The two paths an act arrives by. */
    public enum Path {

        /** Over an interface, by a delegated identity. */
        INTERFACE,

        /** In the console, by the person acting directly. */
        CONSOLE;

        /** The path as the store writes it. */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public Provenance {
        Objects.requireNonNull(actorSubject, "actorSubject");
        Objects.requireNonNull(permission, "permission");
        Objects.requireNonNull(path, "path");
    }

    /**
     * The provenance of a call over an interface: the subject of its token and
     * the permission it was checked for, with no owner and no authentication
     * level.
     */
    public static Provenance ofInterface(String actorSubject, String permission) {
        return new Provenance(actorSubject, null, permission, Path.INTERFACE, null);
    }
}

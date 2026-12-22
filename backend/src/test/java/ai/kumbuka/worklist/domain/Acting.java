/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

/**
 * The provenance a probe hands a domain service it calls directly, past the
 * surface that derives it in the running service: the subject the probe acts
 * as, over an interface, checked for the permission the declared door of the
 * call it stands in for declares.
 *
 * <p>Only a probe that calls the surface proves which permission an act
 * records; these exist so that probes about something else can call the
 * domain at all.
 */
public final class Acting {

    /** The subject a probe acts as where it names none of its own. */
    public static final String SUBJECT = "probe-subject";

    private Acting() {
    }

    /** {@code create} of an item, under {@code worklist.item.create}. */
    public static Provenance creating(String subject) {
        return Provenance.ofInterface(subject, WorklistPermission.ITEM_CREATE);
    }

    /** {@code update} or {@code submit} of an item, under {@code worklist.item.update}. */
    public static Provenance updating(String subject) {
        return Provenance.ofInterface(subject, WorklistPermission.ITEM_UPDATE);
    }

    /**
     * {@code type_declare}, {@code define} and {@code activate}, under
     * {@code worklist.schema.manage}.
     */
    public static Provenance managingSchemas(String subject) {
        return Provenance.ofInterface(subject, WorklistPermission.SCHEMA_MANAGE);
    }

    /** {@link #managingSchemas} as {@link #SUBJECT}. */
    public static Provenance managingSchemas() {
        return managingSchemas(SUBJECT);
    }
}

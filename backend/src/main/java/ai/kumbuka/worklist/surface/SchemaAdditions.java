/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import java.util.List;

/**
 * The members a build adds to an entry of {@code fields.schema} of {@code
 * define}, beyond the six the core reads ({@code name}, {@code type}, {@code
 * enumeration}, {@code many}, {@code required}, {@code parent}), and the field
 * types it carries beyond the community catalogue (REA-0019 D18; ADR-0018/C12;
 * ADR-0039).
 *
 * <p><strong>How a build adds them.</strong> The community build carries
 * {@link CommunitySchemaAdditions}, which adds none. A build that adds members
 * or types carries its own bean of this type as a CDI alternative with a
 * priority, as it replaces the type check (REA-0026 D26). The bean container
 * of this service resolves beans and the alternatives it enables when the
 * application is built, so what the declaration of {@code define} carries is
 * fixed with the build: there is no switch and nothing is looked for at run
 * time.
 *
 * <p><strong>Who reads it.</strong> Every reader of the declaration is handed
 * the one bean the build resolved: the document {@code GET /api/declaration}
 * serves, and with it its version; the start-up check of the declaration; the
 * tool list of the assistant surface; and the form check of {@code define},
 * which the verb surface hands the names of the members declared here. The
 * description of {@code fields} of {@code define} is generated: the core's
 * text, then the types declared here and then the members, each in its order,
 * with its name, for a member its type and whether it is required, and its
 * description. The shape of the declaration stays as it is; with nothing added
 * the description is the core's text alone.
 *
 * <p><strong>What the core does with them.</strong> The form check hands each
 * added member that arrived, unread and under its declared name, to the type
 * check; a member of an entry that neither the core nor this bean declares
 * reaches no check and is refused by the core as {@code
 * CONTRACT_FIELD_UNDECLARED} at the path of its entry. Whether an added member
 * is required, which values it takes, and whether a field of an added type is
 * taken, is the type check's to decide: the core states the first in the
 * description and checks none of them. An added member whose name repeats one
 * of the core's six or one declared before it, and an added type whose name
 * repeats a community type or one declared before it, refuse the start of the
 * service.
 *
 * <p>The core names none of the members and none of the types a build adds
 * (ADR-0018/C12).
 */
public interface SchemaAdditions {

    /** The members added to an entry of {@code fields.schema}, in their order. */
    List<Member> members();

    /** The field types carried beyond the community catalogue, in their order. */
    List<FieldType> types();

    /**
     * One member a build adds to an entry of {@code fields.schema}.
     *
     * @param name        the member's name, as a caller sends it
     * @param type        the JSON type of its value
     * @param required    whether the description calls it required; the type check
     *                    holds it, the core does not
     * @param description the text the description of {@code fields} carries for it
     */
    record Member(String name, SurfaceDeclaration.ArgumentType type, boolean required,
                  String description) {
    }

    /**
     * One field type a build carries beyond the community catalogue.
     *
     * @param name        the type's name, as an entry names it under {@code type}
     * @param description the text the description of {@code fields} carries for it
     */
    record FieldType(String name, String description) {
    }
}

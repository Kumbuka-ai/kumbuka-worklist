/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import io.quarkus.qute.i18n.MessageBundles;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;

/**
 * Refuses to bring the service up on a declaration it cannot serve (C5.6).
 *
 * <p>A guard at start-up rather than a test, because a test asserts the
 * declaration that was committed and this asserts the declaration that was
 * deployed: a build that packaged an older class or a bundle that lost a text
 * differs exactly there.
 *
 * <p>Two stages. {@link SurfaceDeclaration#requireServable} checks the
 * additions of the build ({@link SchemaAdditions}: no permission the build
 * checks without a call of its own that is blank, of the core's catalogue or
 * named twice, no added member named as a
 * member of the core or twice, no added type named as a community type or
 * twice), the verbs and the texts they are worded by; then the guard builds
 * the document {@code GET /api/declaration} serves, by the method the resource calls,
 * {@link DeclarationDocument#document(SchemaAdditions)}, with the bean the
 * resource is handed, and {@link
 * DeclarationDocument#requireServable} checks that document: every call once,
 * each described within the budget, each argument described, every refusal a
 * call names among the document's reasons. For the verbs the second stage is
 * the one that decides, since a fault in projecting the verbs into the document passes the
 * first. In this service the refusals and the catalogue are one enum, so the
 * last condition cannot fail for the real document; it holds the projection of
 * the two to each other. {@code DeclarationGuardTest} observes each
 * check refusing, {@code SchemaAdditionsDeclarationTest} the first stage
 * refusing the additions it is handed. That the guard hands it the bean the
 * build resolved, and so refuses the start, is held by the code of {@code
 * onStart}; no test starts the service with refused additions.
 *
 * <p>That every served verb has a route and every route a declared verb is a
 * statement about the REST adapter and is checked by the route test of that
 * adapter, {@code RestRouteFormTest}.
 */
@ApplicationScoped
public class DeclarationGuard {

    /** What the build adds to the declaration of {@code define}, the bean the document is built with. */
    @Inject SchemaAdditions added;

    void onStart(@Observes StartupEvent event) {
        SurfaceDeclaration.requireServable(MessageBundles.get(ToolDescriptions.class),
            MessageBundles.get(ArgumentDescriptions.class), added);
        Map<String, Object> document = DeclarationDocument.document(added);
        DeclarationDocument.requireServable(document);
        PlatformLog.declarationServed(Count.of(SurfaceDeclaration.verbs()),
            Count.of(List.of(RefusalCode.values())));
    }
}

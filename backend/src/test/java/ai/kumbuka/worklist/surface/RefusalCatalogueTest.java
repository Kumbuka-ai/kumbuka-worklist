/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.WorklistException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The start-up check of DEC-0043 R12, observed refusing.
 *
 * <p>{@link RefusalCatalogueGuard} runs {@link RefusalCatalogue#requireDeclared}
 * at start-up over {@link RefusalCode}. That every real code is declared with
 * its message and remedy is the kit's {@code RefusalCatalogueGuardProbe},
 * against the declaration the build writes; this class runs the check over a
 * set with one planted code that the bundles do not word, where it must refuse
 * and name the code.
 */
class RefusalCatalogueTest {

    /** The real catalogue's first code, and one nobody declared a text for. */
    enum Planted {
        NOT_FOUND,
        PLANTED_UNDECLARED
    }

    @Test
    void the_check_refuses_a_code_without_a_text() {
        assertThatThrownBy(() -> RefusalCatalogue.requireDeclared(Planted.class))
            .as("RED STATE, observed: a planted code that no bundle words must stop the "
                + "service from starting, and the refusal names it")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("missing:RefusalMessages.plantedUndeclared")
            .hasMessageContaining("missing:RefusalRemedies.plantedUndeclared");
    }

    @Test
    void the_check_holds_a_wording_apart_against_the_bundles_in_both_directions() {
        RefusalCatalogue.requireDeclared(RefusalCode.class);
        assertThatThrownBy(() -> RefusalCatalogue.requireDeclared(RefusalCode.class,
                List.of("listingRefused", "plantedApart")))
            .as("RED STATE, observed: a planted wording apart that no bundle words stops the "
                + "start, and the refusal names it")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("missing:RefusalMessages.plantedApart")
            .hasMessageContaining("missing:RefusalRemedies.plantedApart");
        assertThatThrownBy(() -> RefusalCatalogue.requireDeclared(RefusalCode.class, List.of()))
            .as("a bundle that words the listing refusal the catalogue no longer holds apart "
                + "stops the start as well")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("undeclared:RefusalMessages.listingRefused")
            .hasMessageContaining("undeclared:RefusalRemedies.listingRefused");
    }

    @Test
    void a_refused_listing_and_a_refused_write_are_worded_apart_under_role_insufficient() {
        assertThat(RefusalCode.of(WorklistException.Reason.LISTING_REFUSED))
            .isEqualTo(RefusalCode.ROLE_INSUFFICIENT);
        assertThat(RefusalCode.of(WorklistException.Reason.WRITE_REFUSED))
            .isEqualTo(RefusalCode.ROLE_INSUFFICIENT);
        assertThat(RefusalCatalogue.wordedApart(RefusalCode.ROLE_INSUFFICIENT))
            .containsExactly("listingRefused", "writeRefused");
        assertThat(RefusalCatalogue.wordedApart(RefusalCode.SCOPE_READ_ONLY)).isEmpty();
    }

    @Test
    void the_name_of_a_code_in_the_bundles_is_its_lower_camel_case() {
        assertThat(RefusalCatalogue.methodName(RefusalCode.SELECTOR_DECLARED_NOT_WRITTEN))
            .isEqualTo("selectorDeclaredNotWritten");
    }
}

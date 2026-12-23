/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The codes {@code define} declares in the declaration the router builds its
 * forms from.
 *
 * <p>{@code define} refuses a version with more than 1,000 entries in {@code
 * fields.schema} as {@code INVALID_VALUE} (REA-0019 D17), so its declaration
 * names that code beside the codes of the contract. The served document is
 * compared with its transcription in {@code DeclarationConformanceIT}; this
 * asks the declaration itself. The expectations are written here from the
 * order.
 */
class DefineDeclarationTest {

    @Test
    void define_names_invalid_value_beside_the_codes_of_the_contract() {
        SurfaceDeclaration.Verb define = SurfaceDeclaration.verb("define").orElseThrow();

        assertThat(define.reasons())
            .as("a schema of more than 1,000 entries, and the codes of the contract")
            .contains(RefusalCode.INVALID_VALUE, RefusalCode.VERB_UNCARRIED,
                RefusalCode.CONTRACT_FIELD_UNDECLARED, RefusalCode.CONTRACT_FIELD_MISSING,
                RefusalCode.CONTRACT_FIELD_MISTYPED, RefusalCode.CONTRACT_VALUE_UNENUMERATED);
    }
}

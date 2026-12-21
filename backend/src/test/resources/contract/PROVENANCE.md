<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Where `canonical-forms.md` came from

`canonical-forms.md` is the shared table of canonical forms of REA-0026 D23
and annex A5 (DEC-0060/C6; REA-0027 annex A5), copied verbatim as test data on
2026-12-21 from

    Kumbuka-ai/kumbuka-dispatch @ 5d46ad476c07309e742517a0f3456540653cdc27
    backend/src/test/resources/contract/canonical-forms.md

with its licence header and the reading of the table that comes with it. The
copy is byte for byte the file at that commit (SHA-256
`8c36a564301fa9947d42ccd01eb2a182fbccde03282f63677c9f16e8f2bdf5dc`). It is the
expectation of `CanonicalFormTest`, which reads it row by row. The dispatch
service carries its own copy (REA-0026 D8), and the two services share no code
(ADR-0027/C1 to C3).

A row of the table that the service does not meet is a defect of the service
or a question about the table; the table is not changed here to make a row
pass.

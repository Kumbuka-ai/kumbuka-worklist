<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The template store line

`dispatch-store/` holds the eleven migrations V1 to V11 of the store line of
the dispatch service, byte for byte as they lie in

- repository: `Kumbuka-ai/kumbuka-dispatch`
- commit: `5d46ad476c07309e742517a0f3456540653cdc27`
- path: `backend/src/main/resources/db/store/`

`StoreLineParityIT` applies them to an empty database and compares the
tables they create with their counterparts of this service's line;
`TemplateLinePinTest` holds every file to its git blob hash at that commit.
No Flyway of the service reads this directory. A new version of the template
is taken by replacing the files and the hashes together.

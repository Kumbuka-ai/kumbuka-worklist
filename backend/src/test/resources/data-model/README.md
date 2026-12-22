<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The attribute migrations of the previous line

`wave-b-attributes/` holds the two migrations that declared the attribute
tables `attribute_definition` and `attribute_option` of the migration line
this service's store line replaced, byte for byte as they lie in

- repository: `Kumbuka-ai/kumbuka-worklist`
- commit: `7928de6cf7df59c33b970c89e103a127cdd2e9a5`
- path: `backend/src/main/resources/db/migration/` (`V4__item_domain.sql`,
  `V14__attribute_type_text_list.sql`)

`AttributeMappingTest` reads them and checks Part 2 of
`docs/data-model/store-line.md` against them; `TemplateLinePinTest` holds
both files to their git blob hashes at that commit. No Flyway reads this
directory.

<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The shared table of canonical forms (REA-0026 D23)

Copied verbatim as test data; its origin is named in `PROVENANCE.md`.

| Nr | Typ | many | Eingabe (JSON) | Kanonisch |
|---|---|---|---|---|
| 1 | boolean | nein | `true` | `true` |
| 2 | boolean | nein | `false` | `false` |
| 3 | number | nein | `0` | `"0"` |
| 4 | number | nein | `-0` | `"0"` |
| 5 | number | nein | `-0.0` | `"0"` |
| 6 | number | nein | `0.1` | `"0.1"` |
| 7 | number | nein | `1.50` | `"1.5"` |
| 8 | number | nein | `100` | `"100"` |
| 9 | number | nein | `1e3` | `"1000"` |
| 10 | number | nein | `2.5E-3` | `"0.0025"` |
| 11 | number | nein | `-12.3400` | `"-12.34"` |
| 12 | number | nein | `123456789012345678901234567890` | `"123456789012345678901234567890"` |
| 13 | number | nein | `0.123456789012345678901234567890` | `"0.12345678901234567890123456789"` |
| 14 | date | nein | `"2026-12-10"` | `"2026-12-10"` |
| 15 | text | nein | `"plain"` | `"plain"` |
| 16 | text | nein | `e` gefolgt von U+0301 (zwei Codepunkte) | hex `22 c3 a9 22` |
| 17 | text | nein | U+00E9 (ein Codepunkt) | hex `22 c3 a9 22` |
| 18 | text | nein | `"a\"b\\c/d"` | `"a\"b\\c/d"` |
| 19 | text | nein | `"line\nnext\ttab\u0001"` | `"line\nnext\ttab\u0001"` |
| 20 | text | nein | U+1F600 (ein Codepunkt ausserhalb der Basisebene) | hex `22 f0 9f 98 80 22` |
| 21 | choice | nein | `"high"` | `"high"` |
| 22 | ref | nein | `"document://acme/report/7"` | `"document://acme/report/7"` |
| 23 | secret_ref | nein | `"vault:prod/db.password"` | `"vault:prod/db.password"` |
| 24 | text | ja | `["b","a"]` | `["b","a"]` |
| 25 | number | ja | `[1.0, 0.10, -0]` | `["1","0.1","0"]` |
| 26 | choice | ja | `[]` | `[]` |

Lesart der Tabelle: Escapes in Zeichenketten folgen RFC 8785 (wie ECMAScript `JSON.stringify`): `"` und `\` mit Backslash, die Steuerzeichen U+0008, U+0009, U+000A, U+000C, U+000D als `\b \t \n \f \r`, die uebrigen unter U+0020 als `\u00xx` mit kleinen Hexziffern; alles andere, auch `/` und Zeichen ausserhalb von ASCII, steht als UTF-8 unverschluesselt. Ein Array hat keine Leerzeichen. Die NFC-Normalisierung gilt nur der kanonischen Form; gespeichert wird der Text wie gesendet (Zeile 16 speichert und liest `e` gefolgt von U+0301).

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.Normalizer;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The canonical form of the value of a control field (DEC-0060/C6): the
 * RFC 8785 serialisation of its JSON form, in which a boolean is a JSON
 * boolean; a number a JSON string that holds the value exactly, without
 * trailing zeros and with 0 for a negative zero; a date the string
 * YYYY-MM-DD; a text the string of the stored text in Unicode NFC; a choice
 * the name of its value; a ref and a secret_ref their string; and a field
 * marked many a JSON array in the order of its list, without spaces.
 *
 * <p>A string is escaped as RFC 8785 escapes it: the quotation mark and the
 * backslash with a backslash, U+0008, U+0009, U+000A, U+000C and U+000D as
 * {@code \b \t \n \f \r}, every other character below U+0020 as a
 * backslash, the letter u and four small hex digits, and every other
 * character as it stands.
 *
 * <p>Only the form of a commitment (DEC-0060/C12): no path of the service
 * calls it before the audit hooks, and nothing stores, salts or commits it
 * (REA-0026 D23). The text it normalises is stored as it was sent. The
 * dispatch service makes the same form with a class of its own; the two share
 * no code (ADR-0027/C1), and each is held to the shared table of canonical
 * forms by a test of its own.
 */
final class CanonicalForm {

    private CanonicalForm() {
    }

    /**
     * The canonical form of a value as the wire carries it.
     *
     * @param type  the type of its field, as the store names it
     * @param many  whether the field is marked many, and the value a list
     * @param value a boolean, a number as an exact decimal or an integer, a
     *              string for every other type; a list of them for a field
     *              marked many
     * @throws IllegalArgumentException for a value not of the form its type
     *         and mark name
     */
    static String of(String type, boolean many, Object value) {
        if (many) {
            if (!(value instanceof List<?> list)) {
                throw new IllegalArgumentException("a field marked many holds a list");
            }
            return list.stream().map(element -> single(type, element))
                .collect(Collectors.joining(",", "[", "]"));
        }
        return single(type, value);
    }

    private static String single(String type, Object value) {
        return switch (type) {
            case "boolean" -> {
                if (!(value instanceof Boolean flag)) {
                    throw new IllegalArgumentException("a boolean is true or false");
                }
                yield flag.toString();
            }
            case "number" -> quoted(number(value));
            case "text" -> quoted(Normalizer.normalize(text(value), Normalizer.Form.NFC));
            case "date", "choice", "ref", "secret_ref" -> quoted(text(value));
            default -> throw new IllegalArgumentException("a type of the community catalogue");
        };
    }

    /** A number as the digits of its exact value: no exponent, no trailing zero, 0 for zero. */
    private static String number(Object value) {
        BigDecimal decimal;
        if (value instanceof BigDecimal exact) {
            decimal = exact;
        } else if (value instanceof BigInteger whole) {
            decimal = new BigDecimal(whole);
        } else if (value instanceof Integer || value instanceof Long) {
            decimal = BigDecimal.valueOf(((Number) value).longValue());
        } else {
            throw new IllegalArgumentException("a number is an exact decimal");
        }
        return decimal.signum() == 0 ? "0" : decimal.stripTrailingZeros().toPlainString();
    }

    private static String text(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("a value of this type is a string");
        }
        return text;
    }

    /** A JSON string as RFC 8785 writes it. */
    private static String quoted(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.erdtman.jcs.JsonCanonicalizer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * One text for one value: the canonical form of RFC 8785, the JSON
 * Canonicalization Scheme, and the version of the declaration over it (C5.3).
 *
 * <p>The version is {@code sha256:} and the hex digest of that text: the same
 * declaration gives the same version on every start and every host, and any
 * change of a name, a type, a text or a set gives another. The canonical form
 * is computed by an established implementation of the scheme, the one its
 * authors publish for Java ({@code org.erdtman.jcs}), and never by one this
 * service builds itself: member order, number form and string escapes are the
 * scheme's, and a text written by hand agrees with it only as far as it was
 * tested.
 *
 * <p>The value is a tree of maps with text keys, lists, texts, booleans,
 * finite numbers and null, the members of a JSON document; it is written as
 * JSON and handed to the implementation. Anything else is refused rather than
 * written as its {@code toString}, which would give a version to a text no
 * JSON reader sees.
 */
public final class CanonicalJson {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The kinds of member that are written as they are: texts, booleans and the numbers finite by their type. */
    private static final List<Class<?>> SCALARS = List.of(String.class, Boolean.class, Integer.class, Long.class,
        Short.class, Byte.class, BigInteger.class, BigDecimal.class);

    private CanonicalJson() {
    }

    /** The version of a value: {@code sha256:} and the hex digest of its canonical text. */
    public static String version(Object value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(write(value).getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java runtime carries SHA-256", e);
        }
    }

    /**
     * The canonical text of a value built from maps with text keys, lists,
     * texts, booleans, finite numbers and null.
     *
     * @throws IllegalArgumentException for a member of another kind, a key that
     *                                  is no text, or a number that is not finite
     */
    public static String write(Object value) {
        check(value, "the value");
        try {
            return new JsonCanonicalizer(JSON.writeValueAsString(value)).getEncodedString();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("the value cannot be written as JSON", e);
        } catch (IOException e) {
            throw new UncheckedIOException("the canonical form of a JSON text failed", e);
        }
    }

    private static void check(Object value, String where) {
        if (scalar(value)) {
            return;
        }
        switch (value) {
            case Double number -> finite(number, where);
            case Float number -> finite(number.doubleValue(), where);
            case Map<?, ?> map -> map.forEach((key, member) -> {
                if (!(key instanceof String name)) {
                    throw new IllegalArgumentException(where + " has a key that is no text");
                }
                check(member, where + "." + name);
            });
            case List<?> list -> {
                for (int i = 0; i < list.size(); i++) {
                    check(list.get(i), where + "[" + i + "]");
                }
            }
            default -> throw new IllegalArgumentException(where + " is a "
                + value.getClass().getSimpleName() + ", which is no member of a JSON document");
        }
    }

    /** Whether a value is null or of a kind that is written as it is, with nothing to check. */
    private static boolean scalar(Object value) {
        return value == null || SCALARS.stream().anyMatch(kind -> kind.isInstance(value));
    }

    private static void finite(double number, String where) {
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException(where + " is not a finite number, which RFC 8785 cannot write");
        }
    }
}

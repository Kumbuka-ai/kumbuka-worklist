/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The form of the version {@code define} takes under {@code fields}: its
 * {@code schema}, a list of fields, and its {@code enumerations}, read into a
 * {@link SchemaDraft} or refused at the path of the part that breaks it
 * (REA-0019 D5).
 *
 * <p>A field carries {@code name}, {@code type}, {@code enumeration} for a
 * choice and only there, the marks {@code many} and {@code required}, both
 * {@code false} where left out, and {@code parent}, the position of the field
 * it is a member of in the same list, lower than its own, where it is a
 * member of a record (REA-0027 D7, D22); every name once among the fields of
 * one parent, the top included, and in the grammar of the store, every
 * enumeration a choice names one the version declares. The type is read as
 * text: which types the build carries is the type check's (REA-0026 D26), and
 * so is whether a field may have a parent. A member of a field beyond these
 * six that the build adds is handed to the type check unread, under its
 * declared name; one the build does not add is handed to none, and the core
 * refuses its entry as {@code CONTRACT_FIELD_UNDECLARED} (REA-0019 D18,
 * {@link Read#refusals}). The schema holds at most {@link
 * ItemTypeService#DECLARATION_BOUND} entries in every build, refused before
 * any entry is read. A version declares no activities, contracts or outcome
 * labels, and {@code fields} carries no other member.
 *
 * <p>Every refusal names a path built from a member's declared name or a
 * position alone -- {@code fields.schema[2].name} -- never a name or a value
 * the caller sent.
 */
final class SchemaForm {

    static final String SCHEMA = "schema";
    static final String ENUMERATIONS = "enumerations";
    static final String NAME = "name";
    static final String TYPE = "type";
    static final String ENUMERATION = "enumeration";
    static final String MANY = "many";
    static final String REQUIRED = "required";
    static final String PARENT = "parent";
    static final String VALUES = "values";

    private static final String FIELDS = Field.FIELDS_ARGUMENT + ".";
    private static final Set<String> FIELD_MEMBERS = Set.copyOf(SchemaDraft.ENTRY_MEMBERS);

    /** The parent of a field at the top, for the names taken under it; no position takes it. */
    private static final int TOP = -1;

    private SchemaForm() {
    }

    /**
     * The version a caller sent, read.
     *
     * @throws WorklistException {@code ARGUMENT_MISSING} for a part the version
     *                           needs and left out; {@code INVALID_VALUE} at {@code
     *                           fields.schema} for a schema of more entries than
     *                           {@link ItemTypeService#DECLARATION_BOUND}, before any
     *                           entry is read; {@code ARGUMENT_INVALID} for a
     *                           part of another form; {@code ARGUMENT_UNKNOWN} for a
     *                           member of {@code fields} the call does not declare
     * @param added              the names of the members the build adds to an entry
     */
    static Read read(Map<String, Object> fields, Set<String> added) {
        for (String member : fields.keySet()) {
            if (!SCHEMA.equals(member) && !ENUMERATIONS.equals(member)) {
                throw new WorklistException(WorklistException.Reason.ARGUMENT_UNKNOWN, List.of(),
                    List.of(FIELDS + SCHEMA, FIELDS + ENUMERATIONS));
            }
        }
        Object schema = fields.get(SCHEMA);
        if (schema == null) {
            throw new WorklistException(WorklistException.Reason.ARGUMENT_MISSING,
                List.of(FIELDS + SCHEMA));
        }
        if (schema instanceof List<?> list && list.size() > ItemTypeService.DECLARATION_BOUND) {
            throw new WorklistException(WorklistException.Reason.INVALID_VALUE,
                List.of(FIELDS + SCHEMA));
        }
        List<SchemaDraft.NamedValues> enumerations = enumerations(fields.get(ENUMERATIONS));
        Set<String> declared = new HashSet<>();
        enumerations.forEach(named -> declared.add(named.name()));

        List<Map<?, ?>> entries = objects(FIELDS + SCHEMA, schema);
        Map<Integer, Set<String>> names = new HashMap<>();
        List<SchemaDraft.Entry> read = new ArrayList<>();
        List<Map<String, Object>> carried = new ArrayList<>();
        List<Integer> undeclared = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Map<?, ?> entry = entries.get(i);
            read.add(entry(i, entry, declared, names));
            carried.add(addedMembers(entry, added));
            if (carriesUndeclared(entry, added)) {
                undeclared.add(i);
            }
        }
        return new Read(new SchemaDraft(read, enumerations, carried), undeclared);
    }

    /** The members of an entry the build adds, sent with a value, by name and unread. */
    private static Map<String, Object> addedMembers(Map<?, ?> entry, Set<String> added) {
        Map<String, Object> members = new LinkedHashMap<>();
        entry.forEach((member, value) -> {
            if (value != null && added.contains(String.valueOf(member))) {
                members.put(String.valueOf(member), value);
            }
        });
        return members;
    }

    /**
     * Whether an entry carries a member with a value that neither the core
     * nor the build declares; a member given as {@code null} counts as not
     * sent.
     */
    private static boolean carriesUndeclared(Map<?, ?> entry, Set<String> added) {
        return entry.entrySet().stream().anyMatch(member -> member.getValue() != null
            && !FIELD_MEMBERS.contains(String.valueOf(member.getKey()))
            && !added.contains(String.valueOf(member.getKey())));
    }

    /**
     * A version as the form check read it.
     *
     * @param draft      the version the type check is asked about
     * @param undeclared the positions of the entries, in their order, that carried a
     *                   member neither the core nor the build declares
     */
    record Read(SchemaDraft draft, List<Integer> undeclared) {

        Read {
            undeclared = List.copyOf(undeclared);
        }

        /**
         * The refusals of the version: those the type check answered, in their
         * order, and the core's {@code CONTRACT_FIELD_UNDECLARED} at each entry
         * that carried a member nobody declares and that the check refuses
         * nothing at, placed before the first refusal of the check at a later
         * entry. The check's answer for an entry stands, so an entry refused
         * for its type or its parent answers that refusal; and with the
         * entries in their order, as the community check answers them, the
         * first refusal is the one of the first entry refused, as the community
         * check answered it when the member still reached it (REA-0019 D18).
         */
        List<DefinitionRefusal> refusals(List<DefinitionRefusal> checked) {
            Set<Integer> refusedByTheCheck = new HashSet<>();
            checked.forEach(refusal -> refusedByTheCheck.add(refusal.entry()));
            List<DefinitionRefusal> refusals = new ArrayList<>(checked);
            for (int entry : undeclared) {
                if (refusedByTheCheck.contains(entry)) {
                    continue;
                }
                int at = 0;
                while (at < refusals.size() && refusals.get(at).entry() < entry) {
                    at++;
                }
                refusals.add(at, new DefinitionRefusal(FieldRefusal.Code.CONTRACT_FIELD_UNDECLARED,
                    entry));
            }
            return List.copyOf(refusals);
        }
    }

    /**
     * The entry at a position of the schema, read: its parent an earlier
     * position, its name once under that parent, its enumeration one the
     * version declares where it is a choice and only there.
     *
     * @param declared the names of the enumerations of the version
     * @param names    the names taken so far, by the position of their parent
     */
    private static SchemaDraft.Entry entry(int position, Map<?, ?> entry, Set<String> declared,
                                           Map<Integer, Set<String>> names) {
        String at = FIELDS + SCHEMA + "[" + position + "]";
        Integer parent = parent(at + "." + PARENT, entry.get(PARENT), position);
        String name = name(at + "." + NAME, entry.get(NAME),
            names.computeIfAbsent(parent == null ? TOP : parent, key -> new HashSet<>()));
        String type = text(at + "." + TYPE, entry.get(TYPE));
        String enumeration = optionalText(at + "." + ENUMERATION, entry.get(ENUMERATION));
        if (ControlField.CHOICE.equals(type) != (enumeration != null)
                || enumeration != null && !declared.contains(enumeration)) {
            throw invalid(at + "." + ENUMERATION);
        }
        boolean many = flag(at + "." + MANY, entry.get(MANY));
        boolean required = flag(at + "." + REQUIRED, entry.get(REQUIRED));
        return new SchemaDraft.Entry(name, type, enumeration, many, required, parent);
    }

    /** The enumerations: each name once and in the grammar, each value once and bounded. */
    private static List<SchemaDraft.NamedValues> enumerations(@Nullable Object given) {
        if (given == null) {
            return List.of();
        }
        List<Map<?, ?>> entries = objects(FIELDS + ENUMERATIONS, given);
        Set<String> names = new HashSet<>();
        List<SchemaDraft.NamedValues> read = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            String at = FIELDS + ENUMERATIONS + "[" + i + "]";
            Map<?, ?> entry = entries.get(i);
            for (Object member : entry.keySet()) {
                if (!NAME.equals(member) && !VALUES.equals(member)) {
                    throw new WorklistException(WorklistException.Reason.ARGUMENT_UNKNOWN,
                        List.of(), List.of(at + "." + NAME, at + "." + VALUES));
                }
            }
            String name = name(at + "." + NAME, entry.get(NAME), names);
            read.add(new SchemaDraft.NamedValues(name, values(at + "." + VALUES,
                entry.get(VALUES))));
        }
        return List.copyOf(read);
    }

    /** The values of one enumeration: each a text of at most 200 code points, once. */
    private static List<String> values(String at, @Nullable Object given) {
        if (given == null) {
            throw new WorklistException(WorklistException.Reason.ARGUMENT_MISSING, List.of(at));
        }
        if (!(given instanceof List<?> list)) {
            throw invalid(at);
        }
        List<String> texts = new ArrayList<>();
        for (Object value : list) {
            if (!(value instanceof String text) || text.isEmpty()
                    || text.codePointCount(0, text.length()) > 200 || texts.contains(text)) {
                throw invalid(at);
            }
            texts.add(text);
        }
        return texts;
    }

    private static List<Map<?, ?>> objects(String at, Object given) {
        if (!(given instanceof List<?> list)) {
            throw invalid(at);
        }
        List<Map<?, ?>> entries = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map<?, ?> entry)) {
                throw invalid(at + "[" + i + "]");
            }
            entries.add(entry);
        }
        return entries;
    }

    /** A name in the grammar of the store, once among the names taken under its parent. */
    private static String name(String at, @Nullable Object given, Set<String> taken) {
        String name = text(at, given);
        if (!ControlField.NAME_FORM.matcher(name).matches() || !taken.add(name)) {
            throw invalid(at);
        }
        return name;
    }

    /**
     * The parent of the field at that position: absent, or the position of an
     * earlier field of the list, a whole number from 0.
     */
    private static @Nullable Integer parent(String at, @Nullable Object given, int position) {
        if (given == null) {
            return null;
        }
        BigInteger whole = switch (given) {
            case Integer number -> BigInteger.valueOf(number);
            case Long number -> BigInteger.valueOf(number);
            case BigInteger number -> number;
            case BigDecimal number when number.scale() <= 0 && withinPositions(number, position)
                -> number.toBigInteger();
            default -> null;
        };
        if (whole == null || whole.signum() < 0
                || whole.compareTo(BigInteger.valueOf(position)) >= 0) {
            throw invalid(at);
        }
        return whole.intValueExact();
    }

    /**
     * Whether a decimal lies from 0 below the position, compared without
     * expanding it: {@code 1E+999999999} is a few bytes on the wire and a
     * billion digits as a whole number.
     */
    private static boolean withinPositions(BigDecimal number, int position) {
        return number.signum() >= 0 && number.compareTo(BigDecimal.valueOf(position)) < 0;
    }

        private static String text(String at, @Nullable Object given) {
        if (given == null) {
            throw new WorklistException(WorklistException.Reason.ARGUMENT_MISSING, List.of(at));
        }
        if (!(given instanceof String text) || text.isBlank()) {
            throw invalid(at);
        }
        return text;
    }

    private static @Nullable String optionalText(String at, @Nullable Object given) {
        return given == null ? null : text(at, given);
    }

    private static boolean flag(String at, @Nullable Object given) {
        if (given == null) {
            return false;
        }
        if (!(given instanceof Boolean flag)) {
            throw invalid(at);
        }
        return flag;
    }

    private static WorklistException invalid(String at) {
        return new WorklistException(WorklistException.Reason.ARGUMENT_INVALID, List.of(at));
    }
}

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The type check of the community build (REA-0026 D26): the community part of
 * the catalogue of DEC-0060 -- boolean, number, date, text, choice, ref and
 * secret_ref, each one value or a list of values.
 *
 * <p>No rule of the enterprise part stands here (ADR-0018/C12): a field of
 * another type, record and versioned_ref among them, is refused at {@code
 * define} and at every write, as a value no type of this build takes; so is a
 * field with a parent at {@code define}, since this build carries no field
 * with members.
 */
@ApplicationScoped
public class CommunityControlFieldTypeCheck implements ControlFieldTypeCheck {

    /** The most elements the list of a field marked many holds in the community build. */
    static final int LIST_BOUND = 1_000;

    /**
     * A value of the type ref: the complete address of an object of the
     * platform, of the scheme dispatch, worklist or document. The form alone is
     * checked; the address is never resolved.
     */
    private static final Pattern REF = Pattern.compile("(dispatch|worklist|document)://\\S+");

    /** A value of the type secret_ref: the name of a secret, never resolved (DEC-0060/C8). */
    private static final Pattern SECRET_REF = Pattern.compile("[A-Za-z0-9._/:-]{1,255}");

    /** The most digits before and after the decimal point the store's NUMERIC holds. */
    private static final int NUMERIC_INTEGER_DIGITS = 131_072;
    private static final int NUMERIC_FRACTION_DIGITS = 16_383;

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        List<FieldRefusal> refusals = new ArrayList<>();
        for (FieldContract row : contract) {
            ControlField field = row.field();
            Object value = values.get(field.name);
            Optional<FieldRefusal.Code> refused;
            if (value == null) {
                refused = row.required() ? Optional.of(FieldRefusal.Code.CONTRACT_FIELD_MISSING)
                    : Optional.empty();
            } else if (field.many) {
                refused = list(version, field, value, row.required());
            } else {
                refused = single(version, field, value);
            }
            refused.ifPresent(code -> refusals.add(new FieldRefusal(code, field.name)));
        }
        return List.copyOf(refusals);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        if (!field.many) {
            return new CheckedField(field, List.of(typedOne(version, field, value)));
        }
        if (!(value instanceof List<?> elements)) {
            throw new IllegalStateException("a value admitted for a field marked many is a list");
        }
        return new CheckedField(field, elements.stream()
            .map(element -> typedOne(version, field, element))
            .toList());
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        List<DefinitionRefusal> refusals = new ArrayList<>();
        for (int i = 0; i < version.schema().size(); i++) {
            SchemaDraft.Entry field = version.schema().get(i);
            if (!ControlField.COMMUNITY_TYPES.contains(field.type()) || field.parent() != null) {
                refusals.add(new DefinitionRefusal(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED, i));
            } else if (!version.added().get(i).isEmpty()) {
                refusals.add(new DefinitionRefusal(FieldRefusal.Code.CONTRACT_FIELD_UNDECLARED, i));
            }
        }
        return List.copyOf(refusals);
    }

    /**
     * The refusal of the list of a field marked many, if any: not a JSON array,
     * longer than {@link #LIST_BOUND}, empty where the field is required, an
     * element that is no value of the field's type, or a choice or ref given
     * twice. The length is checked before any element is read.
     */
    private static Optional<FieldRefusal.Code> list(DeclaredVersion version, ControlField field,
                                                    Object value, boolean required) {
        if (!(value instanceof List<?> given) || given.size() > LIST_BOUND) {
            return Optional.of(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED);
        }
        if (given.isEmpty() && required) {
            return Optional.of(FieldRefusal.Code.CONTRACT_FIELD_MISSING);
        }
        List<TypedValue> elements = new ArrayList<>();
        for (Object element : given) {
            if (element == null) {
                return Optional.of(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED);
            }
            Optional<TypedValue> typed = typed(version, field, element);
            if (typed.isEmpty()) {
                return Optional.of(untyped(field, element));
            }
            elements.add(typed.get());
        }
        if ((ControlField.CHOICE.equals(field.type) || "ref".equals(field.type))
                && new HashSet<>(elements).size() != elements.size()) {
            return Optional.of(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED);
        }
        return Optional.empty();
    }

    /** The refusal of the one value of a field not marked many, if any. */
    private static Optional<FieldRefusal.Code> single(DeclaredVersion version, ControlField field,
                                                      Object value) {
        return typed(version, field, value).isPresent() ? Optional.empty()
            : Optional.of(untyped(field, value));
    }

    /**
     * Why a value could not be typed: a text given for a choice is outside its
     * enumeration, every other value is not of its field's type.
     */
    private static FieldRefusal.Code untyped(ControlField field, Object value) {
        return ControlField.CHOICE.equals(field.type) && value instanceof String
            ? FieldRefusal.Code.CONTRACT_VALUE_UNENUMERATED
            : FieldRefusal.Code.CONTRACT_FIELD_MISTYPED;
    }

    /** A value this check admitted, in the type of its field as the store holds it. */
    private static TypedValue typedOne(DeclaredVersion version, ControlField field, Object value) {
        return typed(version, field, value).orElseThrow(() -> new IllegalStateException(
            "a value the type check admits is one the store holds in its field's type"));
    }

    /**
     * One value in the type of its field; empty where the value is not of that
     * type, where a choice names no value of its field's enumeration, and for a
     * type this build does not carry.
     */
    private static Optional<TypedValue> typed(DeclaredVersion version, ControlField field,
                                              Object value) {
        return switch (field.type) {
            case "boolean" -> value instanceof Boolean flag
                ? Optional.of(TypedValue.ofBoolean(flag)) : Optional.empty();
            case "number" -> number(value).map(TypedValue::ofNumber);
            case "date" -> date(value).map(TypedValue::ofDate);
            case "text" -> value instanceof String text && bounded(text)
                ? Optional.of(TypedValue.ofText(text)) : Optional.empty();
            case ControlField.CHOICE -> value instanceof String choice
                ? field.enumeration().flatMap(id -> version.value(id, choice))
                    .map(declared -> TypedValue.ofChoice(declared.id))
                : Optional.empty();
            case "ref" -> value instanceof String ref && bounded(ref) && REF.matcher(ref).matches()
                ? Optional.of(TypedValue.ofText(ref)) : Optional.empty();
            case "secret_ref" -> value instanceof String name && SECRET_REF.matcher(name).matches()
                ? Optional.of(TypedValue.ofText(name)) : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** Whether a text holds at most the bound of the store, counted in code points. */
    private static boolean bounded(String text) {
        return text.codePointCount(0, text.length()) <= TypedValue.TEXT_BOUND;
    }

    /**
     * A number as an exact decimal, as the wire's mapper reads every JSON number
     * from its literal: never through a binary floating point value, which is
     * refused like any other value not of the type, and only one the store's
     * NUMERIC can hold.
     */
    private static Optional<BigDecimal> number(Object value) {
        BigDecimal decimal;
        if (value instanceof BigDecimal exact) {
            decimal = exact;
        } else if (value instanceof BigInteger whole) {
            decimal = new BigDecimal(whole);
        } else if (value instanceof Integer || value instanceof Long) {
            decimal = BigDecimal.valueOf(((Number) value).longValue());
        } else {
            return Optional.empty();
        }
        if (decimal.signum() == 0 && decimal.scale() < 0) {
            decimal = decimal.setScale(0);
        }
        return decimal.precision() - (long) decimal.scale() <= NUMERIC_INTEGER_DIGITS
                && decimal.scale() <= NUMERIC_FRACTION_DIGITS
            ? Optional.of(decimal) : Optional.empty();
    }

    /** A calendar day, written {@code yyyy-MM-dd}. */
    private static Optional<LocalDate> date(Object value) {
        if (!(value instanceof String text)) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(text));
        } catch (DateTimeParseException notADay) {
            return Optional.empty();
        }
    }
}

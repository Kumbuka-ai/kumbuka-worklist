/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A control field the schema of a version declares (DEC-0060/C1, REA-0026
 * annex A2): its name, its type from the platform's catalogue, the
 * enumeration of a choice, and the marks {@code many} and {@code required}.
 *
 * <p>Written by {@code define} and never changed: the store grants SELECT
 * and INSERT on the table and nothing else, and the mapping is immutable.
 * The store carries the structure of a record ({@code parent_field_id}) in
 * every build, and {@code define} writes it from {@code parent} where the type
 * check of the build admits it (REA-0027 D7, D22); the community build admits
 * no field with a parent and refuses the enterprise types record and
 * versioned_ref at {@code define}.
 */
@Entity
@Immutable
@Table(name = "control_field", schema = "worklist")
public class ControlField extends TenantScoped {

    /** The type whose field takes its values from an enumeration. */
    public static final String CHOICE = "choice";

    /**
     * The types of the community part of the catalogue, the ones this build
     * carries (DEC-0060/C1, C11): a field of any other type is no field this
     * build writes, and {@code define} refuses it.
     */
    public static final Set<String> COMMUNITY_TYPES = Set.of("boolean", "number", "date",
        "text", CHOICE, "ref", "secret_ref");

    /**
     * The types whose values the core projects for a listing to compare
     * (REA-0027 D5, D24, D25): an element of a list is projected only where
     * it has no parent and its declaration is of one of these, and a listing
     * compares the values of a declaration only where it is of one of these.
     * The core decides by this set and by no list of the types it leaves out.
     */
    public static final Set<String> PROJECTED_TYPES = COMMUNITY_TYPES;

    /**
     * The grammar of the name of a control field and of an enumeration, as the
     * store's checks hold it ({@code ck_control_field_name},
     * {@code ck_enumeration_name}).
     */
    public static final Pattern NAME_FORM = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The version whose schema declares the field. */
    @Column(name = "definition_version_id", nullable = false, updatable = false)
    public Long definitionVersionId;

    @Column(name = "name", nullable = false, updatable = false)
    public String name;

    /** The type of the platform's catalogue, as the store names it. */
    @Column(name = "type", nullable = false, updatable = false)
    public String type;

    /** The enumeration a choice takes its values from; absent for every other type. */
    @Column(name = "enumeration_id", updatable = false)
    public @Nullable Long enumerationId;

    /** Whether the field holds an ordered list of values of its type. */
    @Column(name = "many", nullable = false, updatable = false)
    public boolean many;

    /** The record the field is a member of, declared before it; absent at the top. */
    @Column(name = "parent_field_id", updatable = false)
    public @Nullable Long parentFieldId;

    /** Whether an item of the version carries a value of the field from its first act on. */
    @Column(name = "required", nullable = false, updatable = false)
    public boolean required;

    /** The enumeration of a choice field; empty for every other type. */
    public Optional<Long> enumeration() {
        return Optional.ofNullable(enumerationId);
    }
}

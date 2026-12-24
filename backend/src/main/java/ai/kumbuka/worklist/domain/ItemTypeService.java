/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.repository.ControlFieldRepository;
import ai.kumbuka.worklist.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The item types of a scope and the versions of their schemas (REA-0019 D5,
 * REA-0026 D13, D15): {@code type_declare}, {@code define} and {@code
 * activate}.
 *
 * <p>An item type is declared by its own call and never minted by {@code
 * define} or by use (ADR-0012); withdrawing one is not built. A version is
 * written whole by {@code define}, as a draft at the next number of its type,
 * and enters force once through {@code activate}, which takes the version in
 * force before it out of force at the same instant. An item takes the
 * version in force of its type at its submit or its intake and keeps it when
 * a later version of that type is put in force, which binds only the items
 * submitted after it; a change of the type of an open item gives it the
 * version in force of the new type, or none where that type has none.
 *
 * <p>The type check and the additional store, two of the replaceable parts,
 * are called at {@code define} as an act calls them (REA-0026 D26): the check
 * once, with the version as it was sent and the form check read it and told
 * the scope and the name of the type, after the lock of the row of the type is
 * taken where the scope declares the type and before the versions of the type
 * are read or anything is written (REA-0019 D19), and never with a member of
 * an entry that
 * neither the core nor the build declares: the core refuses that entry
 * where the check refuses it for nothing else (REA-0019 D18);
 * the store once, after the version and its rows are written, in the same
 * transaction. The read filter is called at no {@code define}.
 *
 * <p>{@code define} and {@code activate} of one type are serialized by a lock
 * on the row of the type in their transaction, taken before the versions of
 * the type are read and, at {@code define}, before the type check is asked, as
 * acts on one item are serialized on the row of the item
 * (REA-0026 D12): two versions written at once take consecutive numbers, and
 * two activations at once leave one version in force, the one activated last.
 *
 * <p>Every committed {@code type_declare}, {@code define} and {@code activate}
 * appends one act to the item type ({@link ItemTypeAct}, REA-0019 D12), in its
 * transaction and under the lock of the type's row, at the next place of the
 * acts of the type, with the provenance the surface derived from the call and
 * the instant the call writes into the type or the version. A call that is
 * refused writes none, and so does a {@code type_declare} of a name the scope
 * declares already, which writes nothing at all.
 */
@ApplicationScoped
@TenantBound
public class ItemTypeService {

    /** The argument {@code type_declare} names the type under. */
    public static final String NAME_ARGUMENT = "name";

    /**
     * The form of the name of an item type: a vocabulary value, lowercase words
     * joined by a hyphen (C7.6), as long as the store holds it.
     */
    static final Pattern NAME_FORM = Pattern.compile("[a-z][a-z0-9]*+(?:-[a-z0-9]++)*+");

    /** The longest name of an item type. */
    static final int NAME_MAX = 200;

    /**
     * The most entries {@code fields.schema} of one version may hold (REA-0019
     * D17). {@code define}, the one call that writes the declaration of a
     * version, refuses a version with more as {@code INVALID_VALUE} at {@code
     * fields.schema}, naming no value, when it reads the form of the version:
     * before anything is written and before the type check is asked about any
     * entry. The bound protects the resources of the core and holds in every
     * build: an enterprise build may set a lower one through its type check,
     * and can never raise this one, since replacing the type check does not
     * reach it.
     */
    public static final int DECLARATION_BOUND = 1_000;

    private static final String TYPE = "type";
    private static final String VERSION = "version";
    private static final String STATE = "state";
    private static final String SCHEMA = "schema";
    private static final String ENUMERATIONS = "enumerations";
    private static final String NAME = "name";
    private static final String ENUMERATION = "enumeration";
    private static final String MANY = "many";
    private static final String REQUIRED = "required";
    private static final String PARENT = "parent";
    private static final String VALUES = "values";
    private static final String VERSIONS = "versions";

    @Inject ControlFieldRepository store;
    @Inject ControlFieldTypeCheck typeCheck;
    @Inject ControlFieldAdditionalStorage additionalStorage;
    @Inject Clock clock;

    /**
     * {@code type_declare}: declares an item type of the scope by its name. A
     * name the scope declares already is answered with the type as it stands,
     * and nothing is written.
     *
     * @param provenance where the call comes from, as the surface derived it
     * @throws WorklistException {@code INVALID_VALUE} naming {@code name} where
     *                           the name is no vocabulary value
     */
    @Transactional
    public Written<Map<String, Object>, ItemType> declare(UUID scopeId, String name,
                                                          Provenance provenance) {
        if (!NAME_FORM.matcher(name).matches() || name.length() > NAME_MAX) {
            throw new WorklistException(WorklistException.Reason.INVALID_VALUE,
                List.of(NAME_ARGUMENT));
        }
        Optional<ItemType> declared = store.typeByName(scopeId, name);
        if (declared.isPresent()) {
            return Written.unchanged(typeView(declared.get()));
        }
        ItemType type = new ItemType();
        type.scopeId = scopeId;
        type.name = name;
        type.createdAt = now();
        store.insert(type);
        // The row inserted here is this transaction's alone until it commits,
        // so the act takes its place under the lock define and activate take.
        appendAct(type, null, ItemTypeAct.Kind.DECLARE, provenance, type.createdAt);
        return new Written<>(typeView(type), type);
    }

    /**
     * {@code define}: writes a complete version of the schema of a declared
     * item type, as a draft at the next number of the type, under the lock of
     * the type's row.
     *
     * <p>The lock is taken first, without refusing a name the scope declares no
     * type of; then the form of the version is read and the type check asked,
     * told the scope and the name of the type ({@link
     * ControlFieldTypeCheck#definitionRefusals(DefinedType, SchemaDraft)}); then
     * the first refusal of either is raised, else {@code ITEM_TYPE_UNKNOWN} for
     * an undeclared name, else the version is written (REA-0019 D19). The order
     * of the refusals is the one {@code define} answered in before the check
     * moved under the lock.
     *
     * @param fields     the version as the call sent it under {@code fields}: its
     *                   schema and its enumerations ({@link SchemaForm})
     * @param added      the names of the members the build adds to an entry of the
     *                   schema, as the surface declares them
     * @param provenance where the call comes from, as the surface derived it
     * @throws WorklistException a refusal of the form of the version; the first
     *                           refusal of the type check, by its contract refusal
     *                           code and the path of its entry, or, at an earlier
     *                           entry the check refuses nothing at, the core's {@code
     *                           CONTRACT_FIELD_UNDECLARED} for a member of that entry
     *                           neither the core nor the build declares; {@code
     *                           ITEM_TYPE_UNKNOWN} where the scope declares no type
     *                           of that name
     */
    @Transactional
    public Written<Map<String, Object>, DeclaredVersion> define(UUID scopeId, String typeName,
                                                                Map<String, Object> fields,
                                                                Set<String> added,
                                                                Provenance provenance) {
        Optional<ItemType> locked = store.lockTypeByName(scopeId, typeName);
        SchemaForm.Read read = SchemaForm.read(fields, added);
        SchemaDraft content = read.draft();
        List<DefinitionRefusal> refusals = read.refusals(
            typeCheck.definitionRefusals(new DefinedType(scopeId, typeName), content));
        if (!refusals.isEmpty()) {
            DefinitionRefusal first = refusals.get(0);
            throw new WorklistException(first.code().reason(), List.of(first.path()));
        }
        ItemType type = locked.orElseThrow(() ->
            new WorklistException(WorklistException.Reason.ITEM_TYPE_UNKNOWN));
        int number = store.versionsOf(scopeId, type.id).stream()
            .mapToInt(version -> version.version)
            .max()
            .orElse(0) + 1;

        TypeSchemaVersion version = new TypeSchemaVersion();
        version.scopeId = scopeId;
        version.itemTypeId = type.id;
        version.version = number;
        version.state = TypeSchemaVersion.DRAFT;
        version.createdAt = now();
        store.insert(version);

        Map<String, Enumeration> enumerations = new HashMap<>();
        for (SchemaDraft.NamedValues named : content.enumerations()) {
            Enumeration enumeration = new Enumeration();
            enumeration.scopeId = scopeId;
            enumeration.definitionVersionId = version.id;
            enumeration.name = named.name();
            store.insert(enumeration);
            enumerations.put(named.name(), enumeration);
            for (int i = 0; i < named.values().size(); i++) {
                EnumerationValue value = new EnumerationValue();
                value.scopeId = scopeId;
                value.enumerationId = enumeration.id;
                value.value = named.values().get(i);
                value.ordinal = i + 1;
                store.insert(value);
            }
        }
        List<ControlField> written = new ArrayList<>();
        for (SchemaDraft.Entry entry : content.schema()) {
            ControlField field = new ControlField();
            field.scopeId = scopeId;
            field.definitionVersionId = version.id;
            field.name = entry.name();
            field.type = entry.type();
            String enumeration = entry.enumeration();
            field.enumerationId = enumeration == null ? null
                : Objects.requireNonNull(enumerations.get(enumeration),
                    "a choice names an enumeration of its version").id;
            field.many = entry.many();
            field.required = entry.required();
            Integer parent = entry.parent();
            field.parentFieldId = parent == null ? null : written.get(parent).id;
            store.insert(field);
            written.add(field);
        }

        DeclaredVersion stored = declared(type, version);
        additionalStorage.storeDefinition(stored, content);
        appendAct(type, version, ItemTypeAct.Kind.DEFINE, provenance, version.createdAt);
        return new Written<>(versionView(stored), stored);
    }

    /**
     * {@code activate}: puts a draft of an item type in force and takes the
     * version in force before it out of force, at one instant. The version
     * leaving force is retired before the draft becomes active, so that the
     * unique index of the store on the active version of a type holds at every
     * statement. Runs under the lock of the type's row.
     *
     * @param person     whether the caller is a person: the token names it a human
     *                   identity, as an act that puts a schema in force demands
     *                   (DEC-0059/C18)
     * @param provenance where the call comes from, as the surface derived it
     * @throws WorklistException {@code ROLE_INSUFFICIENT} where the caller is no
     *                           person; {@code ITEM_TYPE_UNKNOWN} or {@code
     *                           VERSION_UNKNOWN} where the scope holds no such type
     *                           or version; {@code VERSION_ACTIVATED} where the
     *                           version is or was in force
     */
    @Transactional
    public Written<Map<String, Object>, DeclaredVersion> activate(UUID scopeId, String typeName,
                                                                  int number, boolean person,
                                                                  Provenance provenance) {
        if (!person) {
            throw new WorklistException(WorklistException.Reason.ROLE_INSUFFICIENT);
        }
        ItemType type = requireLockedType(scopeId, typeName);
        List<TypeSchemaVersion> versions = store.lockVersionsOf(scopeId, type.id);
        TypeSchemaVersion target = versions.stream()
            .filter(version -> version.version == number)
            .findFirst()
            .orElseThrow(() -> new WorklistException(WorklistException.Reason.VERSION_UNKNOWN));
        if (!target.activatable()) {
            throw WorklistException.versionActivated(target.state);
        }
        Instant at = now();
        for (TypeSchemaVersion version : versions) {
            if (version != target && version.inForce()) {
                version.leaveForce(at);
            }
        }
        store.flush();
        target.activate(at);
        store.flush();
        appendAct(type, target, ItemTypeAct.Kind.ACTIVATE, provenance, at);
        DeclaredVersion stored = declared(type, target);
        return new Written<>(versionView(stored), stored);
    }

    /**
     * Appends an act on the schema of a type at the next place of its acts.
     * Its caller holds the row of the type locked, or inserted it in its own
     * transaction, so two acts on one type never take the same place.
     */
    private void appendAct(ItemType type, @Nullable TypeSchemaVersion version,
                           ItemTypeAct.Kind kind, Provenance provenance, Instant at) {
        int sequence = store.lastTypeActSequence(type.scopeId, type.id) + 1;
        store.insert(ItemTypeAct.of(type, version, sequence, kind, provenance, at));
    }

    /**
     * The item type of that name in the scope.
     *
     * @throws WorklistException {@code ITEM_TYPE_UNKNOWN} where the scope declares
     *                           none of that name
     */
    @Transactional
    public ItemType requireType(UUID scopeId, String name) {
        return store.typeByName(scopeId, name).orElseThrow(() ->
            new WorklistException(WorklistException.Reason.ITEM_TYPE_UNKNOWN));
    }

    /**
     * The item type of that name in the scope, its row locked for the
     * transaction of the caller.
     *
     * @throws WorklistException {@code ITEM_TYPE_UNKNOWN} where the scope declares
     *                           none of that name
     */
    private ItemType requireLockedType(UUID scopeId, String name) {
        return store.lockTypeByName(scopeId, name).orElseThrow(() ->
            new WorklistException(WorklistException.Reason.ITEM_TYPE_UNKNOWN));
    }

    /** The item type of that identity. */
    @Transactional
    public ItemType type(long id) {
        return store.typeById(id).orElseThrow(() ->
            new IllegalStateException("an item names a type of its scope"));
    }

    /** The version in force of a type, with everything it declares, if one is in force. */
    @Transactional
    public Optional<DeclaredVersion> inForce(ItemType type) {
        return store.versionInForce(type.scopeId, type.id)
            .map(version -> declared(type, version));
    }

    /** The version of that identity, with everything it declares. */
    @Transactional
    public DeclaredVersion version(long id) {
        TypeSchemaVersion version = store.versionById(id).orElseThrow(() ->
            new IllegalStateException("an item names a version of its type"));
        return declared(type(version.itemTypeId), version);
    }

    /** Every item type the scope declares, by name. */
    @Transactional
    public List<ItemType> typesIn(UUID scopeId) {
        return store.typesIn(scopeId);
    }

    /**
     * Every version of every item type of the scope, each with everything it
     * declares: by the name of its type, then by number.
     */
    @Transactional
    public List<DeclaredVersion> versionsIn(UUID scopeId) {
        List<DeclaredVersion> versions = new ArrayList<>();
        for (ItemType type : store.typesIn(scopeId)) {
            for (TypeSchemaVersion version : store.versionsOf(scopeId, type.id)) {
                versions.add(declared(type, version));
            }
        }
        return List.copyOf(versions);
    }

    /**
     * An item type with every version of its schema, by number, each as its
     * answer carries it: the read of the model the administration surface
     * answers.
     */
    @Transactional
    public Map<String, Object> typeWithVersions(UUID scopeId, ItemType type) {
        List<Map<String, Object>> versions = new ArrayList<>();
        for (TypeSchemaVersion version : store.versionsOf(scopeId, type.id)) {
            versions.add(versionView(declared(type, version)));
        }
        Map<String, Object> fields = typeView(type);
        fields.put(VERSIONS, List.copyOf(versions));
        return fields;
    }

    private DeclaredVersion declared(ItemType type, TypeSchemaVersion version) {
        return new DeclaredVersion(type, version, store.fieldsOf(version.id),
            store.enumerationsOf(version.id), store.valuesOf(version.id));
    }


    /** An item type as its answer carries it: its name. */
    private static Map<String, Object> typeView(ItemType type) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(TYPE, type.name);
        return fields;
    }

    /**
     * A version as its answer carries it: its type, number and state, its
     * fields with their types, enumerations and marks, the members of a record
     * among them, in the order of their declaration, each with {@code parent},
     * the position of its record in that list; and its enumerations with their
     * values. Built from the rows it declares and from nothing else.
     */
    static Map<String, Object> versionView(DeclaredVersion declared) {
        Map<Long, String> enumerationNames = new HashMap<>();
        List<Map<String, Object>> enumerations = new ArrayList<>();
        for (Enumeration enumeration : declared.enumerations()) {
            enumerationNames.put(enumeration.id, enumeration.name);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(NAME, enumeration.name);
            entry.put(VALUES, declared.values().stream()
                .filter(value -> value.enumerationId.equals(enumeration.id))
                .map(value -> value.value)
                .toList());
            enumerations.add(entry);
        }
        Map<Long, Integer> positions = new HashMap<>();
        List<Map<String, Object>> schema = new ArrayList<>();
        for (ControlField field : declared.fields()) {
            positions.put(field.id, schema.size());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(NAME, field.name);
            entry.put(TYPE, field.type);
            field.enumeration().ifPresent(id -> entry.put(ENUMERATION, enumerationNames.get(id)));
            entry.put(MANY, field.many);
            entry.put(REQUIRED, field.required);
            if (field.parentFieldId != null) {
                entry.put(PARENT, Objects.requireNonNull(positions.get(field.parentFieldId),
                    "a member's record is declared before it"));
            }
            schema.add(entry);
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(TYPE, declared.type().name);
        fields.put(VERSION, declared.version().version);
        fields.put(STATE, declared.version().state);
        fields.put(SCHEMA, List.copyOf(schema));
        fields.put(ENUMERATIONS, List.copyOf(enumerations));
        return fields;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}

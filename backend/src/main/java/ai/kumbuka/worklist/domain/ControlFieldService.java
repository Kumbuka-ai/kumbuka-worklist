/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.security.quarkus.CurrentCallFacts;
import ai.kumbuka.worklist.repository.ControlFieldRepository;
import ai.kumbuka.worklist.tenancy.TenantBound;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * The control fields of an item: the draft workspace, the acts that write
 * them, the check of every act, and the values in force (REA-0026 D11 to
 * D13, DEC-0060, DEC-0056).
 *
 * <h2>When fields are written</h2>
 *
 * In phase draft freely, in the workspace, unchecked and without an act. At
 * submit, and at intake (create and submit in one act), the first act writes
 * every field the item carries, checked against the version in force of its
 * type, which the item takes and keeps when a later version of that type is
 * put in force; a change of the type of an open item gives it the version in
 * force of the new type, or none ({@link #retype}). In phases open and in
 * progress every later write is one act that writes exactly the fields it
 * names, each whole -- a list is replaced, not merged -- checked against the
 * version of the item; a field it does not name stays in force. In phase
 * closed nothing is written, which {@link ItemService} refuses before this is
 * reached.
 *
 * <h2>Acts on one item are serialized</h2>
 *
 * Every method that writes an act is called on an item its caller holds
 * locked in the transaction of the act ({@link ItemService}), so two acts on
 * one item never interleave, and the value in force of a field is the one of
 * the act with the highest id (DEC-0056/C10). The projections are written in
 * the same transaction.
 *
 * <h2>The check</h2>
 *
 * A field the version does not declare refuses the whole act with
 * {@code CONTRACT_FIELD_UNDECLARED}, naming the fields the version declares,
 * since the name that arrived is the caller's; then the type check answers
 * over the declared fields, and its first refusal refuses the act. At a
 * submit, an undeclared value of the draft the read filter leaves out of the
 * caller's read comes last instead (see below). Every refusal names the field
 * by {@code fields.values.<field>}, or {@code fields.values} alone, and the
 * item by its address, and carries no value (DEC-0056/C21). Nothing here
 * logs.
 *
 * <h2>A value the read filter withholds</h2>
 *
 * A write and a submit tell a caller nothing of a value the read filter does
 * not answer it whole (REA-0019 D21), asking the filter as a read asks it.
 * A value held is withheld where the filter answers it otherwise than as it
 * is held, leaves its name out, or says that it withholds it though its
 * answer is alike (REA-0019 D23, {@link #withheld}). Before an update writes or checks anything, a field whose value held is
 * withheld from the caller is left out where the caller sends it back in the
 * form the filter answered, and the whole write is refused otherwise, without
 * comparing the value sent with the one held ({@link #unwithheld}); a caller
 * cannot overwrite a value withheld from it by an update, except one that
 * changes the type of an open item ({@link #retype}), which compares
 * nothing. A submit answers in this order (REA-0019 D22, {@link #firstAct}):
 * an undeclared value of the draft the read shows the caller refuses with
 * {@code CONTRACT_FIELD_UNDECLARED}; then the type check over the declared
 * values, whose refusal at a field withheld from the caller answers {@code
 * CONTRACT_FIELD_MISTYPED} there, whatever the check found; then an
 * undeclared value the read leaves out refuses with {@code
 * CONTRACT_FIELD_MISTYPED} at {@code fields.values}, with neither its name
 * nor its value, and the draft stays as it was.
 */
@ApplicationScoped
@TenantBound
public class ControlFieldService {

    /** The argument of {@code history} that names the field. */
    public static final String HISTORY_FIELD = "field";

    private static final TypeReference<LinkedHashMap<String, Object>> DOCUMENT =
        new TypeReference<>() {
        };

    /** JSON nodes alike, numbers by their value. */
    private static final Comparator<JsonNode> ALIKE = (one, other) ->
        (one.equals(other) || (one.isNumber() && other.isNumber()
            && one.decimalValue().compareTo(other.decimalValue()) == 0)) ? 0 : 1;

    @Inject ControlFieldRepository store;
    @Inject ItemTypeService types;
    @Inject ControlFieldTypeCheck typeCheck;
    @Inject ControlFieldReadFilter readFilter;
    @Inject ControlFieldAdditionalStorage additionalStorage;
    @Inject CallerFactsOnce facts;
    @Inject ObjectMapper json;
    @Inject Clock clock;

    // ------------------------------------------------------------------
    // The draft workspace
    // ------------------------------------------------------------------

    /**
     * The values a draft carries, as written and unfiltered; empty where it
     * carries none. What the service reads for itself, at a submit: what a
     * caller is answered of a draft is {@link #valuesOf}, and what a write may
     * send of it is held against that answer by {@link #unwithheld}.
     */
    @Transactional
    public Map<String, Object> draftValues(Item item) {
        return store.draftOf(item.id).map(draft -> read(draft.document))
            .orElseGet(LinkedHashMap::new);
    }

    /**
     * Writes the values given into the workspace of a draft, unchecked: each
     * named field takes the value given, and a field given as {@code null} is
     * left as it stands (C7.4).
     *
     * @return whether the workspace changed
     */
    @Transactional
    public boolean writeDraft(Item item, Map<String, Object> given) {
        Optional<ItemDraftFields> held = store.draftOf(item.id);
        Map<String, Object> current = held.map(draft -> read(draft.document))
            .orElseGet(LinkedHashMap::new);
        Map<String, Object> written = new LinkedHashMap<>(current);
        given.forEach((name, value) -> {
            if (value != null) {
                written.put(name, value);
            }
        });
        if (written.equals(current)) {
            return false;
        }
        if (held.isPresent()) {
            held.get().document = write(written);
            store.flush();
        } else {
            ItemDraftFields draft = new ItemDraftFields();
            draft.scopeId = item.scopeId;
            draft.itemId = item.id;
            draft.document = write(written);
            store.insert(draft);
        }
        return true;
    }

    /** Deletes the workspace of a draft: at its submit, and at its discard. */
    @Transactional
    public void discardDraft(Item item) {
        store.deleteDraft(item.id);
    }

    // ------------------------------------------------------------------
    // The acts
    // ------------------------------------------------------------------

    /**
     * The first act of an item, at its submit or its intake: the item takes
     * the version in force of its type, and the act writes every field given,
     * checked against it, every required field among them. An item without a
     * type, or of a type without a version in force, carries no control field
     * (TAR-0002/B23), takes no version and writes no act; a value given to it
     * is a field no version declares.
     *
     * <p>At a submit the refusals come in this order (REA-0019 D21, D22): a
     * value under a name the version does not declare -- every value, where
     * there is no version -- that the read shows the caller answers {@code
     * CONTRACT_FIELD_UNDECLARED}; then the type check, told the declared
     * values alone, and its refusal at a field whose value in the workspace
     * the read filter withholds from the caller answers {@code
     * CONTRACT_FIELD_MISTYPED} at the field, whatever the check answered, so
     * that the code tells nothing of the value; then a value under an
     * undeclared name the read leaves out answers {@code
     * CONTRACT_FIELD_MISTYPED} at {@code fields.values}, naming neither, so
     * that beside another fault the answer does not tell whether such a value
     * is there. The filter is asked of an undeclared name only where the draft
     * carries one. That a submit is taken or refused still tells whether the
     * draft fits the version. At an intake every value is the caller's own and
     * the filter is not asked.
     *
     * @param values     the values of the workspace at submit, or those the intake carries
     * @param provenance where the call comes from, as the surface derived it: its
     *                   actor and the permission it was checked for, {@code
     *                   worklist.item.update} at a submit and {@code
     *                   worklist.item.create} at an intake
     * @param address    the address of the item, as a refusal names it; absent at an
     *                   intake, whose item a refusal leaves unwritten
     */
    @Transactional
    public void firstAct(Item item, ItemAct.Kind kind, Map<String, Object> values,
                         Provenance provenance, @Nullable String address) {
        Optional<DeclaredVersion> version = item.itemTypeId == null ? Optional.empty()
            : types.inForce(types.type(item.itemTypeId));
        item.typeSchemaVersionId = version.map(declared -> declared.version().id).orElse(null);
        boolean submit = kind == ItemAct.Kind.SUBMIT;
        Predicate<String> withheld = submit ? name -> {
            Object held = values.get(name);
            return held != null
                && withheld(shownInDraft(item, version, item.itemTypeId, name, held));
        } : name -> false;
        Predicate<String> leftOut = submit
            ? name -> shownInDraft(item, version, item.itemTypeId, name,
                Objects.requireNonNull(values.get(name), "an undeclared name given holds a value"))
                .answer().isEmpty()
            : name -> false;
        List<CheckedField> checked = check(version, values, Set.of(), address, withheld,
            leftOut);
        if (version.isPresent()) {
            write(item, kind, version.get(), checked, provenance);
        }
        store.deleteDraft(item.id);
    }

    /**
     * A later write of the fields an update names, in phase open or in
     * progress: one act that writes exactly those fields, checked against the
     * version of the item. A write whose every value equals the one in force
     * changes nothing and writes no act. A field withheld from the caller is
     * no longer among the values by the time they reach here ({@link
     * #unwithheld}).
     *
     * @param provenance where the call comes from, as the surface derived it
     * @return whether an act was written
     */
    @Transactional
    public boolean update(Item item, Map<String, Object> values, Provenance provenance,
                          String address) {
        Optional<DeclaredVersion> version = item.typeSchemaVersionId == null ? Optional.empty()
            : Optional.of(types.version(item.typeSchemaVersionId));
        Map<Long, CheckedNode> inForce = version.map(declared -> inForce(item, declared))
            .orElseGet(Map::of);
        List<CheckedField> checked = check(version, values, inForce.keySet(), address,
            name -> false, name -> false);
        if (version.isEmpty() || checked.stream().allMatch(field -> unchanged(field, inForce))) {
            return false;
        }
        write(item, ItemAct.Kind.UPDATE, version.get(), checked, provenance);
        return true;
    }

    /**
     * The change of the type of an open item (REA-0026 D13): the item takes the
     * version in force of its new type, and the change is an act whose fields
     * are checked against that version. A type without a version in force
     * leaves the item without one and writes no act.
     *
     * <p>Nothing written before is removed or moved. The values of an item are
     * read against the version it carries, so under the new type no field of
     * the type before is read, listed or filtered. Back at a version it carried
     * before, every field of that version has in force again the value the
     * last act that wrote it wrote, an act before the first change of type
     * included (REA-0019 D10, DEC-0056/C10); and the history of a field shows
     * every act that wrote it.
     *
     * @param provenance where the call comes from, as the surface derived it
     */
    @Transactional
    public void retype(Item item, ItemType type, Map<String, Object> values,
                       Provenance provenance, String address) {
        Optional<DeclaredVersion> version = types.inForce(type);
        List<CheckedField> checked = check(version, values, Set.of(), address, name -> false,
            name -> false);
        item.itemTypeId = type.id;
        item.typeSchemaVersionId = version.map(declared -> declared.version().id).orElse(null);
        if (version.isPresent()) {
            write(item, ItemAct.Kind.RETYPE, version.get(), checked, provenance);
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /**
     * The values an item answers under {@code fields.values}, every one the
     * version of a field it names passed through the read filter (REA-0026
     * D26, REA-0019 S3).
     *
     * <p>In phase draft, those of its workspace as written: a value whose name
     * the version in force of the item's type declares as a field passes
     * through the filter as that field's ({@link ControlFieldReadFilter#answered}),
     * and one whose name it does not declare -- or every value, where the item
     * has no type or its type no version in force -- is asked of the filter by
     * its name and whole value, told the scope of the item and its item type,
     * empty where it has none ({@link ControlFieldReadFilter#answeredUndeclared(
     * CallerFacts, UUID, Optional, String, Object)}, REA-0019 D16, D19), and
     * left out where the filter withholds it. Otherwise the
     * value in force of every field of its version that an act wrote, each
     * passed through the filter whole: a list as its list, a field with members
     * as its records; an empty list in force answered as an empty list and a
     * field never written left out.
     *
     * <p>What the service reads of the workspace for itself, at a submit and
     * at a write of the workspace, is read unfiltered ({@link #draftValues}),
     * so that a value the filter hides is never written back in its place; a
     * write and a submit ask the filter the questions of this method as well
     * ({@link #unwithheld}, {@link #firstAct}), and, of a value under a
     * declared field whose answer is alike, whether the filter withholds it
     * ({@link ControlFieldReadFilter#withholds}), which a read does not ask.
     */
    @Transactional
    public Map<String, Object> valuesOf(Item item) {
        if (item.phase() == Phase.DRAFT) {
            Optional<DeclaredVersion> version = draftVersion(item.itemTypeId);
            Map<String, Object> answer = new LinkedHashMap<>();
            draftValues(item).forEach((name, value) ->
                shownInDraft(item, version, item.itemTypeId, name, value).answer()
                    .ifPresent(answered -> answer.put(name, answered)));
            return answer;
        }
        if (item.typeSchemaVersionId == null) {
            return new LinkedHashMap<>();
        }
        DeclaredVersion version = types.version(item.typeSchemaVersionId);
        Map<Long, CheckedNode> inForce = inForce(item, version);
        Map<String, Object> answer = new LinkedHashMap<>();
        for (ControlField field : version.topFields()) {
            if (inForce.containsKey(field.id)) {
                answer.put(field.name,
                    shownInForce(item, version, field, inForce.get(field.id)).answer()
                        .orElseThrow());
            }
        }
        return answer;
    }

    /**
     * The values a write of the control fields names, without those the caller
     * sends back in the form the read answered them, after refusing a write of
     * a value the read filter withholds from the caller (REA-0019 D21). Called
     * by an update in phase draft, open or in progress, after the token, the
     * visibility and the state of the item and before anything is written or
     * checked; not at a create, an intake or a change of the type of an open
     * item ({@link #retype}), which hold no value or compare none.
     *
     * <p>Withheld is a value the filter answers the caller otherwise than as
     * it is held, asked as {@link #valuesOf} asks it, with the same facts and
     * the value in the same form, or one whose answer is alike that the filter
     * says it withholds ({@link #withheld}, REA-0019 D23); for a name a draft
     * carries that no field of the version declares, an empty answer as
     * well. For each name the write
     * gives a value, in the order of the call:
     *
     * <ul>
     *   <li>A value held and withheld: the name is left out where the value sent
     *       equals the form the filter answers, and otherwise the whole write is
     *       refused, naming the field, without comparing the value sent with the
     *       one held.</li>
     *   <li>A draft value under a name no field of the version declares, where
     *       the filter answers it empty -- asked with the value held, or with the
     *       value sent where none is held: the write is refused naming {@code
     *       fields.values} alone, whether a value is held or not, since the read
     *       leaves the name out and the refusal repeats no name the caller
     *       sent.</li>
     *   <li>Otherwise, a declared field without a value held included, the name
     *       stays as it was sent.</li>
     * </ul>
     *
     * @param itemTypeId in a draft, the item type it carries after the write, whose
     *                   version in force declares its fields as a read after it does;
     *                   of an item in another phase not read
     * @param given      the values the write names under {@code fields.values}
     * @return the values given, those sent back withheld left out
     * @throws WorklistException {@code WRITE_REFUSED} naming the first name refused
     */
    @Transactional
    public Map<String, Object> unwithheld(Item item, @Nullable Long itemTypeId,
                                          Map<String, Object> given) {
        if (given.isEmpty()) {
            return given;
        }
        if (item.phase() == Phase.DRAFT) {
            return unwithheldInDraft(item, itemTypeId, given);
        }
        if (item.typeSchemaVersionId == null) {
            return given;
        }
        DeclaredVersion version = types.version(item.typeSchemaVersionId);
        Map<Long, CheckedNode> inForce = inForce(item, version);
        Map<String, Object> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Object> sent : given.entrySet()) {
            Optional<ControlField> field = version.field(sent.getKey());
            CheckedNode held = field.map(declared -> inForce.get(declared.id)).orElse(null);
            keep(kept, sent.getKey(), sent.getValue(), held == null || sent.getValue() == null
                ? null : shownInForce(item, version, field.orElseThrow(), held));
        }
        return kept;
    }

    /** {@link #unwithheld} of a draft, against the workspace as written. */
    private Map<String, Object> unwithheldInDraft(Item item, @Nullable Long itemTypeId,
                                                  Map<String, Object> given) {
        Optional<DeclaredVersion> version = draftVersion(itemTypeId);
        Map<String, Object> held = draftValues(item);
        Map<String, Object> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Object> sent : given.entrySet()) {
            keep(kept, sent.getKey(), sent.getValue(), heldInDraft(item, version, itemTypeId,
                sent.getKey(), held.get(sent.getKey()), sent.getValue()));
        }
        return kept;
    }

    /**
     * The value a draft holds under a name a write sends a value for, and the
     * filter's answer of it; {@code null} where none is held, or where the
     * write sends none.
     *
     * @throws WorklistException {@code WRITE_REFUSED} naming {@code fields.values}
     *         for a name no field of the version declares that the filter leaves
     *         out, asked with the value held, or with the value sent where none is
     *         held
     */
    private @Nullable Shown heldInDraft(Item item, Optional<DeclaredVersion> version,
                                        @Nullable Long itemTypeId, String name,
                                        @Nullable Object holding, @Nullable Object sent) {
        boolean declared = version.flatMap(each -> each.field(name)).isPresent();
        if (sent == null || (holding == null && declared)) {
            return null;
        }
        Shown shown = shownInDraft(item, version, itemTypeId, name,
            holding != null ? holding : sent);
        if (shown.answer().isEmpty()) {
            throw WorklistException.writeRefused(Field.VALUES.path());
        }
        return holding != null ? shown : null;
    }

    /**
     * Keeps a name of a write, leaves it out where it sends a withheld value
     * back as the filter answers it, and refuses the write where it sends a
     * withheld value otherwise.
     *
     * @param shown the value held under the name and its answer; {@code null} where
     *              none is held
     */
    private void keep(Map<String, Object> kept, String name, @Nullable Object sent,
                      @Nullable Shown shown) {
        if (shown == null || !withheld(shown)) {
            kept.put(name, sent);
            return;
        }
        if (!alike(sent, shown.answer().orElseThrow())) {
            throw WorklistException.writeRefused(FieldRefusal.VALUES + name);
        }
    }

    /**
     * A value held, in the form a read answers it before the read filter, as a
     * JSON tree taken before the filter is asked, so that a filter that
     * changes the value it is handed does not change what its answer is
     * compared with; what the filter answers the caller of it: empty where
     * it leaves the name out; and the question whether the filter withholds
     * it though its answer is alike ({@link ControlFieldReadFilter#withholds}),
     * asked only by {@link #withheld}, never by a read.
     */
    private record Shown(JsonNode held, Optional<Object> answer, BooleanSupplier withholds) {
    }

    /**
     * Whether the read filter withholds a value held from the caller, whole or
     * in part (REA-0019 D21, D23): it answers the value otherwise than as it
     * is held, or leaves its name out, or -- for a value under a declared
     * field whose answer is alike -- says that it withholds it. The one
     * decision a write and a submit take of a value held, in a draft and in
     * force.
     */
    private boolean withheld(Shown shown) {
        return shown.answer().map(answer -> !shown.held().equals(ALIKE, json.valueToTree(answer))
                || shown.withholds().getAsBoolean())
            .orElse(true);
    }

    /**
     * What the read filter answers the caller of a value of a draft: as the
     * value of the field the version in force of the draft's type declares
     * under its name, and otherwise -- every value, where the draft has no
     * type or its type no version in force -- by its name and whole value,
     * told the scope and the item type (REA-0019 D16, D19). The one question
     * a read, a write and a submit ask of a draft value.
     *
     * @param itemTypeId the item type of the draft the question is asked for
     */
    private Shown shownInDraft(Item item, Optional<DeclaredVersion> version,
                               @Nullable Long itemTypeId, String name, Object value) {
        Optional<ControlField> field = version.flatMap(declared -> declared.field(name));
        JsonNode held = json.valueToTree(value);
        if (field.isPresent()) {
            return new Shown(held,
                Optional.of(readFilter.answered(field.get(), callerFacts(item.scopeId), value)),
                () -> readFilter.withholds(field.get(), callerFacts(item.scopeId), value));
        }
        return new Shown(held, readFilter.answeredUndeclared(callerFacts(item.scopeId),
            item.scopeId, Optional.ofNullable(itemTypeId), name, value), () -> false);
    }

    /**
     * What the read filter answers the caller of the value in force of a
     * field, passed whole: a list as its list, a field with members as its
     * records. The one question a read and a write ask of a value in force.
     */
    private Shown shownInForce(Item item, DeclaredVersion version, ControlField field,
                               CheckedNode held) {
        Object value = answered(version, held);
        JsonNode taken = json.valueToTree(value);
        return new Shown(taken,
            Optional.of(readFilter.answered(field, callerFacts(item.scopeId), value)),
            () -> readFilter.withholds(field, callerFacts(item.scopeId), value));
    }

    /** The version in force of the type of a draft; empty for a draft without one. */
    private Optional<DeclaredVersion> draftVersion(@Nullable Long itemTypeId) {
        return itemTypeId == null ? Optional.empty() : types.inForce(types.type(itemTypeId));
    }

    /**
     * Two values alike as JSON: of one shape, a number compared by its value
     * and not its scale or its Java type, as a value read and a value sent
     * back through JSON may differ in both.
     */
    private boolean alike(@Nullable Object one, @Nullable Object other) {
        return json.valueToTree(one).equals(ALIKE, json.valueToTree(other));
    }

    /**
     * The facts of the call the read filter is told for a scope
     * (REA-0019 D15, D16, D19), as the source of the facts of the build
     * answers them ({@link CallerFactsSource}), asked at most once per call
     * and scope ({@link CallerFactsOnce}). Called where the filter is asked a
     * question, so that a call that asks it none asks the source nothing.
     * The community source answers from
     * the facts of the call the service established ({@link CurrentCallFacts}),
     * the source the permission check of the doors reads as well; the subject
     * alone, with no right, for a call that carries none. The read filter's
     * questions in the core take their facts from this method.
     */
    public CallerFacts callerFacts(UUID scopeId) {
        return facts.of(scopeId);
    }

    /**
     * One entry of the history of a field (REA-0019 D7): an act that wrote it,
     * by its place among the acts of the item, its kind, its actor, its time,
     * and the value it wrote as it is answered.
     *
     * @param actId the identity of the act, which a cursor continues after
     * @param act   the place of the act among the acts of the item, from 1
     */
    public record HistoryEntry(long actId, int act, String kind, String actor, Instant at,
                               Object value) {

        /** The entry as the answer carries it. */
        public Map<String, Object> answer() {
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("act", act);
            answer.put("kind", kind);
            answer.put("actor", actor);
            answer.put("at", at.toString());
            answer.put("value", value);
            return answer;
        }
    }

    /**
     * Whether the history of a field can be read on an item of the version
     * given: the version declares a field at the top of its schema, which is
     * what {@link #history} reads against. An item of no version declares
     * none, and every history of it is refused.
     */
    @Transactional
    public boolean historied(@Nullable Long versionId) {
        return versionOf(versionId).filter(version -> !version.topFields().isEmpty()).isPresent();
    }

    private Optional<DeclaredVersion> versionOf(@Nullable Long versionId) {
        return versionId == null ? Optional.empty() : Optional.of(types.version(versionId));
    }

    /**
     * The history of a field of an item: per act that wrote it, oldest first,
     * the entry with the value the act wrote, read from the acts and never
     * from a projection, each value passed through the read filter, a list
     * whole and a field with members as its records. The field is one the
     * version of the item declares; an item in phase draft, of no type or of a
     * type without a version, declares none.
     *
     * @param rows  how many entries to read at most
     * @param after the act the entries continue after; absent for the first
     * @throws WorklistException {@code ARGUMENT_UNKNOWN} naming {@code field}
     *         and accepting the fields the version declares, never the name sent
     */
    @Transactional
    public List<HistoryEntry> history(Item item, String field, int rows, @Nullable Long after) {
        Optional<DeclaredVersion> version = versionOf(item.typeSchemaVersionId);
        ControlField declared = version.flatMap(held -> held.field(field)).orElseThrow(() ->
            new WorklistException(WorklistException.Reason.ARGUMENT_UNKNOWN,
                List.of(HISTORY_FIELD), version.map(DeclaredVersion::topFields).orElseGet(List::of)
                    .stream().map(each -> FieldRefusal.VALUES + each.name).toList()));
        DeclaredVersion in = version.orElseThrow();
        List<Long> acts = store.actsOf(item.id);
        List<HistoryEntry> entries = new ArrayList<>();
        if (in.heldAsList(declared)) {
            FieldTree tree = new FieldTree(in);
            for (ControlFieldRepository.WrittenBy<ItemFieldList> list
                    : store.listsWritten(item.id, declared.id, after, rows)) {
                CheckedNode written = tree.read(declared, store.elementsOf(list.written().id));
                entries.add(entry(list.act(), acts, readFilter.answered(declared,
                    callerFacts(item.scopeId), answered(in, written))));
            }
        } else {
            for (ControlFieldRepository.WrittenBy<FieldValue> value
                    : store.valuesWritten(item.id, declared.id, after, rows)) {
                entries.add(entry(value.act(), acts, readFilter.answered(declared,
                    callerFacts(item.scopeId),
                    answered(in, new CheckedNode.Value(value.written().typed())))));
            }
        }
        return List.copyOf(entries);
    }

    private static HistoryEntry entry(ItemAct act, List<Long> acts, Object value) {
        return new HistoryEntry(act.id, acts.indexOf(act.id) + 1, act.kind, act.actorSubject,
            act.at, value);
    }

    /** The number of the version of an item, where it carries one. */
    @Transactional
    public Optional<Integer> versionNumberOf(Item item) {
        return Optional.ofNullable(item.typeSchemaVersionId)
            .map(id -> types.version(id).version().version);
    }

    // ------------------------------------------------------------------
    // The check, and the rows of an act
    // ------------------------------------------------------------------

    /**
     * The values given, checked against a version: the fields an act writes,
     * typed, in the order of the version.
     *
     * <p>In this order (REA-0019 D21, D22): a value under a name the version
     * does not declare that the read shows the caller refuses with {@code
     * CONTRACT_FIELD_UNDECLARED}; then the type check answers over the declared
     * values alone, and its first refusal refuses; then a value under an
     * undeclared name the read leaves out refuses with {@code
     * CONTRACT_FIELD_MISTYPED} at {@code fields.values}, naming neither the
     * name nor the value. Without a version every value is undeclared and the
     * type check is not asked.
     *
     * @param inForce  the fields of the version in force on the item before the act,
     *                 which a required field need not be named again for; a
     *                 required field the act names is required of it all the
     *                 same, so that a required list is not written empty
     * @param withheld whether the read filter withholds the value given under a name
     *                 from the caller, asked only where the type check refuses: a
     *                 refusal at a withheld field answers {@code
     *                 CONTRACT_FIELD_MISTYPED} whatever the check answered, so that
     *                 the code tells nothing of the value (REA-0019 D21)
     * @param leftOut  whether the read leaves out the value given under a name the
     *                 version does not declare, asked only for such a name
     */
    private List<CheckedField> check(Optional<DeclaredVersion> version,
                                     Map<String, Object> given, Set<Long> inForce,
                                     @Nullable String address, Predicate<String> withheld,
                                     Predicate<String> leftOut) {
        Map<String, Object> present = new LinkedHashMap<>();
        given.forEach((name, value) -> {
            if (value != null) {
                present.put(name, value);
            }
        });
        List<ControlField> fields = version.map(DeclaredVersion::topFields).orElseGet(List::of);
        Set<String> declared = Set.copyOf(fields.stream().map(field -> field.name).toList());
        List<String> undeclared = present.keySet().stream()
            .filter(name -> !declared.contains(name)).toList();
        if (!undeclared.stream().allMatch(leftOut)) {
            throw WorklistException.contract(WorklistException.Reason.CONTRACT_FIELD_UNDECLARED,
                fields.stream().map(field -> FieldRefusal.VALUES + field.name).toList(), address);
        }
        undeclared.forEach(present::remove);
        List<CheckedField> checked = version.isEmpty() ? List.of()
            : checkDeclared(version.get(), fields, present, inForce, address, withheld);
        if (!undeclared.isEmpty()) {
            throw WorklistException.contract(WorklistException.Reason.CONTRACT_FIELD_MISTYPED,
                List.of(Field.VALUES.path()), address);
        }
        return checked;
    }

    /** The declared values given, through the type check, which never sees another. */
    private List<CheckedField> checkDeclared(DeclaredVersion version, List<ControlField> fields,
                                             Map<String, Object> present, Set<Long> inForce,
                                             @Nullable String address,
                                             Predicate<String> withheld) {
        Set<String> declared = Set.copyOf(fields.stream().map(field -> field.name).toList());
        List<FieldContract> contract = fields.stream()
            .map(field -> new FieldContract(field, field.required
                && (!inForce.contains(field.id) || present.containsKey(field.name))))
            .toList();
        List<FieldRefusal> refusals = typeCheck.refusals(version, contract,
            Collections.unmodifiableMap(present));
        if (!refusals.isEmpty()) {
            FieldRefusal first = refusals.get(0);
            if (!declared.contains(first.field())) {
                throw new IllegalStateException("a refusal of the type check names a field of "
                    + "the version");
            }
            WorklistException.Reason reason = withheld.test(first.field())
                ? WorklistException.Reason.CONTRACT_FIELD_MISTYPED : first.code().reason();
            throw WorklistException.contract(reason, List.of(first.path()), address);
        }
        List<CheckedField> checked = new ArrayList<>();
        for (ControlField field : fields) {
            Object value = present.get(field.name);
            if (value != null) {
                checked.add(typeCheck.checked(version, field, value));
            }
        }
        return List.copyOf(checked);
    }

    /**
     * Writes an act with its values and moves the projections, in the
     * transaction of the act; then hands the act to the additional store, whose
     * failure rolls the act back.
     */
    private void write(Item item, ItemAct.Kind kind, DeclaredVersion version,
                       List<CheckedField> checked, Provenance provenance) {
        ItemAct act = new ItemAct();
        act.scopeId = item.scopeId;
        act.itemId = item.id;
        act.kind = kind.token();
        act.attribute(provenance);
        act.at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        store.insert(act);

        Map<Long, ItemFieldValue> projected = store.projectedValuesOf(item.id);
        FieldTree tree = new FieldTree(version);
        for (CheckedField field : checked) {
            if (version.heldAsList(field.field())) {
                writeList(item, act, version, tree, field);
            } else {
                writeValue(item, act, version, field, projected.get(field.field().id));
            }
        }
        store.flush();
        additionalStorage.store(act, checked);
    }

    private void writeValue(Item item, ItemAct act, DeclaredVersion version, CheckedField checked,
                            @Nullable ItemFieldValue projection) {
        ControlField field = checked.field();
        TypedValue typed = checked.value();
        FieldValue value = new FieldValue();
        value.scopeId = item.scopeId;
        value.actId = act.id;
        value.controlFieldId = field.id;
        value.valueType = field.type;
        value.enumerationId = field.enumerationId;
        value.booleanValue = typed.booleanValue();
        value.numberValue = typed.numberValue();
        value.dateValue = typed.dateValue();
        value.textValue = typed.textValue();
        value.choiceValueId = typed.choiceId();
        store.insert(value);

        Integer ordinal = typed.choiceId() == null ? null
            : version.value(typed.choiceId()).map(declared -> declared.ordinal).orElse(null);
        if (projection != null) {
            projection.move(value, ordinal);
            return;
        }
        ItemFieldValue row = new ItemFieldValue();
        row.scopeId = item.scopeId;
        row.itemId = item.id;
        row.controlFieldId = field.id;
        row.itemTypeId = item.itemTypeId;
        row.itemNumber = item.number;
        row.fieldName = field.name;
        row.move(value, ordinal);
        store.insert(row);
    }

    /**
     * Writes the list of a field held as a list: its tree as the elements of
     * the list ({@link FieldTree}), and, for a field without members, the
     * projection of its values in place of the rows the field held there. No
     * element of a record is projected (REA-0027 D5), and only the values of
     * a field of a type in {@link ControlField#PROJECTED_TYPES} are (D24,
     * D25): a field of any other type keeps no row in the projection.
     */
    private void writeList(Item item, ItemAct act, DeclaredVersion version, FieldTree tree,
                           CheckedField checked) {
        ControlField field = checked.field();
        ItemFieldList list = new ItemFieldList();
        list.scopeId = item.scopeId;
        list.actId = act.id;
        list.controlFieldId = field.id;
        list.valueType = field.type;
        store.insert(list);

        tree.write(list, field, checked.tree(), store::insert);
        if (version.hasMembers(field)) {
            return;
        }
        store.deleteMembers(item.id, field.id);
        if (!ControlField.PROJECTED_TYPES.contains(field.type)) {
            return;
        }
        for (int i = 0; i < checked.values().size(); i++) {
            TypedValue typed = checked.values().get(i);
            ItemFieldMember member = new ItemFieldMember();
            member.scopeId = item.scopeId;
            member.itemId = item.id;
            member.controlFieldId = field.id;
            member.fieldListId = list.id;
            member.ordinal = i;
            member.valueType = field.type;
            member.booleanValue = typed.booleanValue();
            member.numberValue = typed.numberValue();
            member.dateValue = typed.dateValue();
            member.textValue = typed.textValue();
            member.choiceValueId = typed.choiceId();
            member.itemTypeId = Objects.requireNonNull(item.itemTypeId,
                "an item with a version carries its type");
            member.itemNumber = item.number;
            member.fieldName = field.name;
            store.insert(member);
        }
    }

    /**
     * The values in force on an item of the fields of its version, by field:
     * the typed value of a field not marked many, read from its projection;
     * the tree of the list in force of a field held as a list -- marked many,
     * or with members -- the list the last act that wrote the field wrote
     * (REA-0027 D5), its elements read in one query per list. A field no act
     * wrote under the version has no entry.
     */
    private Map<Long, CheckedNode> inForce(Item item, DeclaredVersion version) {
        Map<Long, ItemFieldValue> projected = store.projectedValuesOf(item.id);
        List<Long> held = version.topFields().stream()
            .filter(version::heldAsList)
            .map(field -> field.id)
            .toList();
        Map<Long, ItemFieldList> lists = store.listsInForce(item.id, held);
        FieldTree tree = new FieldTree(version);
        Map<Long, CheckedNode> inForce = new LinkedHashMap<>();
        for (ControlField field : version.topFields()) {
            if (version.heldAsList(field)) {
                if (lists.containsKey(field.id)) {
                    inForce.put(field.id, tree.read(field,
                        store.elementsOf(lists.get(field.id).id)));
                }
            } else if (projected.containsKey(field.id)) {
                inForce.put(field.id, new CheckedNode.Value(projected.get(field.id).typed()));
            }
        }
        return inForce;
    }

    /** Whether a checked value equals the one in force, compared as trees of typed values. */
    private static boolean unchanged(CheckedField checked, Map<Long, CheckedNode> inForce) {
        CheckedNode held = inForce.get(checked.field().id);
        return held != null && same(held, checked.tree());
    }

    /**
     * Two trees alike: of one shape, a list with its nodes alike at each place,
     * a record with the same members, each alike, and two values alike.
     */
    private static boolean same(CheckedNode held, CheckedNode given) {
        return switch (held) {
            case CheckedNode.Value one -> given instanceof CheckedNode.Value other
                && same(one.value(), other.value());
            case CheckedNode.Items list -> {
                if (!(given instanceof CheckedNode.Items other)
                        || other.items().size() != list.items().size()) {
                    yield false;
                }
                for (int i = 0; i < list.items().size(); i++) {
                    if (!same(list.items().get(i), other.items().get(i))) {
                        yield false;
                    }
                }
                yield true;
            }
            case CheckedNode.Members heldMembers -> given instanceof CheckedNode.Members other
                && heldMembers.members().keySet().equals(other.members().keySet())
                && heldMembers.members().entrySet().stream().allMatch(member -> {
                    CheckedNode sent = other.members().get(member.getKey());
                    return sent != null && same(member.getValue(), sent);
                });
        };
    }

    /** Two typed values alike, a number compared by its value and not its scale. */
    private static boolean same(TypedValue held, TypedValue given) {
        if (held.numberValue() != null && given.numberValue() != null) {
            return held.numberValue().compareTo(given.numberValue()) == 0;
        }
        return held.equals(given);
    }

    /**
     * A value as the answer carries it: a boolean and a number as themselves,
     * a date as {@code yyyy-MM-dd}, a text and a reference as text, a choice as
     * the value of its enumeration; a list as the JSON array of its nodes so
     * answered, and a record as the JSON object of the members it holds by
     * their names, in the order of their declaration (REA-0027 D22).
     */
    private static Object answered(DeclaredVersion version, CheckedNode held) {
        return switch (held) {
            case CheckedNode.Value one -> one(version, one.value());
            case CheckedNode.Items list -> list.items().stream()
                .map(node -> answered(version, node))
                .toList();
            case CheckedNode.Members sent -> {
                Map<String, Object> members = new LinkedHashMap<>();
                sent.members().forEach((name, node) ->
                    members.put(name, answered(version, node)));
                yield members;
            }
        };
    }

    private static Object one(DeclaredVersion version, TypedValue value) {
        if (value.booleanValue() != null) {
            return value.booleanValue();
        }
        if (value.numberValue() != null) {
            return value.numberValue();
        }
        if (value.dateValue() != null) {
            return value.dateValue().toString();
        }
        if (value.choiceId() != null) {
            return version.value(value.choiceId()).map(declared -> declared.value)
                .orElseThrow(() -> new IllegalStateException(
                    "a choice names a value of its field's enumeration"));
        }
        return Objects.requireNonNull(value.textValue(),
            "a typed value holds one of its five columns");
    }


    private Map<String, Object> read(String document) {
        try {
            return json.readValue(document, DOCUMENT);
        } catch (JsonProcessingException unreadable) {
            throw new IllegalStateException("the workspace of a draft holds a JSON object",
                unreadable);
        }
    }

    private String write(Map<String, Object> values) {
        try {
            return json.writeValueAsString(values);
        } catch (JsonProcessingException unwritable) {
            throw new IllegalStateException("the values of a draft are a JSON object",
                unwritable);
        }
    }
}

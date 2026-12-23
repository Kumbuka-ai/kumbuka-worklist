/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.CounterProbe;
import java.util.List;
import java.util.Map;

/**
 * The counter-probe's own transcription of the worklist declaration (ADR-0039).
 *
 * <p>Written by hand from the verb surface specification, the router's verb
 * catalogue and the refusal model, and importing nothing from the production
 * packages: a check that derived its expectation from the declaration it
 * checks would be consistent with itself and prove nothing. It is the
 * counter-probe, never the source. {@code DeclarationConformanceIT} compares the
 * running service's {@code GET /api/declaration} against it field by field.
 *
 * <p>The effect classes are the router's names, verbatim, so that the router
 * reads them without a mapping.
 */
@CounterProbe
public final class DeclarationSpecification {

    private DeclarationSpecification() {
    }

    /**
     * One argument as a caller sends it.
     *
     * @param defaultValue the fallback in its own JSON type, as the parsed
     *                     answer holds it; null where the argument declares none
     * @param minimum      the least number the argument takes; null where unbounded
     * @param maximum      the greatest number the argument takes; null where unbounded
     */
    public record Arg(String name, String type, boolean required, Object defaultValue,
                      List<String> values, Integer minimum, Integer maximum) {

        Arg(String name, String type, boolean required, Object defaultValue,
            List<String> values) {
            this(name, type, required, defaultValue, values, null, null);
        }

        static Arg req(String name, String type) {
            return new Arg(name, type, true, null, List.of());
        }

        static Arg opt(String name, String type, Object defaultValue) {
            return new Arg(name, type, false, defaultValue, List.of());
        }

        static Arg view(String... views) {
            return new Arg("selector", "string", true, null, List.of(views));
        }

        /** The same argument, bounded (C5.4); null for a side that is open. */
        Arg bounded(Integer least, Integer greatest) {
            return new Arg(name, type, required, defaultValue, values, least, greatest);
        }
    }

    /**
     * One verb as the declaration carries it.
     *
     * @param answer the shape of its answer; the members of each shape are
     *               {@link #ANSWER_MEMBERS}
     */
    public record Verb(String identity, String effectClass, String answer, List<Arg> args,
                       List<String> reasons) {

        /** The name the verb is called under on REST: the identity without the scheme. */
        public String restName() {
            return identity.substring(SCHEME.length() + 1);
        }
    }

    public static final String SCHEME = "worklist";

    /** The shape of the declaration, the same for every service (C5.5). */
    public static final String SHAPE_VERSION = "3";

    /** The form of a worklist address; the service has no technical one. */
    public static final String ADDRESS_FORM = "worklist://<scope>/<selector>/<number>";

    /**
     * The kinds of object that carry rules for their readers (C5.8): the
     * contract names a memory entry of type constraint or convention, the
     * memory digest and a dispatch process definition, and no kind of the
     * worklist, so the worklist declares the empty list.
     */
    public static final List<String> RULE_CARRYING = List.of();

    /** Where every argument of this service travels: the top level. */
    public static final String PLACEMENT = "TOP";

    /**
     * The members each answer shape carries at its top level: an answer about
     * one object names the calls open to the caller under {@code next} (C6.1).
     */
    public static final Map<String, List<String>> ANSWER_MEMBERS = Map.of(
        "OBJECT", List.of("address", "fields", "[conflict_token]", "next"),
        "OBJECT_CREATED", List.of("address", "fields", "[conflict_token]", "next"),
        "OBJECT_LISTING", List.of("objects", "[next_cursor]"));

    /** The effect classes the worklist verbs take, in the order the declaration lists them. */
    public static final List<String> DECLARED_EFFECT_CLASSES = List.of(
        "ITEM_READ", "ITEM_READ_CALL", "COLLECTION_READ", "CREATE", "FIELD_WRITE",
        "GRAPH_ADD_OR_REMOVE", "ITEM_TRANSITION", "COLLECTION_COMPOUND");

    private static final Arg SCOPE = Arg.req("scope", "string");
    private static final Arg ITEM_VIEW = Arg.view("item");
    private static final Arg ITERATION_VIEW = Arg.view("iteration");
    private static final Arg ADDRESS = Arg.req("address", "string");
    private static final Arg TOKEN = Arg.req("conflict_token", "string");
    private static final Arg FIELDS = Arg.req("fields", "object");
    private static final Arg TO_ITEM = Arg.req("to_item", "string");
    private static final Arg TYPE = Arg.req("type", "string");
    private static final Arg TAG = Arg.req("tag", "string");
    /** The status a transition of an item sets in the phase it enters. */
    private static final Arg STATUS = Arg.opt("status", "string", null);
    /** The reason of a close, mandatory only where the item leaves in_progress. */
    private static final Arg REASON_OPT = Arg.opt("reason", "string", null);

    /**
     * Every refusal a call can meet before its own work begins, the refusal of
     * a permission its door declares and the caller does not hold among them
     * (contract C8.7, {@code ROLE_INSUFFICIENT}).
     */
    private static final List<String> COMMON = List.of(
        "ADDRESS_MALFORMED", "NOT_FOUND", "SESSION_NOT_BOUND", "SCOPE_KIND_UNSUPPORTED",
        "ARGUMENT_MISSING", "ARGUMENT_UNKNOWN", "ARGUMENT_INVALID", "PAYLOAD_MALFORMED",
        "UNEXPECTED_FAILURE", "ROLE_INSUFFICIENT");

    /**
     * What a writing call can add: the scope's state, the caller's read-only
     * permissions (contract C8.7, {@code SCOPE_READ_ONLY}), the view.
     */
    private static final List<String> WRITE = List.of(
        "SCOPE_LOCKED", "SCOPE_READ_ONLY", "SELECTOR_UNDECLARED", "SELECTOR_WITHDRAWN");

    /** What a write carrying a conflict token can add. */
    private static final List<String> TOKENED = List.of(
        "CONFLICT_TOKEN_MISSING", "CONFLICT_TOKEN_STALE", "ADDRESS_READ_ONLY");

    /**
     * What a write of control fields can add (REA-0019 S3): a field the
     * version does not declare, a required one left out, a value of the wrong
     * type, a value outside its enumeration.
     */
    private static final List<String> CONTRACT = List.of(
        "CONTRACT_FIELD_UNDECLARED", "CONTRACT_FIELD_MISSING", "CONTRACT_FIELD_MISTYPED",
        "CONTRACT_VALUE_UNENUMERATED");

    public static final List<Verb> VERBS = List.of(
        // submit (REA-0011 D12): the REST surface submits the draft in the
        // same act; a boolean, false by default. TRANSITION_REFUSED: the
        // guard of submit refuses the draft.
        new Verb("worklist_create", "CREATE", "OBJECT_CREATED",
            List.of(SCOPE, Arg.view("item", "iteration", "milestone"), FIELDS,
                Arg.opt("idempotency_key", "string", null),
                Arg.opt("submit", "boolean", false)),
            reasons(WRITE, List.of("SELECTOR_DECLARED_NOT_WRITTEN", "FIELD_RETRACTED",
                "FIELD_NOT_SETTABLE", "INVALID_VALUE", "VALUE_UNDECLARED",
                "WORKSTREAM_WITHDRAWN", "ITEM_WORKSTREAM_MISSING"), CONTRACT,
                List.of("CARDINALITY_EXCEEDED", "IDEMPOTENCY_KEY_REUSED",
                    "TRANSITION_REFUSED"))),
        // fulfilment: the latest entry per criterion and instance, or the
        // whole ledger in booking order. cancelled: a count of the cancelled
        // references and relations, or with them the entries (REA-0011 D15).
        new Verb("worklist_read", "ITEM_READ", "OBJECT", List.of(ADDRESS,
                new Arg("fulfilment", "string", false, "latest", List.of("latest", "all")),
                new Arg("cancelled", "string", false, "count", List.of("count", "all"))),
            reasons(List.of("SELECTOR_UNDECLARED", "ITERATION_ABSENT"))),
        // The history of a control field of an item (REA-0019 D7): a read at
        // the item, the field by its name, one page of the acts that wrote it,
        // paged as a query is. A field the version does not declare is an
        // argument the call does not know.
        new Verb("worklist_history", "ITEM_READ_CALL", "OBJECT_LISTING",
            List.of(ADDRESS, Arg.req("field", "string"),
                Arg.opt("page_size", "integer", 50).bounded(1, 200),
                Arg.opt("after", "string", null)),
            reasons(List.of("SELECTOR_UNDECLARED", "VERB_UNCARRIED", "PAGE_SIZE_REJECTED",
                "CURSOR_MALFORMED", "CURSOR_FOREIGN"))),
        new Verb("worklist_update", "FIELD_WRITE", "OBJECT",
            List.of(ADDRESS, TOKEN, FIELDS),
            reasons(WRITE, TOKENED, List.of("SELECTOR_DECLARED_NOT_WRITTEN",
                "FIELD_RETRACTED", "FIELD_NOT_SETTABLE", "INVALID_VALUE", "VALUE_UNDECLARED",
                "WORKSTREAM_WITHDRAWN", "ITEM_WORKSTREAM_MISSING"), CONTRACT,
                List.of("TRANSITION_REFUSED"))),
        new Verb("worklist_query", "COLLECTION_READ", "OBJECT_LISTING",
            List.of(SCOPE, Arg.view("item", "iteration", "milestone", "workstream"),
                Arg.opt("filter", "object", null),
                Arg.opt("page_size", "integer", 50).bounded(1, 200),
                Arg.opt("after", "string", null),
                new Arg("sort", "string", false, "id",
                    List.of("id", "created_at", "rank", "fields.<name>")),
                new Arg("direction", "string", false, "asc", List.of("asc", "desc"))),
            reasons(List.of("SELECTOR_UNDECLARED", "SELECTOR_WITHDRAWN", "PREDICATE_UNKNOWN",
                "VALUE_UNDECLARED", "PAGE_SIZE_REJECTED", "CURSOR_MALFORMED", "CURSOR_FOREIGN",
                "SORT_UNDECLARED"))),
        // close acts on an item too (REA-0011 D1): a reason, mandatory where
        // the item leaves in_progress, and the status of the phase closed.
        new Verb("worklist_close", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, TOKEN, Arg.opt("produced", "string", null), REASON_OPT, STATUS),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED",
                "ITERATION_INCOMPLETE", "ITERATION_PRODUCED_MISSING", "VALUE_UNDECLARED",
                "INVALID_VALUE"))),
        // The transitions of an item (REA-0011 D1), each refused by state
        // where the item's phase does not open it.
        // submit writes the control fields of the draft as the item's first
        // act and checks them against the version in force (REA-0019 S3).
        new Verb("worklist_submit", "ITEM_TRANSITION", "OBJECT", List.of(ADDRESS, TOKEN),
            reasons(WRITE, TOKENED, CONTRACT, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED"))),
        new Verb("worklist_discard", "ITEM_TRANSITION", "OBJECT", List.of(ADDRESS, TOKEN),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED"))),
        new Verb("worklist_start", "ITEM_TRANSITION", "OBJECT", List.of(ADDRESS, TOKEN, STATUS),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED",
                "VALUE_UNDECLARED", "INVALID_VALUE"))),
        new Verb("worklist_return", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, TOKEN, Arg.req("reason", "string"), STATUS),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED",
                "VALUE_UNDECLARED", "INVALID_VALUE"))),
        new Verb("worklist_advance", "COLLECTION_COMPOUND", "OBJECT",
            List.of(SCOPE, ITERATION_VIEW, TOKEN),
            reasons(WRITE, List.of("CONFLICT_TOKEN_MISSING", "CONFLICT_TOKEN_STALE", "VERB_UNCARRIED",
                "ITERATION_ABSENT", "SETTING_ABSENT"))),
        new Verb("worklist_plan", "GRAPH_ADD_OR_REMOVE", "OBJECT_CREATED",
            List.of(ADDRESS, TOKEN),
            reasons(WRITE, TOKENED, List.of("MEMBERSHIP_PRESENT", "TRANSITION_REFUSED",
                "ITEM_UNPLANNABLE", "CARDINALITY_EXCEEDED"))),
        new Verb("worklist_unplan", "GRAPH_ADD_OR_REMOVE", "OBJECT", List.of(ADDRESS, TOKEN),
            reasons(WRITE, TOKENED, List.of("TRANSITION_REFUSED"))),
        // TRANSITION_REFUSED: duplicate_of closes the item and is open only
        // where closing is (REA-0011 D18).
        new Verb("worklist_relate", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, TOKEN, TO_ITEM, TYPE),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "INVALID_VALUE",
                "VALUE_UNDECLARED", "TRANSITION_REFUSED"))),
        // unrelate cancels the edge with a mandatory reason, and is refused by
        // state on an item in progress (REA-0011 D15, D8).
        new Verb("worklist_unrelate", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, TOKEN, TO_ITEM, TYPE, Arg.req("reason", "string")),
            reasons(WRITE, TOKENED, List.of("VERB_UNCARRIED", "INVALID_VALUE",
                "VALUE_UNDECLARED", "TRANSITION_REFUSED"))),
        // The item types and the versions of their schemas (REA-0019 S2), at
        // the collection of the item view. define checks the version it
        // writes and answers with the codes of the contract, and with
        // INVALID_VALUE for a schema of more than 1,000 entries (REA-0019
        // D17); activate refuses a version that is or was in force by state.
        new Verb("worklist_type_declare", "COLLECTION_COMPOUND", "OBJECT",
            List.of(SCOPE, Arg.req("name", "string")),
            reasons(WRITE, List.of("VERB_UNCARRIED", "INVALID_VALUE"))),
        new Verb("worklist_define", "COLLECTION_COMPOUND", "OBJECT",
            List.of(SCOPE, Arg.req("type", "string"), FIELDS),
            reasons(WRITE, CONTRACT, List.of("VERB_UNCARRIED", "INVALID_VALUE"))),
        new Verb("worklist_activate", "COLLECTION_COMPOUND", "OBJECT",
            List.of(SCOPE, Arg.req("type", "string"),
                Arg.req("version", "integer").bounded(1, null)),
            reasons(WRITE, List.of("VERB_UNCARRIED", "TRANSITION_REFUSED"))),
        new Verb("worklist_validate", "COLLECTION_COMPOUND", "OBJECT",
            List.of(SCOPE, ITEM_VIEW),
            reasons(List.of("SELECTOR_UNDECLARED", "SELECTOR_WITHDRAWN", "VERB_UNCARRIED"))),
        // The tags (sprint/210): a write on an addressed object that presents
        // no conflict token, classed as an item transition.
        new Verb("worklist_tag_attach", "ITEM_TRANSITION", "OBJECT", List.of(ADDRESS, TAG),
            reasons(WRITE, List.of("TAG_ITEM_ONLY", "VALUE_UNDECLARED", "TAG_WITHDRAWN",
                "TRANSITION_REFUSED"))),
        new Verb("worklist_tag_detach", "ITEM_TRANSITION", "OBJECT", List.of(ADDRESS, TAG),
            reasons(WRITE, List.of("TAG_ITEM_ONLY", "VALUE_UNDECLARED", "TRANSITION_REFUSED"))),
        // The fulfilment ledger: a write beside the item that presents no
        // conflict token, as the tags; the entries are a list. A draft takes
        // no booking (Annex A1).
        new Verb("worklist_book", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, Arg.req("instance", "string"), Arg.req("entries", "array")),
            reasons(WRITE, List.of("VERB_UNCARRIED", "INVALID_VALUE", "TRANSITION_REFUSED"))),
        // The addenda (REA-0011 D1, D13): an append-only text beside the
        // item that presents no conflict token, as the tags and the ledger.
        // Open on an item that is open or in progress; a draft and a closed
        // item refuse it by state.
        new Verb("worklist_addendum", "ITEM_TRANSITION", "OBJECT",
            List.of(ADDRESS, Arg.req("text", "string")),
            reasons(WRITE, List.of("VERB_UNCARRIED", "INVALID_VALUE", "TRANSITION_REFUSED"))));

    @SafeVarargs
    private static List<String> reasons(List<String>... groups) {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(COMMON);
        for (List<String> group : groups) {
            all.addAll(group);
        }
        return List.copyOf(all);
    }

    /** The effect classes the router knows, verbatim from its catalogue. */
    public static final List<String> EFFECT_CLASSES = List.of(
        "ITEM_READ", "COLLECTION_READ", "SCHEME_READ", "SCOPE_READ", "SCOPE_COMPOUND",
        "CREATE", "FIELD_WRITE", "GRAPH_ADD_OR_REMOVE", "ITEM_TRANSITION", "ITEM_READ_CALL",
        "ITEM_DELETE", "COLLECTION_COMPOUND");

    /** Kept for reading convenience in failure messages. */
    public static Map<String, Verb> byIdentity() {
        Map<String, Verb> map = new java.util.LinkedHashMap<>();
        VERBS.forEach(v -> map.put(v.identity(), v));
        return map;
    }
}

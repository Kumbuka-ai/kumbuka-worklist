/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.domain.ControlField;
import ai.kumbuka.worklist.domain.ControlFieldService;
import ai.kumbuka.worklist.domain.Field;
import ai.kumbuka.worklist.domain.PageCursor;
import ai.kumbuka.worklist.domain.QueryFilter;
import ai.kumbuka.worklist.domain.QuerySpec;
import ai.kumbuka.worklist.domain.SchemaDraft;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SortKey;
import ai.kumbuka.worklist.domain.WorklistPermission;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The one declaration of the verbs this service carries: their names, their
 * arguments, the value sets those arguments take, and which text describes
 * each of them.
 *
 * <p>Everything a caller is told about a verb is read from here. The tool list
 * of the MCP adapter is generated from it, and the placeholder types a text may
 * carry -- {@link ArgumentName}, {@link ArgumentPath}, {@link VerbName},
 * {@link Bound} -- come into being here and nowhere else: a name that arrived
 * with a call can only become one of them by being one this declaration holds.
 *
 * <p>The texts are named, never written, here. A description is a reference to
 * a method of a message bundle; the words live in
 * {@code src/main/resources/messages/}.
 */
public final class SurfaceDeclaration {

    /**
     * The most characters a verb's description may carry (C5.6). A description
     * over it fails the start of the service, and with it every test that boots
     * the service: the build.
     */
    public static final int DESCRIPTION_BUDGET = 500;

    /** The member and argument an object's address travels under. */
    private static final String ADDRESS_MEMBER = "address";

    /** The argument a token travels in, and the member at the top of an answer that carries it (C6.1). */
    private static final String TOKEN_MEMBER = "conflict_token";

    /** The member at the top of an answer that names the calls open on the object (C6.1). */
    private static final String NEXT_MEMBER = "next";

    /** The arguments of {@code book}: the reporting instance and its entries. */
    public static final String BOOK_INSTANCE = "instance";
    public static final String BOOK_ENTRIES = "entries";

    /** The argument of {@code addendum}: what the addendum says. */
    public static final String ADDENDUM_TEXT = "text";

    /**
     * The option of {@code read} on an item, and its two values: the latest
     * entry per criterion and instance, which every answer carries, or the
     * whole fulfilment ledger in booking order.
     */
    public static final String FULFILMENT_ARGUMENT = "fulfilment";
    public static final String FULFILMENT_LATEST = "latest";
    public static final String FULFILMENT_ALL = "all";

    /**
     * The option of {@code read} on an item for its cancelled references and
     * relations (REA-0011 D15), and its two values: a count of each kind,
     * which every answer carries, or the counts and every cancelled entry
     * under keys of their own.
     */
    public static final String CANCELLED_ARGUMENT = "cancelled";
    public static final String CANCELLED_COUNT = "count";
    public static final String CANCELLED_ALL = "all";

    /**
     * The argument of {@code create} that submits the draft in the same act
     * (REA-0011 D12): the REST surface's alone, a query parameter there, and
     * refused on the assistant surface, where creating and submitting are
     * always two acts (TAR-0002 B12).
     */
    public static final String SUBMIT_ARGUMENT = "submit";

    /** The arguments a transition of an item names its status and its reason under. */
    public static final String STATUS_ARGUMENT = "status";
    public static final String REASON_ARGUMENT = "reason";

    private SurfaceDeclaration() {
    }

    // ======================================================================
    // The shapes
    // ======================================================================

    /** The JSON type of an argument. */
    public enum ArgumentType {
        STRING("string"),
        INTEGER("integer"),
        BOOLEAN("boolean"),
        OBJECT("object"),
        ARRAY("array");

        private final String json;

        ArgumentType(String json) {
            this.json = json;
        }

        /** The JSON Schema name of the type. */
        public String json() {
            return json;
        }
    }

    /**
     * One value of a fixed set an argument takes, with the text that describes it.
     * Every value is taken on both surfaces (C4.7): the tool list projects the
     * declaration and declares no narrower set beside it.
     */
    public record Value(String name, Function<ValueDescriptions, String> description) {
    }

    /**
     * Where an argument travels in a call: at the top level of its arguments,
     * or as a member of {@code fields} (C5.4). Every argument of this service
     * stands at the top level; {@code fields} is declared as one object
     * argument and its members are named in its description.
     */
    public enum Placement {
        TOP
    }

    /**
     * One argument of a verb.
     *
     * @param defaultValue the value an optional argument takes when it is left
     *                     out or sent as null (DEC-0043 R17), as the caller
     *                     would write it; absent for a mandatory one and for an
     *                     optional one whose absence means "unset"
     * @param values       the fixed set the argument takes, empty where it is free
     * @param openInTools  whether the tool list leaves the argument open rather
     *                     than closing it with {@code values}: the views, so
     *                     that an unknown view is refused by the service in its
     *                     check order and not by the schema before it. An
     *                     argument the tool list closes is closed with every
     *                     declared value (C4.7)
     * @param minimum      the least number an integer argument takes, absent
     *                     where it has none (C5.4)
     * @param maximum      the greatest number an integer argument takes, absent
     *                     where it has none (C5.4)
     * @param pattern      the regular expression every value of the argument
     *                     matches, where its values are a set the declaration
     *                     names by a form rather than one by one: the sort of
     *                     a listing, open to every control field of an item
     *                     (REA-0019 D7); the tool list then carries the pattern
     *                     and no enumeration. Absent for every other argument
     */
    public record Argument(ArgumentName name, ArgumentType type, boolean required,
                           @Nullable String defaultValue, List<Value> values,
                           boolean openInTools, @Nullable Integer minimum,
                           @Nullable Integer maximum, @Nullable String pattern,
                           Function<ArgumentDescriptions, String> description) {

        /** Where the argument travels; the top level for every argument here. */
        public Placement placement() {
            return Placement.TOP;
        }

        /**
         * Whether the assistant surface carries the argument: the tool list
         * declares it and the MCP adapter takes it. One argument is the REST
         * surface's alone, {@link #SUBMIT_ARGUMENT}; the MCP adapter refuses it
         * as an argument the tool does not declare (TAR-0002 B12).
         */
        public boolean assistant() {
            return !REST_ONLY.contains(name.name());
        }
    }

    /** The arguments the REST surface alone carries. */
    private static final Set<String> REST_ONLY = Set.of(SUBMIT_ARGUMENT);

    /**
     * The closed set of effect classes, named exactly as the router's verb
     * catalogue names them, so that the router reads them without a mapping
     * (ADR-0039). Only the classes a worklist verb takes are listed; a class
     * outside the router's set is a load error there.
     */
    public enum EffectClass {
        ITEM_READ,
        ITEM_READ_CALL,
        COLLECTION_READ,
        CREATE,
        FIELD_WRITE,
        GRAPH_ADD_OR_REMOVE,
        ITEM_TRANSITION,
        COLLECTION_COMPOUND
    }

    /**
     * The shape of a verb's answer, named as the router names it, with the
     * members the answer carries at its top level as the records of
     * {@code adapter.payload} write them; a member in brackets is there only
     * where it applies.
     */
    public enum Answer {
        /**
         * One object: {@code address}, {@code fields}, {@code conflict_token}
         * where the object carries one, and {@code next}, the calls open to
         * the caller on the object in its state (C6.1).
         */
        OBJECT(List.of(ADDRESS_MEMBER, Field.FIELDS_ARGUMENT, "[" + TOKEN_MEMBER + "]",
            NEXT_MEMBER)),
        /** One object at 201, with {@code Location}. */
        OBJECT_CREATED(List.of(ADDRESS_MEMBER, Field.FIELDS_ARGUMENT, "[" + TOKEN_MEMBER + "]",
            NEXT_MEMBER)),
        /** A page of objects and {@code next_cursor} while more follow. */
        OBJECT_LISTING(List.of("objects", "[next_cursor]"));

        private final List<String> members;

        Answer(List<String> members) {
            this.members = members;
        }

        /** The members of the answer at its top level. */
        public List<String> members() {
            return members;
        }
    }

    /**
     * One verb: its name, the text that describes it, its effect class, the
     * shape of its answer, the reasons a refusal of it may name, and its
     * arguments in order.
     */
    public record Verb(VerbName name, Function<ToolDescriptions, String> description,
                       EffectClass effectClass, Answer answer, List<RefusalCode> reasons,
                       List<Argument> arguments) {

        /** The names of the arguments, in order. */
        public List<String> argumentNames() {
            return arguments.stream().map(a -> a.name().name()).toList();
        }

        /** The arguments the assistant surface carries, in order. */
        public List<Argument> assistantArguments() {
            return arguments.stream().filter(Argument::assistant).toList();
        }
    }

    // ======================================================================
    // The bounds a text may name
    // ======================================================================

    /** The largest page a query answers. */
    public static final Bound PAGE_SIZE_MAX = Bound.of(QuerySpec.MAX_PAGE_SIZE);

    /** The page a query answers when page_size is left out. */
    public static final Bound PAGE_SIZE_DEFAULT = Bound.of(QuerySpec.DEFAULT_PAGE_SIZE);

    /** The longest title of an object, in characters. */
    public static final Bound TITLE_MAX = Bound.of(200);

    // ======================================================================
    // The arguments, once each
    // ======================================================================

    private static final Map<String, ArgumentName> NAMES = new LinkedHashMap<>();

    private static ArgumentName name(String name) {
        return NAMES.computeIfAbsent(name, ArgumentName::of);
    }

    private static Argument required(String name, ArgumentType type,
                                     Function<ArgumentDescriptions, String> description) {
        return new Argument(name(name), type, true, null, List.of(), false, null, null, null,
            description);
    }

    private static Argument optional(String name, ArgumentType type, @Nullable String defaultValue,
                                     Function<ArgumentDescriptions, String> description) {
        return new Argument(name(name), type, false, defaultValue, List.of(), false, null, null,
            null, description);
    }

    /** An optional argument of a fixed set, closed in the tool list with every value. */
    private static Argument chosen(String name, String defaultValue, List<Value> values,
                                   Function<ArgumentDescriptions, String> description) {
        return new Argument(name(name), ArgumentType.STRING, false, defaultValue, values, false,
            null, null, null, description);
    }

    private static final Argument SCOPE =
        required("scope", ArgumentType.STRING, ArgumentDescriptions::scope);
    private static final Argument ADDRESS =
        required(ADDRESS_MEMBER, ArgumentType.STRING, ArgumentDescriptions::address);
    private static final Argument MEMBERSHIP =
        required(ADDRESS_MEMBER, ArgumentType.STRING, ArgumentDescriptions::addressMembership);
    private static final Argument TOKEN =
        required(TOKEN_MEMBER, ArgumentType.STRING, ArgumentDescriptions::conflictToken);
    private static final Argument FIELDS =
        required(Field.FIELDS_ARGUMENT, ArgumentType.OBJECT, d -> d.fields(TITLE_MAX));
    private static final Argument TO_ITEM =
        required("to_item", ArgumentType.STRING, ArgumentDescriptions::toItem);
    private static final Argument TYPE =
        required("type", ArgumentType.STRING, ArgumentDescriptions::type);
    private static final Argument ITEM_TYPE =
        required("type", ArgumentType.STRING, ArgumentDescriptions::itemType);
    private static final Argument TYPE_NAME =
        required("name", ArgumentType.STRING, ArgumentDescriptions::typeName);
    private static final Argument VERSION =
        new Argument(name("version"), ArgumentType.INTEGER, true, null, List.of(), false, 1,
            null, null, ArgumentDescriptions::schemaVersion);
    private static final Argument VERSION_FIELDS =
        required(Field.FIELDS_ARGUMENT, ArgumentType.OBJECT, ArgumentDescriptions::versionFields);
    /** A tag, by its token in the scope's vocabulary. */
    private static final Argument TAG =
        required("tag", ArgumentType.STRING, ArgumentDescriptions::tag);
    /** The address of the instance a booking reports for, checked for form only. */
    private static final Argument INSTANCE =
        required(BOOK_INSTANCE, ArgumentType.STRING, ArgumentDescriptions::instance);
    /** The entries of a booking, one per criterion. */
    private static final Argument ENTRIES =
        required(BOOK_ENTRIES, ArgumentType.ARRAY, ArgumentDescriptions::entries);
    /** The text of an addendum, mandatory and never blank. */
    private static final Argument TEXT =
        required(ADDENDUM_TEXT, ArgumentType.STRING, ArgumentDescriptions::text);
    /** The control field whose history {@code history} reads, by its name. */
    private static final Argument FIELD =
        required(ControlFieldService.HISTORY_FIELD, ArgumentType.STRING,
            ArgumentDescriptions::field);
    /** The size of a page of a query and of a history. */
    private static final Argument PAGE_SIZE =
        new Argument(name(QuerySpec.PAGE_SIZE_ARGUMENT), ArgumentType.INTEGER, false,
            String.valueOf(QuerySpec.DEFAULT_PAGE_SIZE), List.of(), false,
            QuerySpec.MIN_PAGE_SIZE, QuerySpec.MAX_PAGE_SIZE, null,
            d -> d.pageSize(PAGE_SIZE_MAX, PAGE_SIZE_DEFAULT));
    /** Where a page of a query and of a history continues. */
    private static final Argument AFTER =
        optional(QuerySpec.AFTER_ARGUMENT, ArgumentType.STRING, null,
            ArgumentDescriptions::after);
    /**
     * The values of the sort of a query, by their form: a key every view or a
     * planning axis declares, or a control field of an item (REA-0019 D7).
     */
    public static final String SORT_PATTERN = "^(" + SortKey.ID.wireName() + "|"
        + SortKey.CREATED_AT.wireName() + "|" + SortKey.RANK.wireName() + "|fields\\."
        + ControlField.NAME_FORM.pattern() + ")$";
    /** The sort of a query: its keys, and a control field of an item by its form. */
    private static final Argument SORT =
        new Argument(name(QuerySpec.SORT_ARGUMENT), ArgumentType.STRING, false,
            QuerySpec.DEFAULT_SORT.wireName(),
            List.of(new Value(SortKey.ID.wireName(), ValueDescriptions::sortId),
                new Value(SortKey.CREATED_AT.wireName(), ValueDescriptions::sortCreatedAt),
                new Value(SortKey.RANK.wireName(), ValueDescriptions::sortRank),
                new Value(PageCursor.FIELD_SORT + "<name>", ValueDescriptions::sortField)),
            false, null, null, SORT_PATTERN, ArgumentDescriptions::sort);
    /** How much of an item's fulfilment ledger a read answers. */
    private static final Argument FULFILMENT =
        chosen(FULFILMENT_ARGUMENT, FULFILMENT_LATEST,
            List.of(new Value(FULFILMENT_LATEST, ValueDescriptions::fulfilmentLatest),
                new Value(FULFILMENT_ALL, ValueDescriptions::fulfilmentAll)),
            ArgumentDescriptions::fulfilment);
    /** How much of an item's cancelled references and relations a read answers. */
    private static final Argument CANCELLED =
        chosen(CANCELLED_ARGUMENT, CANCELLED_COUNT,
            List.of(new Value(CANCELLED_COUNT, ValueDescriptions::cancelledCount),
                new Value(CANCELLED_ALL, ValueDescriptions::cancelledAll)),
            ArgumentDescriptions::cancelled);
    /** The key of a create (C10.4); a header on REST, an argument on MCP. */
    private static final Argument IDEMPOTENCY_KEY =
        optional("idempotency_key", ArgumentType.STRING, null,
            ArgumentDescriptions::idempotencyKey);
    /**
     * The submit of a create (REA-0011 D12): a query parameter on REST, and
     * carried by no tool, so that the assistant surface creates and submits
     * in two acts (TAR-0002 B12).
     */
    private static final Argument SUBMIT =
        optional(SUBMIT_ARGUMENT, ArgumentType.BOOLEAN, "false", ArgumentDescriptions::submit);
    /** The status a transition sets in the phase it enters, by name. */
    private static final Argument STATUS =
        optional(STATUS_ARGUMENT, ArgumentType.STRING, null, ArgumentDescriptions::status);
    /** Why an item in progress returns to the phase open: mandatory. */
    private static final Argument REASON_RETURN =
        required(REASON_ARGUMENT, ArgumentType.STRING, ArgumentDescriptions::reasonReturn);
    /** Why an item closes: mandatory where it leaves the phase in progress. */
    private static final Argument REASON_CLOSE =
        optional(REASON_ARGUMENT, ArgumentType.STRING, null, ArgumentDescriptions::reasonClose);
    /** Why an edge is cancelled: mandatory (REA-0011 D15). */
    private static final Argument REASON_UNRELATE =
        required(REASON_ARGUMENT, ArgumentType.STRING, ArgumentDescriptions::reasonUnrelate);

    /**
     * The view argument, with the views the verb acts on as its fixed values.
     * The four are the service's constants ({@link Selector#VIEWS}), not a
     * scope's vocabulary, so the declaration can name them.
     */
    private static Argument selector(Function<ArgumentDescriptions, String> description,
                                     String... views) {
        return new Argument(name("selector"), ArgumentType.STRING, true, null,
            java.util.Arrays.stream(views).map(SurfaceDeclaration::view).toList(), true, null,
            null, null, description);
    }

    private static Value view(String view) {
        Function<ValueDescriptions, String> description = switch (view) {
            case Selector.ITEM -> ValueDescriptions::viewItem;
            case Selector.ITERATION -> ValueDescriptions::viewIteration;
            case Selector.MILESTONE -> ValueDescriptions::viewMilestone;
            case Selector.WORKSTREAM -> ValueDescriptions::viewWorkstream;
            default -> throw new IllegalArgumentException("not one of the four views: " + view);
        };
        return new Value(view, description);
    }

    // ======================================================================
    // The reasons a refusal of a verb may name
    // ======================================================================

    /**
     * What any call can meet before its own work begins, the permission its
     * door declares among it.
     */
    private static final List<RefusalCode> COMMON = List.of(
        RefusalCode.ADDRESS_MALFORMED, RefusalCode.NOT_FOUND, RefusalCode.SESSION_NOT_BOUND,
        RefusalCode.SCOPE_KIND_UNSUPPORTED, RefusalCode.ARGUMENT_MISSING,
        RefusalCode.ARGUMENT_UNKNOWN, RefusalCode.ARGUMENT_INVALID,
        RefusalCode.PAYLOAD_MALFORMED, RefusalCode.UNEXPECTED_FAILURE,
        RefusalCode.ROLE_INSUFFICIENT);

    /**
     * What a writing call can add: the caller's read-only permissions, the
     * scope's state, the view.
     */
    private static final List<RefusalCode> WRITE = List.of(
        RefusalCode.SCOPE_LOCKED, RefusalCode.SCOPE_READ_ONLY,
        RefusalCode.SELECTOR_UNDECLARED, RefusalCode.SELECTOR_WITHDRAWN);

    /** What a write that presents a conflict token can add. */
    private static final List<RefusalCode> TOKENED = List.of(
        RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE, RefusalCode.ADDRESS_READ_ONLY);

    /** What a write of fields can add. */
    private static final List<RefusalCode> FIELD_WRITE = List.of(
        RefusalCode.SELECTOR_DECLARED_NOT_WRITTEN, RefusalCode.FIELD_RETRACTED,
        RefusalCode.FIELD_NOT_SETTABLE, RefusalCode.INVALID_VALUE, RefusalCode.VALUE_UNDECLARED,
        RefusalCode.WORKSTREAM_WITHDRAWN, RefusalCode.ITEM_WORKSTREAM_MISSING);

    /**
     * The four contract codes of a write of control fields (REA-0019 D7): a
     * write that names {@code fields.values}, a submit, whose first act checks
     * the workspace, and {@code define}, whose type check answers with them.
     */
    private static final List<RefusalCode> CONTRACT = List.of(
        RefusalCode.CONTRACT_FIELD_UNDECLARED, RefusalCode.CONTRACT_FIELD_MISSING,
        RefusalCode.CONTRACT_FIELD_MISTYPED, RefusalCode.CONTRACT_VALUE_UNENUMERATED);

    // ======================================================================
    // The verbs
    // ======================================================================

    private static final List<Verb> VERBS = List.of(
        verb("create", ToolDescriptions::create, EffectClass.CREATE, Answer.OBJECT_CREATED,
            reasons(WRITE, FIELD_WRITE, CONTRACT, codes(RefusalCode.CARDINALITY_EXCEEDED,
                RefusalCode.IDEMPOTENCY_KEY_REUSED, RefusalCode.TRANSITION_REFUSED)),
            SCOPE, selector(ArgumentDescriptions::selectorCreate, Selector.ITEM, Selector.ITERATION,
                Selector.MILESTONE), FIELDS, IDEMPOTENCY_KEY, SUBMIT),
        verb("read", ToolDescriptions::read, EffectClass.ITEM_READ, Answer.OBJECT,
            reasons(codes(RefusalCode.SELECTOR_UNDECLARED, RefusalCode.ITERATION_ABSENT)),
            ADDRESS, FULFILMENT, CANCELLED),
        // The history of a control field of an item (REA-0019 D7): a read at
        // the item under the read permission of the item, paged as a query is.
        verb("history", ToolDescriptions::history, EffectClass.ITEM_READ_CALL,
            Answer.OBJECT_LISTING,
            reasons(codes(RefusalCode.SELECTOR_UNDECLARED, RefusalCode.VERB_UNCARRIED,
                RefusalCode.PAGE_SIZE_REJECTED, RefusalCode.CURSOR_MALFORMED,
                RefusalCode.CURSOR_FOREIGN)),
            ADDRESS, FIELD, PAGE_SIZE, AFTER),
        verb("update", ToolDescriptions::update, EffectClass.FIELD_WRITE, Answer.OBJECT,
            reasons(WRITE, TOKENED, FIELD_WRITE, CONTRACT, codes(RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TOKEN, FIELDS),
        verb("query", ToolDescriptions::query, EffectClass.COLLECTION_READ, Answer.OBJECT_LISTING,
            reasons(codes(RefusalCode.SELECTOR_UNDECLARED, RefusalCode.SELECTOR_WITHDRAWN,
                RefusalCode.PREDICATE_UNKNOWN, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.PAGE_SIZE_REJECTED, RefusalCode.CURSOR_MALFORMED,
                RefusalCode.CURSOR_FOREIGN, RefusalCode.SORT_UNDECLARED)),
            SCOPE, selector(ArgumentDescriptions::selectorQuery, Selector.ITEM, Selector.ITERATION,
                Selector.MILESTONE, Selector.WORKSTREAM),
            optional(QueryFilter.FILTER_ARGUMENT, ArgumentType.OBJECT, null,
                ArgumentDescriptions::filter),
            PAGE_SIZE, AFTER, SORT,
            chosen(QuerySpec.DIRECTION_ARGUMENT, QuerySpec.DEFAULT_DIRECTION.wireName(),
                List.of(new Value(SortKey.Direction.ASC.wireName(), ValueDescriptions::directionAsc),
                    new Value(SortKey.Direction.DESC.wireName(),
                        ValueDescriptions::directionDesc)),
                ArgumentDescriptions::direction)),
        verb("close", ToolDescriptions::close, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED,
                RefusalCode.TRANSITION_REFUSED, RefusalCode.ITERATION_INCOMPLETE,
                RefusalCode.ITERATION_PRODUCED_MISSING, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.INVALID_VALUE)),
            ADDRESS, TOKEN,
            optional("produced", ArgumentType.STRING, null, ArgumentDescriptions::produced),
            REASON_CLOSE, STATUS),
        // The transitions of an item (REA-0011 D1): each presents the item's
        // conflict token, and each is refused by state where the item's phase
        // does not open it. The argument that submits on a REST create
        // carries the name of this transition, so the two share one constant.
        verb(SUBMIT_ARGUMENT, ToolDescriptions::submit, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, CONTRACT, codes(RefusalCode.VERB_UNCARRIED,
                RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TOKEN),
        verb("discard", ToolDescriptions::discard, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED,
                RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TOKEN),
        verb("start", ToolDescriptions::start, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED,
                RefusalCode.TRANSITION_REFUSED, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.INVALID_VALUE)),
            ADDRESS, TOKEN, STATUS),
        verb("return", ToolDescriptions::returnItem, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED,
                RefusalCode.TRANSITION_REFUSED, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.INVALID_VALUE)),
            ADDRESS, TOKEN, REASON_RETURN, STATUS),
        verb("advance", ToolDescriptions::advance, EffectClass.COLLECTION_COMPOUND, Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE,
                RefusalCode.VERB_UNCARRIED, RefusalCode.ITERATION_ABSENT,
                RefusalCode.SETTING_ABSENT)),
            SCOPE, selector(ArgumentDescriptions::selectorIteration, Selector.ITERATION),
            required(TOKEN_MEMBER, ArgumentType.STRING,
                ArgumentDescriptions::conflictTokenSetting)),
        verb("plan", ToolDescriptions::plan, EffectClass.GRAPH_ADD_OR_REMOVE, Answer.OBJECT_CREATED,
            reasons(WRITE, TOKENED, codes(RefusalCode.MEMBERSHIP_PRESENT,
                RefusalCode.TRANSITION_REFUSED, RefusalCode.ITEM_UNPLANNABLE,
                RefusalCode.CARDINALITY_EXCEEDED)),
            MEMBERSHIP, TOKEN),
        verb("unplan", ToolDescriptions::unplan, EffectClass.GRAPH_ADD_OR_REMOVE, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.TRANSITION_REFUSED)),
            MEMBERSHIP, TOKEN),
        verb("relate", ToolDescriptions::relate, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE,
                RefusalCode.VALUE_UNDECLARED, RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TOKEN, TO_ITEM, TYPE),
        // Cancels the edge (REA-0011 D15): open on a draft and an open item,
        // refused by state in progress, and the reason is mandatory.
        verb("unrelate", ToolDescriptions::unrelate, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, TOKENED, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE,
                RefusalCode.VALUE_UNDECLARED, RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TOKEN, TO_ITEM, TYPE, REASON_UNRELATE),
        // The item types and the versions of their schemas (REA-0019 D5, D7),
        // at the collection of the item view, under worklist.schema.manage.
        verb("type_declare", ToolDescriptions::typeDeclare, EffectClass.COLLECTION_COMPOUND,
            Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE)),
            SCOPE, TYPE_NAME),
        verb("define", ToolDescriptions::define, EffectClass.COLLECTION_COMPOUND, Answer.OBJECT,
            reasons(WRITE, CONTRACT, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE)),
            SCOPE, ITEM_TYPE, VERSION_FIELDS),
        verb("activate", ToolDescriptions::activate, EffectClass.COLLECTION_COMPOUND,
            Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.TRANSITION_REFUSED)),
            SCOPE, ITEM_TYPE, VERSION),
        verb("validate", ToolDescriptions::validate, EffectClass.COLLECTION_COMPOUND,
            Answer.OBJECT,
            reasons(codes(RefusalCode.SELECTOR_UNDECLARED, RefusalCode.SELECTOR_WITHDRAWN,
                RefusalCode.VERB_UNCARRIED)),
            SCOPE, selector(ArgumentDescriptions::selectorItem, Selector.ITEM)),
        // The tags. A write on an addressed object that presents no conflict
        // token, classed as an item transition; the assignment is a relation
        // and moves neither the item's timestamp nor its token. The answer is
        // the item, its tags included.
        verb("tag_attach", ToolDescriptions::tagAttach, EffectClass.ITEM_TRANSITION,
            Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.TAG_ITEM_ONLY, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.TAG_WITHDRAWN, RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TAG),
        verb("tag_detach", ToolDescriptions::tagDetach, EffectClass.ITEM_TRANSITION,
            Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.TAG_ITEM_ONLY, RefusalCode.VALUE_UNDECLARED,
                RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TAG),
        // The fulfilment ledger. A write on an addressed item that presents no
        // conflict token, as the tags: the ledger stands beside the item, and
        // a booking moves neither the item's timestamp nor its token. The
        // answer is the item, its ledger included.
        verb("book", ToolDescriptions::book, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE,
                RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, INSTANCE, ENTRIES),
        // The addenda (REA-0011 D1, D13). A write beside the item that
        // presents no conflict token, as the tags and the ledger: an addendum
        // moves neither the item's timestamp nor its token. Open on an item
        // that is open or in progress; the answer is the item, its addenda
        // included.
        verb("addendum", ToolDescriptions::addendum, EffectClass.ITEM_TRANSITION, Answer.OBJECT,
            reasons(WRITE, codes(RefusalCode.VERB_UNCARRIED, RefusalCode.INVALID_VALUE,
                RefusalCode.TRANSITION_REFUSED)),
            ADDRESS, TEXT));

    /**
     * The verbs of the worklist scheme this service refuses by name rather
     * than carries: a caller who names one is told it lies outside this
     * service, and that sentence names the verb.
     */
    private static final List<String> REFUSED_BY_NAME = List.of(
        "send", "append", "digest", "abandon", "block", "resume", "consume");

    /** The argument a protocol call names its tool under. */
    public static final String TOOL_ARGUMENT = "name";

    private static Verb verb(String name, Function<ToolDescriptions, String> description,
                             EffectClass effect, Answer answer, List<RefusalCode> reasons,
                             Argument... arguments) {
        return new Verb(VerbName.of(name), description, effect, answer, reasons,
            List.of(arguments));
    }

    /** The reasons every call can meet, followed by the groups given, each once. */
    @SafeVarargs
    private static List<RefusalCode> reasons(List<RefusalCode>... groups) {
        LinkedHashSet<RefusalCode> all = new LinkedHashSet<>(COMMON);
        for (List<RefusalCode> group : groups) {
            all.addAll(group);
        }
        return List.copyOf(all);
    }

    private static List<RefusalCode> codes(RefusalCode... codes) {
        return List.of(codes);
    }

    private static final Map<String, VerbName> VERB_NAMES = verbNames();
    private static final Map<String, ArgumentPath> PATHS = paths();

    private static Map<String, VerbName> verbNames() {
        Map<String, VerbName> names = new LinkedHashMap<>();
        VERBS.forEach(v -> names.put(v.name().toString(), v.name()));
        REFUSED_BY_NAME.forEach(n -> names.put(n, VerbName.of(n)));
        return Map.copyOf(names);
    }

    /**
     * Every path a refusal can concern: each declared argument, each member of
     * {@code fields} an object of this service carries, each filter a view
     * declares, and the tool argument of the protocol.
     */
    private static Map<String, ArgumentPath> paths() {
        Set<String> spelled = new LinkedHashSet<>(NAMES.keySet());
        spelled.add(TOOL_ARGUMENT);
        for (Field field : Field.values()) {
            spelled.add(field.path());
        }
        for (QueryFilter filter : QueryFilter.values()) {
            spelled.add(filter.offenderName());
        }
        Map<String, ArgumentPath> paths = new LinkedHashMap<>();
        spelled.forEach(p -> paths.put(p, ArgumentPath.of(p)));
        return Map.copyOf(paths);
    }

    // ======================================================================
    // Refusing a declaration that cannot be served
    // ======================================================================

    /**
     * Refuses a declaration that cannot be served, at start-up.
     *
     * <p>Each check is a way the surface would be broken in production without
     * anybody noticing until a caller hit it: a duplicate call name makes the
     * tool list ambiguous; a verb with no description is one an assistant with
     * no skill cannot use; a description over {@link #DESCRIPTION_BUDGET} is cut
     * by a caller that does not read it whole; and an argument with no
     * description leaves {@code ARGUMENT_MISSING} with nothing to say the value
     * is; an argument declared twice is one a caller can send once; and a
     * refusal a call names that the catalogue lacks is one the
     * declaration promises and cannot word. That every code of the catalogue
     * can be worded is {@link RefusalCatalogueGuard}'s. Before them, the
     * permissions the build checks without a call of its own are refused where
     * one is blank, of the core's catalogue or named twice ({@link
     * #requireOwnPermissions}), and the
     * additions of the build where they repeat a name ({@link
     * #requireDistinctAdditions}).
     *
     * <p>Takes the bundles, because the texts live there and not here: the
     * guard at start-up hands in the bundles the service serves, and the
     * additions of the build, which word the description of {@code fields} of
     * {@code define} ({@link #describe}).
     */
    public static void requireServable(ToolDescriptions tools, ArgumentDescriptions arguments,
                                       SchemaAdditions added) {
        requireOwnPermissions(added.permissions());
        requireDistinctAdditions(added);
        requireDistinctNames(VERBS.stream().map(SurfaceDeclaration::call).toList());
        for (Verb verb : VERBS) {
            String call = call(verb);
            String description = verb.description().apply(tools);
            requireDescribed(call, description);
            requireWithinBudget(call, description);
            requireDistinctArguments(call, verb.argumentNames());
            Map<String, @Nullable String> described = new LinkedHashMap<>();
            verb.arguments().forEach(a -> described.put(a.name().name(),
                describe(a, arguments, added)));
            requireDescribedArguments(call, described);
            requireCatalogued(call, verb.reasons().stream().map(RefusalCode::name).toList(),
                java.util.Arrays.stream(RefusalCode.values()).map(RefusalCode::name).toList());
        }
    }

    /**
     * Refuses a call that names a refusal the catalogue does not declare.
     *
     * <p>Takes the names, for the reason {@link #requireDistinctNames} does:
     * a code of this service is a constant of the catalogue's own enum, so the
     * real declaration cannot be made to name one outside it at runtime.
     */
    public static void requireCatalogued(String call, List<String> refusals,
                                         List<String> catalogue) {
        List<String> undeclared = refusals.stream().filter(r -> !catalogue.contains(r)).toList();
        if (!undeclared.isEmpty()) {
            throw new IllegalStateException(
                call + " names " + undeclared + " among its refusals, which the catalogue "
                    + "does not declare. A caller reads the reasons of the declaration to "
                    + "know what a refusal means; one it cannot find there means nothing.");
        }
    }

    /**
     * Refuses a permission a build checks without a call of its own
     * (REA-0019 D19) that cannot be declared, naming it: one that is blank,
     * one that names a permission of the core's catalogue ({@link
     * WorklistPermission#CATALOGUE}), which the core's own role mapping
     * grants, and one named before it.
     *
     * <p>Takes the names rather than the bean, so that each refusal can be
     * observed against a name that breaks it, without the service.
     */
    public static void requireOwnPermissions(List<String> permissions) {
        Set<String> seen = new LinkedHashSet<>();
        for (String permission : permissions) {
            if (permission.isBlank() || WorklistPermission.CATALOGUE.contains(permission)
                    || !seen.add(permission)) {
                throw new IllegalStateException("The build declares the permission '"
                    + permission + "'. A permission a build checks without a call of its own "
                    + "is one of its own, named once, never blank and never one of the core's "
                    + "catalogue (REA-0019 D19).");
            }
        }
    }

    /**
     * Refuses additions of a build that repeat a name (REA-0019 D18): an
     * added member named as one of the members the core reads from an entry
     * of {@code fields.schema} or as a member added before it, and an added
     * type named as a type of the community catalogue or as a type added
     * before it. Either would leave a caller with two meanings for one name,
     * and the form check with a member it reads and hands on at once.
     */
    public static void requireDistinctAdditions(SchemaAdditions added) {
        Set<String> members = new LinkedHashSet<>(SchemaDraft.ENTRY_MEMBERS);
        for (SchemaAdditions.Member member : added.members()) {
            if (!members.add(member.name())) {
                throw new IllegalStateException("the build adds the member '" + member.name()
                    + "' to an entry of fields.schema of define, which the core or an earlier "
                    + "addition declares already. A caller reads one member under one name.");
            }
        }
        Set<String> types = new LinkedHashSet<>(ControlField.COMMUNITY_TYPES);
        for (SchemaAdditions.FieldType type : added.types()) {
            if (!types.add(type.name())) {
                throw new IllegalStateException("the build adds the field type '" + type.name()
                    + "', which the community catalogue or an earlier addition carries "
                    + "already. A caller reads one type under one name.");
            }
        }
    }

    /**
     * The text an argument is described by, worded by the bundle given. That
     * of {@code fields} of {@code define} is generated: the core's text, then
     * the types the build adds and then the members, each in its order, a type
     * by its name and description, a member by its name, its JSON type,
     * whether it is required, and its description ({@link SchemaAdditions}).
     * With nothing added it is the core's text alone, and every other
     * argument's text is its own.
     */
    public static String describe(Argument argument, ArgumentDescriptions texts,
                                  SchemaAdditions added) {
        String own = argument.description().apply(texts);
        // By identity: the one argument the additions describe, and no other.
        return argument == VERSION_FIELDS ? withAdditions(own, texts, added) : own;
    }

    /** The core's text of {@code fields} of {@code define}, followed by the additions. */
    private static String withAdditions(String core, ArgumentDescriptions texts,
                                        SchemaAdditions added) {
        StringBuilder text = new StringBuilder(core);
        if (!added.types().isEmpty()) {
            text.append(' ').append(texts.versionFieldsAddedTypes());
            added.types().forEach(type -> text.append(' ').append(type.name()).append(": ")
                .append(type.description()));
        }
        if (!added.members().isEmpty()) {
            text.append(' ').append(texts.versionFieldsAddedMembers());
            added.members().forEach(member -> text.append(' ').append(member.name())
                .append(" (").append(member.type().json()).append(", ")
                .append(member.required() ? texts.versionFieldsRequired()
                    : texts.versionFieldsOptional())
                .append("): ").append(member.description()));
        }
        return text.toString();
    }

    /** The name a verb is called under on every surface: {@code worklist_<verb>}. */
    public static String call(Verb verb) {
        return toolName(verb.name());
    }

    /**
     * The name the assistant surface calls a verb by: the scheme and an
     * underscore before the verb (C4.2). The REST surface calls it by the
     * verb's name alone; which of the two a caller hears is the surface it
     * came through (C6.2).
     */
    public static String toolName(VerbName verb) {
        return DeclarationDocument.SCHEME + "_" + verb;
    }

    /**
     * Refuses two calls declared under one name.
     *
     * <p>Takes the names rather than the declaration: the real declaration is a
     * constant that cannot be made to carry a duplicate at runtime, so a check
     * that only ever saw it could never be observed refusing.
     */
    public static void requireDistinctNames(List<String> calls) {
        Set<String> seen = new LinkedHashSet<>();
        for (String call : calls) {
            if (!seen.add(call)) {
                throw new IllegalStateException(
                    "two calls are declared as '" + call + "'. A tool list is flat, so a "
                        + "duplicate name is a call one of whose declarations no caller can "
                        + "reach.");
            }
        }
    }

    /**
     * Refuses a call that declares one argument twice.
     *
     * <p>Takes the names in the order the call gives them, before anything
     * keys them: a map by name keeps one of the two and hides the other, and
     * the input schema of the tool, an object keyed by name, would do the
     * same to a caller.
     */
    public static void requireDistinctArguments(String call, List<String> arguments) {
        Set<String> seen = new LinkedHashSet<>();
        for (String argument : arguments) {
            if (!seen.add(argument)) {
                throw new IllegalStateException(
                    call + " declares '" + argument + "' twice. A call's arguments are keyed "
                        + "by name, so one of the two is an argument no caller can send.");
            }
        }
    }

    /** Refuses a call declared without a description; takes the text, as above. */
    public static void requireDescribed(String call, @Nullable String description) {
        if (description == null || description.isBlank()) {
            throw new IllegalStateException(
                call + " is declared without a description. The description is the only "
                    + "thing a caller with no skill has to go on.");
        }
    }

    /** Refuses a description over {@link #DESCRIPTION_BUDGET} characters; takes the text. */
    public static void requireWithinBudget(String call, String description) {
        if (description.length() > DESCRIPTION_BUDGET) {
            throw new IllegalStateException(
                call + "'s description has " + description.length() + " characters, over the "
                    + "budget of " + DESCRIPTION_BUDGET + ". What explains one argument stands "
                    + "at that argument.");
        }
    }

    /**
     * Refuses a call whose arguments cannot be explained to a caller: one with
     * no arguments, whose input schema would be an empty closed object, and one
     * with an argument without a description, which is the {@code what} of the
     * {@code ARGUMENT_MISSING} refusal.
     *
     * @param arguments the call's arguments by name, each with its description
     */
    public static void requireDescribedArguments(String call,
                                                 Map<String, @Nullable String> arguments) {
        if (arguments.isEmpty()) {
            throw new IllegalStateException(
                call + " is declared with no arguments. Its input schema would be an empty "
                    + "closed object, and the check that names an undeclared argument would "
                    + "have no declaration to name instead.");
        }
        arguments.forEach((argument, description) -> {
            if (description == null || description.isBlank()) {
                throw new IllegalStateException(
                    call + " declares '" + argument + "' without a description. The "
                        + "description is what an ARGUMENT_MISSING refusal says the value IS, "
                        + "and without it the refusal stops where the caller needed it to "
                        + "start.");
            }
        });
    }

    // ======================================================================
    // Reading the declaration
    // ======================================================================

    /** The carried verbs, in the order the tool list gives them. */
    public static List<Verb> verbs() {
        return VERBS;
    }

    /** The carried verb of this name. */
    public static Optional<Verb> verb(String name) {
        return VERBS.stream().filter(v -> v.name().toString().equals(name)).findFirst();
    }

    /** Whether a verb of this spelling is carried or refused by name. */
    public static boolean isNamed(String verb) {
        return VERB_NAMES.containsKey(verb);
    }

    /** The names of the carried verbs, as placeholders. */
    public static List<VerbName> carried() {
        return VERBS.stream().map(Verb::name).toList();
    }

    /** The declared argument name of this spelling. */
    static Optional<ArgumentName> argument(String name) {
        return Optional.ofNullable(NAMES.get(name));
    }

    /** The declared path of this spelling. */
    static Optional<ArgumentPath> path(String path) {
        ArgumentPath declared = PATHS.get(path);
        if (declared == null
                && ENTRY_PATHS.stream().anyMatch(form -> form.matcher(path).matches())) {
            declared = ArgumentPath.of(path);
        }
        return Optional.ofNullable(declared);
    }

    /**
     * The paths into the control fields of an item and into the version
     * {@code define} writes, which the declaration names by their form
     * (REA-0019 D7, REA-0026 D26): {@code fields.values.<field>}, the field
     * by the name its version declares; {@code fields.<field>} and {@code
     * filter.fields.<field>}, the field a listing sorts or filters by
     * (REA-0019 D9); {@code fields.schema[<i>]} and
     * {@code fields.enumerations[<i>]}, an entry by its position, with at most
     * one of the members of the core ({@code name}, {@code type}, {@code
     * enumeration}, {@code many}, {@code required} and {@code parent} for an
     * entry of the schema, {@code name} and {@code values} for an
     * enumeration). A member a build adds to an entry ({@link SchemaAdditions})
     * gets no path of its own: the form check hands it on unread, and a
     * refusal of it is a refusal of the definition, which names the entry
     * alone ({@link ai.kumbuka.worklist.domain.DefinitionRefusal}). A refusal
     * builds them from a declared name or a position alone, never from a
     * name the caller sent.
     */
    private static final List<java.util.regex.Pattern> ENTRY_PATHS = List.of(
            "fields\\.values\\.[a-z][a-z0-9_]{0,62}",
            "fields\\.[a-z][a-z0-9_]{0,62}",
            "filter\\.fields\\.[a-z][a-z0-9_]{0,62}",
            "fields\\.schema(\\[\\d+](\\.(name|type|enumeration|many|required|parent))?)?",
            "fields\\.enumerations(\\[\\d+](\\.(name|values))?)?")
        .stream()
        .map(java.util.regex.Pattern::compile)
        .toList();

    /** The declared verb name of this spelling, carried or refused by name. */
    static Optional<VerbName> verbName(String name) {
        return Optional.ofNullable(VERB_NAMES.get(name));
    }

    /**
     * The declared names among these spellings -- argument paths, and the verb
     * names a refusal of an unknown tool answers with -- in their order.
     *
     * <p>A spelling the declaration lacks is left out, because it can only be
     * something a call sent: the detail of a refusal is made of the platform's
     * vocabulary alone (DEC-0043 R18). That a spelling was left out is a
     * defect of the throw site and is reported by the caller of this method.
     */
    public static List<String> declaredNames(List<String> spellings) {
        return spellings.stream()
            .filter(s -> path(s).isPresent() || VERB_NAMES.containsKey(s))
            .toList();
    }

    /**
     * The declared paths among these spellings, as placeholders, in their order;
     * a spelling the declaration lacks is left out as in {@link #declaredNames}.
     */
    public static List<ArgumentPath> declaredPaths(List<String> spellings) {
        List<ArgumentPath> declared = new ArrayList<>();
        for (String spelling : spellings) {
            path(spelling).ifPresent(declared::add);
        }
        return List.copyOf(declared);
    }
}

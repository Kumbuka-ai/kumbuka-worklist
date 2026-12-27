/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build test of the three replaceable parts of the control field values
 * (REA-0026 D5, D26; REA-0027 D7; DEC-0060/C11; REA-0019 S3): the type check,
 * the additional store and the read filter, each replaced by a test double,
 * and each observed called where the service has to call it -- the type check
 * at an act and at {@code define}, the additional store at an act and at
 * {@code define}, the read filter at every control field value the service
 * answers (the read of an item, the history read of a field, a listing of
 * items, also one filtered by a control field) and at no {@code define}.
 *
 * <p>The doubles are alternatives without a priority, enabled by the profile
 * of this class, as an enterprise build enables its own parts by an
 * alternative with a priority; the type check double, {@link
 * ReplacedTypeCheck}, is enabled by the profile of {@link SchemaAdditionsIT}
 * as well. A test whose profile enables no alternative of these parts meets
 * the community defaults, which {@link CommunityDefaultsIT} holds; the
 * profiles of {@link RecordTreeIT} and {@link ReadFilterFactsIT} enable parts
 * of their own.
 *
 * <p>Runs against a real PostgreSQL under the runtime role, through the REST
 * surface and, for the read, the assistant surface. The acts are an intake
 * and an update of an item of the type {@code parts}, which declares the
 * optional number {@code amount} and the optional list of texts {@code tags}.
 * Every expectation is written here, and a refused or failed call is held to
 * write nothing by the rows of every table of the schema, counted before and
 * after it.
 */
@QuarkusTest
@TestProfile(ReplaceablePartsIT.ReplacedParts.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ReplaceablePartsIT {

    private static final String SLUG = "replaceable-parts";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf05");
    private static final String PARTS = "parts";
    private static final String AMOUNT = "amount";
    private static final String TAGS = "tags";
    private static final String AMOUNT_PATH = "fields.values.amount";

    /** The profile that enables the three doubles in place of the community defaults. */
    public static class ReplacedParts implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(ReplacedTypeCheck.class, ReplacedReadFilter.class,
                ReplacedAdditionalStorage.class);
        }
    }

    /** Whether the type is declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @Inject ReplacedTypeCheck typeCheck;
    @Inject ReplacedReadFilter readFilter;
    @Inject ReplacedAdditionalStorage storage;

    @Inject ControlFieldTypeCheck injectedTypeCheck;
    @Inject ControlFieldReadFilter injectedReadFilter;
    @Inject ControlFieldAdditionalStorage injectedStorage;

    @BeforeEach
    void aScopeWithTheTypeInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        typeCheck.reset();
        readFilter.reset();
        storage.reset();
        if (!inForce) {
            ControlFields.inForce(SLUG, PARTS, parts());
            inForce = true;
        }
        typeCheck.reset();
        readFilter.reset();
        storage.reset();
    }

    @Test
    void under_the_profile_each_part_injected_is_its_double() {
        assertThat(List.of(ClientProxy.unwrap(injectedTypeCheck).getClass(),
                ClientProxy.unwrap(injectedReadFilter).getClass(),
                ClientProxy.unwrap(injectedStorage).getClass()))
            .as("RED STATE, observed: the check CommunityDefaultsIT makes of the injected "
                + "parts finds the three doubles here, where the profile enables them, and not "
                + "the community defaults")
            .containsExactly(ReplacedTypeCheck.class, ReplacedReadFilter.class,
                ReplacedAdditionalStorage.class);
    }

    // -----------------------------------------------------------------------
    // The type check
    // -----------------------------------------------------------------------

    @Test
    void the_type_check_is_asked_once_by_each_act_with_its_values_and_once_by_define() {
        readFilter.answerAsHeld();
        Response item = intake(values(AMOUNT, 3, TAGS, List.of("a", "b")));
        assertThat(typeCheck.calls()).as("the intake asked once, with its values")
            .containsExactly(values(AMOUNT, 3, TAGS, List.of("a", "b")));

        typeCheck.reset();
        updated(item, values(AMOUNT, 5, TAGS, List.of("c")));
        assertThat(typeCheck.calls()).as("the update asked once, with its values")
            .containsExactly(values(AMOUNT, 5, TAGS, List.of("c")));

        typeCheck.reset();
        defined(PARTS, parts());
        assertThat(typeCheck.calls()).as("define asks nothing about the values of an act")
            .isEmpty();
        assertThat(typeCheck.definitionCalls()).as("define asked once, with the version sent")
            .singleElement()
            .extracting(sent -> sent.schema().stream().map(SchemaDraft.Entry::name).toList())
            .isEqualTo(List.of(AMOUNT, TAGS));
    }

    @Test
    void a_refusal_the_type_check_answers_refuses_the_act_or_define_and_writes_nothing() {
        readFilter.answerAsHeld();
        Response item = intake(values(AMOUNT, 1));
        storage.reset();
        Map<String, Long> before = StoreRows.counts();

        typeCheck.arm(new FieldRefusal(FieldRefusal.Code.CONTRACT_FIELD_MISTYPED, AMOUNT));
        assertRefused(given().contentType(ContentType.JSON)
                .body(Map.of("title", "an intake", "type", PARTS, "values", values(AMOUNT, 3)))
                .post(collection() + "?submit=true"),
            "CONTRACT_FIELD_MISTYPED", AMOUNT_PATH);
        assertRefused(update(item, values(AMOUNT, 5)), "CONTRACT_FIELD_MISTYPED", AMOUNT_PATH);
        typeCheck.armDefinition(new DefinitionRefusal(
            FieldRefusal.Code.CONTRACT_FIELD_MISTYPED, 1));
        assertRefused(ControlFields.define(SLUG, PARTS, parts()), "CONTRACT_FIELD_MISTYPED",
            "fields.schema[1]");
        assertThat(StoreRows.counts()).as("neither refused act nor the refused define wrote "
            + "anything").isEqualTo(before);
        assertThat(storage.calls()).as("and the additional store was not called for an act")
            .isEmpty();
        assertThat(storage.definitionCalls()).as("nor for a version").isEmpty();

        typeCheck.arm(null);
        typeCheck.armDefinition(null);
        updated(item, values(AMOUNT, 5));
        defined(PARTS, parts());
        assertThat(storage.calls()).extracting(ReplacedAdditionalStorage.Call::kind)
            .as("RED STATE, observed: the same values are admitted by the community default, "
                + "so it was the double alone that refused them")
            .containsExactly("update");
        assertThat(storage.definitionCalls()).hasSize(1);
    }

    // -----------------------------------------------------------------------
    // The additional store
    // -----------------------------------------------------------------------

    @Test
    void the_additional_store_is_called_once_per_act_and_per_define_in_its_transaction() {
        readFilter.answerAsHeld();
        Response item = intake(values(AMOUNT, 3, TAGS, List.of("a", "b")));
        updated(item, values(AMOUNT, 5, TAGS, List.of("c")));

        assertThat(storage.calls())
            .as("one call for the intake and one for the update, each with the act's checked "
                + "values and after the core wrote its value and its list under the act")
            .extracting(call -> List.of(call.kind(), call.fields(), call.coreRows()))
            .containsExactly(List.of("intake", List.of(AMOUNT, TAGS), 2L),
                List.of("update", List.of(AMOUNT, TAGS), 2L));
        assertThat(storage.calls()).extracting(ReplacedAdditionalStorage.Call::transaction)
            .as("each within a transaction").doesNotContain(ReplacedAdditionalStorage.NONE);

        int number = defined(PARTS, parts());
        assertThat(storage.definitionCalls())
            .as("one call for define, with the version written and its fields as written and "
                + "as sent")
            .singleElement()
            .satisfies(call -> {
                assertThat(call.number()).isEqualTo(number);
                assertThat(call.fields()).containsExactly(AMOUNT, TAGS);
                assertThat(call.sent()).containsExactly(AMOUNT, TAGS);
                assertThat(call.transaction()).as("within the transaction of define")
                    .isNotEqualTo(ReplacedAdditionalStorage.NONE);
            });
    }

    @Test
    void a_failure_of_the_additional_store_rolls_the_act_and_define_back() {
        readFilter.answerAsHeld();
        Response item = intake(values(AMOUNT, 1));
        storage.reset();
        Map<String, Long> before = StoreRows.counts();

        storage.arm(true);
        Response intake = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", PARTS, "values", values(AMOUNT, 3)))
            .post(collection() + "?submit=true");
        assertThat(intake.statusCode()).as("the intake fails with the store: %s",
            intake.asString()).isEqualTo(500);
        Response update = update(item, values(AMOUNT, 5));
        assertThat(update.statusCode()).as("the update fails with the store: %s",
            update.asString()).isEqualTo(500);
        Response define = ControlFields.define(SLUG, PARTS, parts());
        assertThat(define.statusCode()).as("define fails with the store: %s", define.asString())
            .isEqualTo(500);
        assertThat(storage.calls()).as("called for each act").hasSize(2);
        assertThat(storage.definitionCalls()).as("and for define").hasSize(1);
        assertThat(StoreRows.counts()).as("no item, no act, no value and no version stays "
            + "written").isEqualTo(before);

        storage.arm(false);
        updated(item, values(AMOUNT, 5));
        assertThat(StoreRows.counts())
            .as("RED STATE, observed: the same update writes its rows where the store takes it")
            .isNotEqualTo(before);
    }

    // -----------------------------------------------------------------------
    // The read filter
    // -----------------------------------------------------------------------

    @Test
    void the_read_filter_is_asked_for_every_value_the_read_of_an_item_answers() {
        Response item = intake(values(AMOUNT, 3, TAGS, List.of("a", "b")));
        readFilter.reset();

        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);

        assertThat(readFilter.calls())
            .as("one call per value answered: the single value, then the whole list, each with "
                + "its field and the caller")
            .extracting(call -> List.of(call.field(), call.type(), call.many(), call.caller()))
            .containsExactly(List.of(AMOUNT, "number", false, SurfaceFixture.MEMBER),
                List.of(TAGS, "text", true, SurfaceFixture.MEMBER));
        assertThat(readFilter.calls().get(0).value()).as("the value as it would be answered")
            .isEqualTo(new BigDecimal("3"));
        assertThat(readFilter.calls().get(1).value()).isEqualTo(List.of("a", "b"));
        assertThat(read.jsonPath().getMap("fields.values"))
            .as("RED STATE, observed: the value the double replaced stands replaced in the "
                + "answer, the one it passed stands as stored")
            .isEqualTo(values(AMOUNT, ReplacedReadFilter.REPLACED, TAGS, List.of("a", "b")));

        readFilter.reset();
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_read",
            Map.of("address", item.jsonPath().getString("address"))));
        assertThat(readFilter.calls()).as("the read over MCP asks it the same").hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> fields = (Map<String, Object>) overMcp.get("fields");
        assertThat(fields.get("values")).isEqualTo(values(AMOUNT, ReplacedReadFilter.REPLACED,
            TAGS, List.of("a", "b")));
    }

    @Test
    void the_read_filter_is_asked_for_every_value_a_listing_answers() {
        intake(values(AMOUNT, 7, TAGS, List.of("x")));
        intake(values(AMOUNT, 8));
        readFilter.reset();

        Response listed = given().get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);

        List<Map<String, Object>> answered = listed.jsonPath().getList("objects.fields.values");
        long values = answered.stream().mapToLong(Map::size).sum();
        assertThat(values).as("the listing answers values").isGreaterThanOrEqualTo(3);
        assertThat(readFilter.calls()).as("one call per value the listing answers")
            .hasSize((int) values);
        assertThat(answered).as("every amount the listing answers is the double's answer")
            .allSatisfy(each -> {
                if (each.containsKey(AMOUNT)) {
                    assertThat(each.get(AMOUNT)).isEqualTo(ReplacedReadFilter.REPLACED);
                }
            });
    }

    @Test
    void the_read_filter_is_asked_for_every_value_the_history_read_answers() {
        readFilter.answerAsHeld();
        Response item = intake(values(AMOUNT, 3, TAGS, List.of("a", "b")));
        updated(item, values(AMOUNT, 5));
        readFilter.reset();

        Response history = given().queryParam("field", AMOUNT).get(path(item) + ":history");
        assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
        assertThat(readFilter.calls())
            .as("one call per value the history answers, each with its field and the caller")
            .extracting(call -> List.of(call.field(), call.type(), call.many(), call.caller(),
                call.value()))
            .containsExactly(
                List.of(AMOUNT, "number", false, SurfaceFixture.MEMBER, new BigDecimal("3")),
                List.of(AMOUNT, "number", false, SurfaceFixture.MEMBER, new BigDecimal("5")));
        assertThat(history.jsonPath().getList("objects.value"))
            .as("RED STATE, observed: every value the double replaced stands replaced")
            .containsExactly(ReplacedReadFilter.REPLACED, ReplacedReadFilter.REPLACED);

        readFilter.reset();
        Response list = given().queryParam("field", TAGS).get(path(item) + ":history");
        assertThat(list.statusCode()).as(list.asString()).isEqualTo(200);
        assertThat(readFilter.calls()).as("a list is asked about whole, once per act")
            .extracting(call -> List.of(call.field(), call.many(), call.value()))
            .containsExactly(List.of(TAGS, true, List.of("a", "b")));

        readFilter.reset();
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_history",
            Map.of("address", item.jsonPath().getString("address"), "field", AMOUNT)));
        assertThat(readFilter.calls()).as("the history over MCP asks it the same").hasSize(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) overMcp.get("objects");
        assertThat(entries).extracting(entry -> entry.get("value"))
            .containsExactly(ReplacedReadFilter.REPLACED, ReplacedReadFilter.REPLACED);
    }

    @Test
    void the_read_filter_is_asked_for_every_value_a_listing_filtered_by_a_field_answers() {
        intake(values(AMOUNT, 41, TAGS, List.of("filtered")));
        intake(values(AMOUNT, 42));
        readFilter.reset();

        Response listed = given().queryParam("filter.fields." + TAGS, "filtered")
            .get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);

        List<Map<String, Object>> answered = listed.jsonPath().getList("objects.fields.values");
        assertThat(answered).as("the one item whose list holds the value").hasSize(1);
        assertThat(readFilter.calls()).as("one call per value the filtered listing answers")
            .extracting(ReplacedReadFilter.Call::field)
            .containsExactly(AMOUNT, TAGS);
        assertThat(answered.get(0)).isEqualTo(values(AMOUNT, ReplacedReadFilter.REPLACED,
            TAGS, List.of("filtered")));
    }

    @Test
    void the_read_filter_is_asked_nothing_by_define() {
        intake(values(AMOUNT, 4));
        readFilter.reset();
        defined(PARTS, parts());
        assertThat(readFilter.calls()).as("define answers a version and no value: the filter "
            + "is not asked, though the type has an item with a value").isEmpty();
    }

    // -----------------------------------------------------------------------

    /** The version of the type {@code parts}: the optional number and the optional texts. */
    private static Map<String, Object> parts() {
        return Map.of("schema", List.of(
                ControlFields.field(AMOUNT, "number", false, false, null),
                ControlFields.field(TAGS, "text", true, false, null)),
            "enumerations", List.of());
    }

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    private static Response intake(Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", PARTS, "values", values))
            .post(collection() + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    private static Response update(Response item, Map<String, Object> values) {
        return given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + item.jsonPath().getString("conflict_token") + "\"")
            .body(Map.of("values", values))
            .patch(path(item));
    }

    private static Response updated(Response item, Map<String, Object> values) {
        Response updated = update(item, values);
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
        return updated;
    }

    /** {@code define} carried out: the number of the version it wrote. */
    private static int defined(String type, Map<String, Object> version) {
        Response defined = ControlFields.define(SLUG, type, version);
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        return defined.jsonPath().getInt("fields.version");
    }

    private static void assertRefused(Response refused, String reason, String path) {
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo(reason);
        assertThat(refused.jsonPath().getList("data.offenders", String.class))
            .as("the path the double named").containsExactly(path);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }
}

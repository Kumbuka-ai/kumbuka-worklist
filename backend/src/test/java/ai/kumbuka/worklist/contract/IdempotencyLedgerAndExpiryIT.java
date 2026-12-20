/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.platform.PlatformFixture;
import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.surface.Submitted;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What this service holds about the idempotency key of {@code create} (C10.4)
 * beyond what the conformance kit measures on the wire.
 *
 * <p>The kit (wire.IdempotencyProbe, catalogue 0.1.7): a repeat with the same
 * key and arguments answers the first result, as the object stands now; one
 * key on REST and MCP; other arguments under a spent key are refused
 * {@code IDEMPOTENCY_KEY_REUSED} 409 with nothing under {@code data} beyond
 * {@code attempted}; another caller's key of the same spelling is another
 * key; a key of 256 characters is {@code ARGUMENT_INVALID}. Its second case,
 * a repeat after a removal, does not run here: the fixture names no removal.
 *
 * <p>This service:
 *
 * <ul>
 *   <li>A repeat answers the first object with the same {@code Location}, and
 *       neither the repeat nor a refused call lays down an object or a row of
 *       the ledger.</li>
 *   <li>A blank key and a key that is no text are {@code ARGUMENT_INVALID},
 *       naming {@code idempotency_key} under {@code offenders}, and write
 *       nothing.</li>
 *   <li>A repeat that spells an absent field as {@code null} is the same call.</li>
 *   <li>A repeat in another view of the scope is refused with
 *       {@code IDEMPOTENCY_KEY_REUSED} and creates nothing.</li>
 *   <li>A repeat after the object it produced is gone is refused the same way;
 *       the object is not made again. The kit's case for it needs a removal,
 *       which this service does not carry: the object is removed here by the
 *       database's superuser, and by {@code discard} of a draft.</li>
 *   <li>A REST create that submits in the same act ({@code ?submit=true}) is
 *       another call than one that does not: under one key the second is
 *       refused.</li>
 *   <li>After 24 hours the key speaks for nothing, and the call creates.</li>
 *   <li>The ledger holds a digest and a number and nothing the caller wrote.</li>
 *   <li>A row written before the ledger recorded the caller answers every
 *       caller until it expires, and is then written over; two callers under
 *       one key each get their own object.</li>
 *   <li>Where a key holds both a row without a caller and a row of the caller,
 *       the caller's own row answers the caller and the row without a caller
 *       answers every other caller; once both have expired, the caller's row
 *       alone is written over.</li>
 * </ul>
 *
 * <p>RED STATE, observed 2026-10-29 with the repeat path made to create anew
 * where the object is gone ({@code IdempotencyService.firstAnswer} answering
 * empty in place of the refusal):
 * {@link #a_repeat_after_the_object_is_gone_is_refused_and_creates_nothing}
 * turned red, the repeat over MCP answering as a success, with no
 * {@code isError}, where it is refused; with the refusal back it is green.
 * With the fields map dropping {@code null} at the top only, as at
 * {@code 0fb4862}, {@link #a_repeat_that_spells_an_absent_field_as_null_is_the_same_call}
 * turned red: the repeat was refused as {@code IDEMPOTENCY_KEY_REUSED}, its
 * digest reading the null label as another value.
 *
 * <p>RED STATE, observed in CI (run 50583171148, at {@code 6038fa7}, whose
 * service is that of {@code 224d82a}):
 * {@link #a_row_written_without_a_caller_answers_a_repeat_with_the_first_object}
 * turned red, the repeat under the key of a row without a caller answering a
 * second object ({@code item/6} where {@code item/5} is due), the ledger
 * being read by the caller's digest alone.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class IdempotencyLedgerAndExpiryIT {

    private static final String SCOPE = "idempotency-probe";
    private static final UUID SCOPE_ID = UUID.fromString("1d3e5f70-2a4c-4e6a-8b0d-9c1e2f3a4b5c");
    private static final String KEY_HEADER = "Idempotency-Key";

    private static boolean staged;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    @BeforeEach
    void stageOnce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        if (!staged) {
            SurfaceFixture.publishScope(SCOPE, SCOPE_ID, "project", false);
            selectors.open(SCOPE_ID, Selector.ITEM);
            selectors.open(SCOPE_ID, Selector.ITERATION);
            vocabulary.declareStatus(SCOPE_ID, "open", 1, true, false, false, false);
            workstreams.requireDefault(SCOPE_ID);
            staged = true;
        }
    }

    @Test
    void a_repeat_answers_the_first_object_at_its_location_and_lays_nothing_down() {
        Map<String, Object> fields = Map.of("title", "made once", "status", "open");
        long before = items();

        String key = key();
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        Map<String, Object> again = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(again.get("address")).isEqualTo(first.get("address"));
        Response other = mcpCreate(Selector.ITEM,
            Map.of("title", "other arguments", "status", "open"), key);
        assertThat(Mcp.reason(other)).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        String restKey = key();
        Response restFirst = restCreate(fields, restKey);
        Response restAgain = restCreate(fields, restKey);
        assertThat(restFirst.statusCode()).isEqualTo(201);
        assertThat(restAgain.statusCode()).as("the first result, again: %s", restAgain.asString())
            .isEqualTo(201);
        assertThat(restAgain.header("Location")).as("at the first object's location")
            .isNotBlank().isEqualTo(restFirst.header("Location"));

        assertThat(items()).as("two keys, two objects, five calls").isEqualTo(before + 2);
        assertThat(ledgerRows(key)).as("one row for the key, whatever followed").isEqualTo(1);
        assertThat(ledgerRows(restKey)).isEqualTo(1);
    }

    @Test
    void a_key_out_of_form_is_refused_naming_it_and_writes_nothing() {
        Map<String, Object> fields = Map.of("title", "out of form", "status", "open");
        long before = items();

        Map<String, Object> arguments = createArguments(Selector.ITEM, fields);
        arguments.put("idempotency_key", 7);
        Map<String, Object> named = Map.of("attempted", "worklist_create",
            "offenders", List.of("idempotency_key"));
        assertThat(Mcp.refusal(mcpCreate(Selector.ITEM, fields, " ")))
            .as("a blank key").containsEntry("reason", "ARGUMENT_INVALID")
            .containsEntry("data", named);
        assertThat(Mcp.refusal(Mcp.call("worklist_create", arguments)))
            .as("a key that is a number, not a text").containsEntry("reason", "ARGUMENT_INVALID")
            .containsEntry("data", named);
        assertThat(items()).as("nothing was carried out").isEqualTo(before);
        assertThat(ledgerRows(" ")).isZero();
    }

    @Test
    void a_repeat_that_spells_an_absent_field_as_null_is_the_same_call() {
        String key = key();
        Map<String, Object> plain = Map.of("title", "null is absent", "status", "open",
            "references", List.of(Map.of("target", "https://example.org/a")));
        Map<String, Object> labelNull = new HashMap<>(Map.of("target", "https://example.org/a"));
        labelNull.put("label", null);
        Map<String, Object> nulled = new HashMap<>(plain);
        nulled.put("description", null);
        nulled.put("references", List.of(labelNull));

        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, plain, key));
        Map<String, Object> again = Mcp.answer(mcpCreate(Selector.ITEM, nulled, key));
        assertThat(again.get("address")).isEqualTo(first.get("address"));
    }

    @Test
    void a_repeat_in_another_view_is_refused_and_creates_nothing() {
        String key = key();
        Mcp.answer(mcpCreate(Selector.ITEM, Map.of("title", "first", "status", "open"), key));
        long before = items();

        Response otherView = mcpCreate(Selector.ITERATION,
            Map.of("title", "an iteration", "motto", "m", "description", "d"), key);

        assertThat(Mcp.reason(otherView)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(items()).as("nothing was carried out").isEqualTo(before);
    }

    @Test
    void a_repeat_after_the_object_is_gone_is_refused_and_creates_nothing() {
        String key = key();
        Map<String, Object> fields = Map.of("title", "to be removed", "status", "open");
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        String id = String.valueOf(fieldsOf(first).get("id"));
        PlatformFixture.run("DELETE FROM worklist.item WHERE id = '" + id + "'");
        long before = items();

        Response again = mcpCreate(Selector.ITEM, fields, key);
        assertThat(Mcp.refusal(again).get("reason"))
            .as("an object that is gone is not made again: %s", again.asString())
            .isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(items()).isEqualTo(before);
    }

    @Test
    void a_repeat_after_the_draft_was_discarded_is_refused_and_creates_nothing() {
        String key = key();
        Map<String, Object> fields = Map.of("title", "to be discarded", "status", "open");
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        Mcp.answer(Mcp.call("worklist_discard", Map.of("address", first.get("address"),
            "conflict_token", first.get("conflict_token"))));
        long before = items();

        Response again = mcpCreate(Selector.ITEM, fields, key);
        assertThat(Mcp.refusal(again).get("reason"))
            .as("a discarded draft is not made again: %s", again.asString())
            .isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(items()).isEqualTo(before);
    }

    @Test
    void a_rest_repeat_that_submits_where_the_first_did_not_is_another_call() {
        String key = key();
        Map<String, Object> fields = Map.of("title", "a draft first", "status", "open");
        Response first = restCreate(fields, key);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.jsonPath().getString("fields.phase")).isEqualTo("draft");
        long before = items();

        Response submitting = given().contentType(ContentType.JSON).header(KEY_HEADER, key)
            .body(fields).post(Submitted.restCreate("/api/" + SCOPE + "/" + Selector.ITEM));
        assertThat(submitting.statusCode()).as(submitting.asString()).isEqualTo(409);
        assertThat(submitting.jsonPath().getString("reason")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(items()).as("nothing was carried out").isEqualTo(before);
    }

    @Test
    void after_twenty_four_hours_the_key_speaks_for_nothing_and_the_call_creates() {
        String key = key();
        Map<String, Object> fields = Map.of("title", "an old key", "status", "open");
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        PlatformFixture.run("UPDATE worklist.idempotency_key "
            + "SET first_seen_at = now() - interval '24 hours 1 second' "
            + "WHERE idempotency_key = '" + key + "'");

        Map<String, Object> later = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(later.get("address")).as("a new object").isNotEqualTo(first.get("address"));
        Map<String, Object> repeat = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(repeat.get("address")).as("and the key now speaks for it")
            .isEqualTo(later.get("address"));
    }

    @Test
    void the_ledger_holds_a_digest_and_a_number_and_nothing_the_caller_wrote() {
        String key = key();
        String title = "a title the ledger never holds " + UUID.randomUUID();
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM,
            Map.of("title", title, "status", "open"), key));

        List<Map<String, Object>> rows = select("SELECT * FROM worklist.idempotency_key "
            + "WHERE idempotency_key = '" + key + "'");
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("argument_digest")).asString().startsWith("sha256:");
        assertThat(row.get("produced_view")).isEqualTo(Selector.ITEM);
        assertThat(((Number) row.get("produced_number")).longValue())
            .as("the object by its number, as every reference between rows (ADR-0042)")
            .isEqualTo(((Number) fieldsOf(first).get("number")).longValue());
        assertThat(row.values()).as("no column carries the title")
            .noneMatch(value -> String.valueOf(value).contains(title));
        assertThat(row).as("and none names the caller")
            .doesNotContainKeys("caller_subject", "subject", "actor");
    }

    @Test
    void a_row_written_without_a_caller_answers_a_repeat_with_the_first_object() {
        Map<String, Object> fields = Map.of("title", "spent before the caller was recorded",
            "status", "open");
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        String key = key();
        spendWithoutCaller(first, key, "0 seconds");
        long before = items();

        Map<String, Object> again = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(again.get("address"))
            .as("a row of V25 speaks for its key to every caller until it expires")
            .isEqualTo(first.get("address"));
        assertThat(items()).as("no second object").isEqualTo(before);
    }

    @Test
    void a_row_written_without_a_caller_refuses_a_repeat_with_other_arguments() {
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM,
            Map.of("title", "spent before the caller was recorded", "status", "open"), key()));
        String key = key();
        spendWithoutCaller(first, key, "0 seconds");
        long before = items();

        Response other = mcpCreate(Selector.ITEM,
            Map.of("title", "other arguments under the same key", "status", "open"), key);
        assertThat(Mcp.reason(other)).as(other.asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(items()).as("nothing was carried out").isEqualTo(before);
    }

    @Test
    void an_expired_row_without_a_caller_is_written_over_and_becomes_the_callers() {
        Map<String, Object> fields = Map.of("title", "spent long before", "status", "open");
        Map<String, Object> first = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        String key = key();
        spendWithoutCaller(first, key, "24 hours 1 second");

        Map<String, Object> later = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(later.get("address")).as("a new object").isNotEqualTo(first.get("address"));
        List<Map<String, Object>> rows = select("SELECT caller_digest, produced_number "
            + "FROM worklist.idempotency_key WHERE idempotency_key = '" + key + "'");
        assertThat(rows).as("the row is written over, not joined by a second").hasSize(1);
        assertThat(rows.get(0).get("caller_digest")).as("and is the caller's now").isNotNull();
        assertThat(((Number) rows.get(0).get("produced_number")).longValue())
            .isEqualTo(((Number) fieldsOf(later).get("number")).longValue());
    }

    @Test
    void two_callers_under_one_key_each_get_their_own_object() {
        SurfaceFixture.registerMutedMember();
        String key = key();
        Map<String, Object> fields = Map.of("title", "one key, two callers", "status", "open");
        Map<String, Object> mine = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        long before = items();

        SurfaceFixture.as(identity, SurfaceFixture.MUTED_MEMBER, SurfaceFixture.OWNER);
        Response theirs = mcpCreate(Selector.ITEM, fields, key);
        Map<String, Object> answer = Mcp.answer(theirs);
        assertThat(answer.get("address")).as("a key belongs to the caller that sent it: %s",
            theirs.asString()).isNotEqualTo(mine.get("address"));
        assertThat(items()).as("the second caller's own object").isEqualTo(before + 1);
        assertThat(Mcp.answer(mcpCreate(Selector.ITEM, fields, key)).get("address"))
            .as("and the key now speaks for it to that caller").isEqualTo(answer.get("address"));

        SurfaceFixture.asMember(identity);
        assertThat(Mcp.answer(mcpCreate(Selector.ITEM, fields, key)).get("address"))
            .as("and still for the first object to the first caller")
            .isEqualTo(mine.get("address"));
    }

    @Test
    void with_both_rows_standing_the_callers_own_row_answers_its_repeat_and_neither_changes() {
        Map<String, Object> fields = Map.of("title", "one key, two rows, the caller's",
            "status", "open");
        Map<String, Object> unclaimed = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        Map<String, Object> callers = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        String key = key();
        List<Map<String, Object>> laidDown = spendTwice(unclaimed, callers, key, "0 seconds");
        long before = items();

        Map<String, Object> again = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(again.get("address")).as("the caller's own row answers, not the one "
            + "without a caller").isEqualTo(callers.get("address"))
            .isNotEqualTo(unclaimed.get("address"));
        assertThat(items()).as("no further object").isEqualTo(before);
        assertThat(ledger(key)).as("both rows unchanged").isEqualTo(laidDown);
    }

    @Test
    void with_both_rows_standing_another_caller_is_answered_by_the_row_without_a_caller() {
        SurfaceFixture.registerMutedMember();
        Map<String, Object> fields = Map.of("title", "one key, two rows, another caller",
            "status", "open");
        Map<String, Object> unclaimed = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        Map<String, Object> callers = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        String key = key();
        spendTwice(unclaimed, callers, key, "0 seconds");
        long before = items();

        SurfaceFixture.as(identity, SurfaceFixture.MUTED_MEMBER, SurfaceFixture.OWNER);
        Response theirs = mcpCreate(Selector.ITEM, fields, key);
        assertThat(Mcp.answer(theirs).get("address"))
            .as("the row without a caller speaks for its key to every caller until it "
                + "expires: %s", theirs.asString())
            .isEqualTo(unclaimed.get("address"));
        assertThat(items()).as("no further object").isEqualTo(before);
    }

    @Test
    void with_both_rows_expired_the_call_creates_and_writes_over_the_callers_row_alone() {
        Map<String, Object> fields = Map.of("title", "one key, two rows, both expired",
            "status", "open");
        Map<String, Object> unclaimed = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        Map<String, Object> callers = Mcp.answer(mcpCreate(Selector.ITEM, fields, key()));
        String key = key();
        List<Map<String, Object>> laidDown =
            spendTwice(unclaimed, callers, key, "24 hours 1 second");
        long before = items();
        long highest = highestItemNumber();

        Map<String, Object> later = Mcp.answer(mcpCreate(Selector.ITEM, fields, key));
        assertThat(items()).as("exactly one new object").isEqualTo(before + 1);
        List<Map<String, Object>> made = select("SELECT number FROM worklist.item "
            + "WHERE scope_id = '" + SCOPE_ID + "' AND number > " + highest);
        assertThat(made).hasSize(1);
        long madeNumber = ((Number) made.get(0).get("number")).longValue();
        assertThat(later.get("address")).as("the call answers the new object")
            .isNotEqualTo(unclaimed.get("address")).isNotEqualTo(callers.get("address"));

        List<Map<String, Object>> rows = ledger(key);
        assertThat(rows).as("still two rows for the scope and the key").hasSize(2);
        assertThat(rows.get(0)).as("the row without a caller unchanged")
            .isEqualTo(laidDown.get(0));
        Map<String, Object> writtenOver = rows.get(1);
        assertThat(writtenOver.get("id")).as("the caller's row is written over, not replaced")
            .isEqualTo(laidDown.get(1).get("id"));
        assertThat(writtenOver.get("caller_digest")).as("and still carries the caller's digest")
            .isEqualTo(laidDown.get(1).get("caller_digest"));
        assertThat(((Number) writtenOver.get("produced_number")).longValue())
            .as("and names the new object").isEqualTo(madeNumber);
    }

    // ======================================================================

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static Map<String, Object> createArguments(String view, Map<String, Object> fields) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("scope", SCOPE);
        arguments.put("selector", view);
        arguments.put("fields", fields);
        return arguments;
    }

    private static Response mcpCreate(String view, Map<String, Object> fields, String key) {
        Map<String, Object> arguments = createArguments(view, fields);
        arguments.put("idempotency_key", key);
        return Mcp.call("worklist_create", arguments);
    }

    private static Response restCreate(Map<String, Object> fields, String key) {
        return given().contentType(ContentType.JSON).header(KEY_HEADER, key).body(fields)
            .post("/api/" + SCOPE + "/" + Selector.ITEM);
    }

    /**
     * Writes a ledger row as V25 and an image before V37 wrote it: under
     * {@code key}, with no caller, for the call that produced {@code first}
     * and with its digest, spent {@code age} ago.
     */
    private static void spendWithoutCaller(Map<String, Object> first, String key, String age) {
        long number = ((Number) fieldsOf(first).get("number")).longValue();
        PlatformFixture.run("INSERT INTO worklist.idempotency_key (tenant_id, scope_id, "
            + "idempotency_key, call_name, argument_digest, produced_view, produced_number, "
            + "first_seen_at) SELECT tenant_id, scope_id, '" + key + "', call_name, "
            + "argument_digest, produced_view, produced_number, now() - interval '" + age
            + "' FROM worklist.idempotency_key WHERE scope_id = '" + SCOPE_ID
            + "' AND produced_view = '" + Selector.ITEM + "' AND produced_number = " + number);
    }

    /**
     * Writes a ledger row as an image since V37 writes it: under {@code key},
     * for the caller and the call that produced {@code first}, with its
     * digests, spent {@code age} ago.
     */
    private static void spendAsTheCaller(Map<String, Object> first, String key, String age) {
        long number = ((Number) fieldsOf(first).get("number")).longValue();
        PlatformFixture.run("INSERT INTO worklist.idempotency_key (tenant_id, scope_id, "
            + "caller_digest, idempotency_key, call_name, argument_digest, produced_view, "
            + "produced_number, first_seen_at) SELECT tenant_id, scope_id, caller_digest, '"
            + key + "', call_name, argument_digest, produced_view, produced_number, now() - "
            + "interval '" + age + "' FROM worklist.idempotency_key WHERE scope_id = '"
            + SCOPE_ID + "' AND produced_view = '" + Selector.ITEM + "' AND produced_number = "
            + number + " AND caller_digest IS NOT NULL");
    }

    /**
     * Lays down both rows of one key: the row without a caller for
     * {@code unclaimed}, the caller's row for {@code callers}, both spent
     * {@code age} ago; answers them as {@link #ledger} reads them.
     */
    private static List<Map<String, Object>> spendTwice(Map<String, Object> unclaimed,
                                                        Map<String, Object> callers, String key,
                                                        String age) {
        spendWithoutCaller(unclaimed, key, age);
        spendAsTheCaller(callers, key, age);
        List<Map<String, Object>> laidDown = ledger(key);
        assertThat(laidDown).as("both rows of the key are laid down").hasSize(2);
        assertThat(laidDown.get(0).get("caller_digest")).as("the first without a caller")
            .isNull();
        assertThat(laidDown.get(1).get("caller_digest")).as("the second the caller's")
            .isNotNull();
        assertThat(((Number) laidDown.get(0).get("produced_number")).longValue())
            .isEqualTo(((Number) fieldsOf(unclaimed).get("number")).longValue());
        assertThat(((Number) laidDown.get(1).get("produced_number")).longValue())
            .isEqualTo(((Number) fieldsOf(callers).get("number")).longValue());
        return laidDown;
    }

    /** The rows of a key in the scope, the one without a caller first, read by the superuser. */
    private static List<Map<String, Object>> ledger(String key) {
        return select("SELECT * FROM worklist.idempotency_key WHERE scope_id = '" + SCOPE_ID
            + "' AND idempotency_key = '" + key + "' ORDER BY caller_digest NULLS FIRST");
    }

    /** The highest number an item of the scope carries, read by the superuser. */
    private static long highestItemNumber() {
        return ((Number) select("SELECT coalesce(max(number), 0) AS n FROM worklist.item "
            + "WHERE scope_id = '" + SCOPE_ID + "'").get(0).get("n")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldsOf(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("fields");
    }

    /** How many items the scope holds, counted by the superuser past every policy. */
    private static long items() {
        return ((Number) select("SELECT count(*) AS n FROM worklist.item WHERE scope_id = '"
            + SCOPE_ID + "'").get(0).get("n")).longValue();
    }

    /** How many rows of the ledger carry the key, counted by the superuser. */
    private static long ledgerRows(String key) {
        return ((Number) select("SELECT count(*) AS n FROM worklist.idempotency_key "
            + "WHERE idempotency_key = '" + key + "'").get(0).get("n")).longValue();
    }

    /** Rows read as the database's superuser, which the service never is. */
    private static List<Map<String, Object>> select(String query) {
        var config = ConfigProvider.getConfig();
        try (Connection c = DriverManager.getConnection(
                config.getValue("test.db.url", String.class),
                config.getValue("test.db.admin.username", String.class),
                config.getValue("test.db.admin.password", String.class));
             Statement s = c.createStatement();
             ResultSet rows = s.executeQuery(query)) {
            List<Map<String, Object>> out = new ArrayList<>();
            int columns = rows.getMetaData().getColumnCount();
            while (rows.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= columns; i++) {
                    row.put(rows.getMetaData().getColumnName(i), rows.getObject(i));
                }
                out.add(row);
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("the ledger could not be read: " + e.getMessage(), e);
        }
    }
}

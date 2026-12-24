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
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The core writes the tree of a field with members as the elements of a list
 * and reads it back as a JSON tree, with a type check that admits such fields
 * (REA-0027 D2, D5, D7, D22, D24, D25; REA-0026 D26; REA-0019 S3).
 *
 * <p>The version is defined and activated through the calls, with a type
 * check and a read filter enabled by the test profile alone, alternatives
 * without a priority (REA-0026 D26): a record field marked many ({@code
 * contacts}) whose members are a text, a text marked many ({@code phones}) and
 * a record ({@code address}), whose members are named as {@code contacts}'
 * are, the name {@code name} under two parents; a record field not marked
 * many ({@code site}) with a record member marked many ({@code visits});
 * beside them two single texts, one of them hidden by the filter, and a text
 * marked many, which the core keeps writing and projecting as before.
 *
 * <p>Every row is read as the store holds it, against the real database under
 * the service's runtime role {@code kumbuka_worklist} with its tenant bound
 * and row level security forced; every expectation is a literal written here.
 *
 * <p>The probes: R1 a version with members written, its {@code
 * parent_field_id} and its answer; R2 two records, one with an empty list and
 * one missing a member, written and read back by the read of the item and by
 * {@code history}, with no element projected and one query of the elements per
 * list; R3 a tree that does not fit stops the act and leaves no act and no row;
 * R4 the read of a draft through the filter, and its submit writing the value
 * the filter hides; K1 a value of a draft that no field in force declares,
 * asked of the filter by its name and withheld where it says so; R6 no row of
 * the tree for another tenant. The listing
 * refusals of K5 are measured here too, one test each. R5, the community
 * build, is {@code CommunityRecordRefusalIT}.
 */
@QuarkusTest
@TestProfile(RecordTreeIT.RecordsAdmitted.class)
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class RecordTreeIT {

    /** The profile that enables the type check carrying fields with members and the filter. */
    public static class RecordsAdmitted implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(RecordTypeCheck.class, RecordReadFilter.class);
        }
    }

    private static final String SLUG = "record-tree";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf27");
    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);
    private static final String DOSSIER = "dossier";

    /** A type whose version in force declares {@code summary} alone. */
    private static final String MEMO = "memo";

    /** A type declared without a version in force. */
    private static final String UNVERSIONED = "dossier-unversioned";

    /** A name no version declares. */
    private static final String LOOSE = "loose_note";

    /** The type of a field with members, as the enterprise part names it; test code only. */
    private static final String RECORD = "record";
    private static final String TEXT = "text";

    private static final String SUMMARY = "summary";
    private static final String HIDDEN = RecordReadFilter.FIELD;
    private static final String CONTACTS = "contacts";
    private static final String NAME = "name";
    private static final String PHONES = "phones";
    private static final String ADDRESS = "address";
    private static final String CITY = "city";
    private static final String STREET = "street";
    private static final String SITE = "site";
    private static final String LABEL = "label";
    private static final String VISITS = "visits";
    private static final String DAY = "day";
    private static final String TAGS = "tags";

    /** A value the double hands the core that no answer may give back. */
    private static final String UNFIT = "zz-unfit-4417";

    /** A value the filter hides, which the store must hold all the same. */
    private static final String SECRET = "zz-real-value-4417";

    /** Whether the type is declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject RecordTypeCheck typeCheck;
    @Inject RecordReadFilter readFilter;

    @BeforeEach
    void aScopeWithTheTypeInForce() {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "done", 2, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (!inForce) {
            ControlFields.inForce(SLUG, DOSSIER, dossier());
            ControlFields.inForce(SLUG, MEMO, Map.of("schema",
                List.of(entry(SUMMARY, TEXT, false, null)), "enumerations", List.of()));
            Response declared = ControlFields.declare(SLUG, UNVERSIONED);
            assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
            inForce = true;
        }
        typeCheck.reset();
        readFilter.reset();
    }

    // =======================================================================
    // R1: a version with members
    // =======================================================================

    /**
     * {@code define} writes {@code parent_field_id} from {@code parent}, a
     * name once per parent; define, activate and the administration surface
     * answer the members in the order of the declaration, each with the
     * position of its record, and no {@code parent} at the top.
     */
    @Test
    void r1_define_writes_the_members_of_a_record_and_answers_their_parent() throws SQLException {
        String type = "dossier-defined";
        Response declared = ControlFields.declare(SLUG, type);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);

        Response defined = ControlFields.define(SLUG, type, dossier());
        assertThat(defined.statusCode()).as("RED STATE expected before the core step: define "
            + "refuses the second name, or writes no parent: %s", defined.asString())
            .isEqualTo(200);
        assertThat(schemaLines(defined.jsonPath().getList("fields.schema")))
            .as("define answers every field and member in the order of the declaration, "
                + "parent as a position on a member alone")
            .containsExactlyElementsOf(DECLARED);

        assertThat(rows("SELECT c.name, p.name FROM worklist.control_field c "
                + "JOIN worklist.type_schema_version v ON v.id = c.definition_version_id "
                + "JOIN worklist.item_type t ON t.id = v.item_type_id "
                + "LEFT JOIN worklist.control_field p ON p.id = c.parent_field_id "
                + "WHERE t.scope_id = ?::uuid AND t.name = ? ORDER BY c.id",
            SCOPE.toString(), type))
            .as("parent_field_id names the record each member was declared under, as the "
                + "runtime role reads it")
            .containsExactly("summary -", "hidden -", "contacts -", "name contacts",
                "phones contacts", "address contacts", "city address", "street address",
                "name address", "site -", "label site", "visits site", "day visits", "tags -");

        Response activated = ControlFields.activate(SLUG, type, 1);
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);
        assertThat(schemaLines(activated.jsonPath().getList("fields.schema")))
            .as("activate answers the same").containsExactlyElementsOf(DECLARED);

        Response administered = given().get("/api/" + SLUG + "/admin/types");
        assertThat(administered.statusCode()).as(administered.asString()).isEqualTo(200);
        List<Map<String, Object>> types = administered.jsonPath().getList("objects");
        Map<String, Object> version = types.stream()
            .map(RecordTreeIT::fieldsOf)
            .filter(fields -> type.equals(fields.get("type")))
            .map(fields -> versionsOf(fields).get(0))
            .findFirst()
            .orElseThrow();
        assertThat(schemaLines(listOf(version.get("schema"))))
            .as("the administration surface answers the same").containsExactlyElementsOf(DECLARED);
    }

    // =======================================================================
    // R2: two records written and read back
    // =======================================================================

    /**
     * An intake writes each field with members as a list of elements of the
     * kinds REA-0027 D2 names, in the order of the declaration, each parent
     * before its child, a member marked many as a list also where it is empty,
     * a member not sent with no element; nothing of a record is projected; the
     * read of the item and {@code history} answer the trees as sent, passed
     * whole through the filter, the elements read in one query per list.
     */
    @Test
    void r2_two_records_are_written_and_read_back_as_sent() throws SQLException {
        Response item = intake(sent());
        String id = item.jsonPath().getString("fields.id");
        List<String> acts = acts(id);
        assertThat(acts).as("the intake is one act").hasSize(1);
        String act = acts.get(0);

        assertThat(elements(act))
            .as("RED STATE expected before the core step: no tree is written. The elements "
                + "of the intake, by field: field kind member parent ordinal type value")
            .containsExactly(
                "contacts record - - 0 record -",
                "contacts value name 0 0 text Ada",
                "contacts list phones 0 1 text -",
                "contacts record address 0 2 record -",
                "contacts value city 3 0 text Berlin",
                "contacts record - - 1 record -",
                "contacts value name 5 0 text Bob",
                "site record - - 0 record -",
                "site value label 0 0 text HQ",
                "site list visits 0 1 record -",
                "site record visits 2 0 record -",
                "site value day 3 0 date 2026-12-01",
                "tags value - - 0 text x",
                "tags value - - 1 text y");
        assertThat(rows("SELECT f.name, l.value_type FROM worklist.item_field_list l "
            + "JOIN worklist.control_field f ON f.id = l.control_field_id "
            + "WHERE l.act_id = ? ORDER BY l.id", Long.parseLong(act)))
            .as("one list per field held as a list, of the type of its declaration, unread")
            .containsExactly("contacts record", "site record", "tags text");
        assertThat(rows("SELECT field_name FROM worklist.item_field_member "
            + "WHERE item_id = ?::uuid ORDER BY id", id))
            .as("no element of a record is projected; the list of texts is")
            .containsExactly("tags", "tags");
        assertThat(rows("SELECT field_name FROM worklist.item_field_value "
            + "WHERE item_id = ?::uuid ORDER BY id", id))
            .as("nor is a record projected as a single value")
            .containsExactly("summary", "hidden");

        readFilter.reset();
        RecordedStatements.start();
        Response read;
        List<String> statements;
        try {
            read = given().get(path(item));
        } finally {
            statements = RecordedStatements.stop();
        }
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getMap("fields.values"))
            .as("the read answers each tree as it was sent, an empty list as an empty list "
                + "and a member not sent absent")
            .isEqualTo(answered());
        assertThat(statements.stream()
            .filter(sql -> sql.contains("item_field_list_element")).count())
            .as("the elements are read in one query per list in force: contacts, site, tags")
            .isEqualTo(3);
        assertThat(readFilter.calls())
            .as("the filter is asked once per field, a field with members with its whole value")
            .extracting(RecordReadFilter.Call::field)
            .containsExactly(SUMMARY, HIDDEN, CONTACTS, SITE, TAGS);
        assertThat(readFilter.calls().get(2).value()).isEqualTo(answered().get(CONTACTS));
        assertThat(readFilter.calls().get(3).value()).isEqualTo(answered().get(SITE));

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_read",
            Map.of("address", item.jsonPath().getString("address"))));
        assertThat(fieldsOf(overMcp).get("values")).as("over MCP alike").isEqualTo(answered());

        for (String field : List.of(CONTACTS, SITE)) {
            Response history = given().queryParam("field", field).get(path(item) + ":history");
            assertThat(history.statusCode()).as(history.asString()).isEqualTo(200);
            assertThat(history.jsonPath().getList("objects.value"))
                .as("the history of %s answers the tree the act wrote", field)
                .containsExactly(answered().get(field));
        }

        Response again = update(item, Map.of(CONTACTS, sent().get(CONTACTS)));
        assertThat(again.statusCode()).as(again.asString()).isEqualTo(200);
        assertThat(acts(id)).as("the same records sent again change nothing and write no act")
            .hasSize(1);
    }

    /** The listing answers the trees in force, each through the filter (K5). */
    @Test
    void k5_a_listing_answers_the_tree_in_force_through_the_filter() {
        Response item = intake(sent());
        Response replaced = update(item, Map.of(SITE, Map.of(LABEL, "Annex")));
        assertThat(replaced.statusCode()).as(replaced.asString()).isEqualTo(200);
        readFilter.reset();

        Response listed = given().get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        List<Map<String, Object>> objects = listed.jsonPath().getList("objects");
        Map<String, Object> values = objects.stream()
            .map(RecordTreeIT::fieldsOf)
            .filter(fields -> item.jsonPath().getString("fields.id").equals(fields.get("id")))
            .map(fields -> mapOf(fields.get("values")))
            .findFirst()
            .orElseThrow();
        assertThat(values.get(SITE))
            .as("the value in force is the list of the last act that wrote the field")
            .isEqualTo(Map.of(LABEL, "Annex"));
        assertThat(values.get(CONTACTS)).isEqualTo(answered().get(CONTACTS));
        assertThat(values.get(HIDDEN)).as("through the filter")
            .isEqualTo(RecordReadFilter.HIDDEN);
        assertThat(readFilter.calls()).extracting(RecordReadFilter.Call::field)
            .contains(CONTACTS, SITE);
    }

    // =======================================================================
    // R3: a tree that does not fit
    // =======================================================================

    /**
     * A tree the check admitted that does not fit the declaration stops the
     * act with an internal error that names no value, and leaves no act and
     * no row: a member its record does not declare, a value where a record is
     * declared, a record where a value is, a list where a record is, and a
     * value where a list is.
     */
    @Test
    void r3_a_tree_that_does_not_fit_stops_the_act_and_writes_nothing() {
        List<Unfit> unfit = List.of(
            new Unfit("a member its record does not declare", SITE,
                members(LABEL, value(UNFIT), CITY, value(UNFIT))),
            new Unfit("a value where a record is declared", SITE, value(UNFIT)),
            new Unfit("a list where a record is declared", SITE,
                new CheckedNode.Items(List.of(value(UNFIT)))),
            new Unfit("a value where a list of records is declared", CONTACTS, value(UNFIT)),
            new Unfit("a value where a member marked many is declared", CONTACTS,
                new CheckedNode.Items(List.of(members(PHONES, value(UNFIT))))),
            new Unfit("a record where a value is declared", SUMMARY,
                members(LABEL, value(UNFIT))),
            new Unfit("a record where a value of a list is declared", TAGS,
                new CheckedNode.Items(List.of(members(LABEL, value(UNFIT))))));

        Map<String, Long> before = StoreRows.counts();
        for (Unfit one : unfit) {
            typeCheck.reset();
            typeCheck.arm(one.field(), one.tree());
            Response refused = given().contentType(ContentType.JSON)
                .body(Map.of("title", "an unfit tree", "type", DOSSIER, "values", sent()))
                .post(collection() + "?submit=true");
            assertThat(refused.statusCode())
                .as("RED STATE expected before the core step for the trees the core writes "
                    + "flat: %s stops the act as an internal error: %s", one.what(),
                    refused.asString())
                .isEqualTo(500);
            assertThat(refused.asString()).as("the answer names no value")
                .doesNotContain(UNFIT).doesNotContain("Berlin");
            assertThat(StoreRows.counts()).as("%s leaves no item, no act and no row",
                one.what()).isEqualTo(before);
        }
        typeCheck.reset();
        intake(sent());
        assertThat(StoreRows.counts()).as("the same intake with the trees the declaration "
            + "gives writes its rows").isNotEqualTo(before);
    }

    // =======================================================================
    // R4: the draft through the filter
    // =======================================================================

    /**
     * Every value a draft answers whose name the version in force of its type
     * declares passes through the filter: the answer of the create, of an
     * update, of a read over REST and MCP, and of a repeat under its
     * idempotency key. A name the version does not declare is answered as
     * written. The submit reads the workspace unfiltered and writes the value
     * the filter hides, not the filter's answer.
     */
    @Test
    void r4_a_draft_answers_through_the_filter_and_its_submit_writes_the_real_value()
            throws SQLException {
        String key = "record-tree-draft-" + UUID.randomUUID();
        Map<String, Object> body = Map.of("title", "a draft", "type", DOSSIER,
            "values", Map.of(HIDDEN, SECRET, SUMMARY, "plain"));
        Response created = given().contentType(ContentType.JSON)
            .header("Idempotency-Key", key).body(body).post(collection());
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        Map<String, Object> hidden = Map.of(HIDDEN, RecordReadFilter.HIDDEN, SUMMARY, "plain");
        assertThat(created.jsonPath().getMap("fields.values"))
            .as("RED STATE expected before the core step: a draft answers its workspace "
                + "unfiltered. The answer of the create")
            .isEqualTo(hidden);
        assertThat(created.asString()).doesNotContain(SECRET);

        Response repeated = given().contentType(ContentType.JSON)
            .header("Idempotency-Key", key).body(body).post(collection());
        assertThat(repeated.jsonPath().getMap("fields.values")).as("the repeat under its key")
            .isEqualTo(hidden);

        Response read = given().get(path(created));
        assertThat(read.jsonPath().getMap("fields.values")).as("the read").isEqualTo(hidden);
        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_read",
            Map.of("address", created.jsonPath().getString("address"))));
        assertThat(fieldsOf(overMcp).get("values")).as("the read over MCP").isEqualTo(hidden);

        Response updated = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + read.jsonPath().getString("conflict_token") + "\"")
            .body(Map.of("values", Map.of(SUMMARY, "plainer")))
            .patch(path(created));
        assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
        assertThat(updated.jsonPath().getMap("fields.values")).as("the answer of an update")
            .isEqualTo(Map.of(HIDDEN, RecordReadFilter.HIDDEN, SUMMARY, "plainer"));

        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + updated.jsonPath().getString("conflict_token") + "\"")
            .post(path(created) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        assertThat(rows("SELECT v.text_value FROM worklist.field_value v "
                + "JOIN worklist.item_act a ON a.id = v.act_id "
                + "JOIN worklist.control_field f ON f.id = v.control_field_id "
                + "WHERE a.item_id = ?::uuid AND f.name = ?",
            created.jsonPath().getString("fields.id"), HIDDEN))
            .as("the submit wrote the value the filter hides, never the filter's answer")
            .containsExactly(SECRET);
        assertThat(submitted.jsonPath().getMap("fields.values"))
            .as("and answers it through the filter")
            .isEqualTo(Map.of(HIDDEN, RecordReadFilter.HIDDEN, SUMMARY, "plainer"));

        readFilter.reset();
        Response loose = given().contentType(ContentType.JSON)
            .body(Map.of("title", "a loose draft", "type", DOSSIER,
                "values", Map.of("loose_note", "as written")))
            .post(collection());
        assertThat(loose.statusCode()).as(loose.asString()).isEqualTo(201);
        assertThat(loose.jsonPath().getMap("fields.values"))
            .as("a name the version does not declare is answered as written")
            .isEqualTo(Map.of("loose_note", "as written"));
        assertThat(readFilter.calls()).as("and the filter is not asked about it").isEmpty();
    }

    // =======================================================================
    // K1: a draft value no field in force declares
    // =======================================================================

    /**
     * A value of a draft whose name the version in force of its type does not
     * declare -- after a change of the type, without a type, and under a type
     * without a version in force -- is asked of the filter by its name and
     * whole value (REA-0019 D16), and a name the filter withholds is left out
     * of the answer of an update, of the read over REST and MCP, and of a
     * listing; a name it answers appears as written. A name the version
     * declares is never asked so. The submit writes the real value.
     */
    @Test
    void k1_a_draft_value_no_field_in_force_declares_is_asked_of_the_filter()
            throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(SUMMARY, "plain");
        values.put(CONTACTS, sent().get(CONTACTS));
        values.put(SITE, sent().get(SITE));
        Response created = draft(DOSSIER, values);
        assertThat(created.jsonPath().getMap("fields.values"))
            .as("under the type that declares every name, each passes the filter as its field's")
            .isEqualTo(values);
        assertThat(readFilter.undeclaredCalls()).as("and none is asked as undeclared").isEmpty();

        Response retyped = patch(created, Map.of("type", MEMO));
        assertThat(retyped.statusCode()).as(retyped.asString()).isEqualTo(200);
        Map<String, Object> shown = Map.of(SUMMARY, "plain", SITE, sent().get(SITE));
        assertThat(retyped.jsonPath().getMap("fields.values"))
            .as("RED STATE expected before the core step: a value the version in force does not "
                + "declare is answered as written. The answer of the change of the type")
            .isEqualTo(shown);
        assertThat(retyped.asString()).doesNotContain("Berlin");
        withheld("after a change of the type", created, shown);
        readFilter.reset();
        assertThat(given().get(path(created)).statusCode()).isEqualTo(200);
        assertThat(readFilter.undeclaredCalls())
            .as("a read under the new type asks the filter about the names its version does "
                + "not declare, whole")
            .containsOnly(new RecordReadFilter.Call(CONTACTS, sent().get(CONTACTS)),
                new RecordReadFilter.Call(SITE, sent().get(SITE)));
        assertThat(readFilter.calls()).extracting(RecordReadFilter.Call::field)
            .as("and the name it declares passes as its field's").containsOnly(SUMMARY);

        Response back = patch(created, Map.of("type", DOSSIER));
        assertThat(back.statusCode()).as(back.asString()).isEqualTo(200);
        assertThat(back.jsonPath().getMap("fields.values"))
            .as("the workspace kept the withheld value").isEqualTo(values);
        Response submitted = given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + back.jsonPath().getString("conflict_token") + "\"")
            .post(path(created) + ":submit");
        assertThat(submitted.statusCode()).as(submitted.asString()).isEqualTo(200);
        String act = acts(created.jsonPath().getString("fields.id")).get(0);
        assertThat(elements(act).stream().filter(line -> line.startsWith(CONTACTS + " value")))
            .as("the submit wrote the real value of the name withheld")
            .containsExactly("contacts value name 0 0 text Ada",
                "contacts value city 3 0 text Berlin", "contacts value name 5 0 text Bob");

        Map<String, Object> loose = new LinkedHashMap<>();
        loose.put(SUMMARY, "plain");
        loose.put(CONTACTS, sent().get(CONTACTS));
        loose.put(LOOSE, "as written");
        Map<String, Object> looseShown = Map.of(SUMMARY, "plainer", LOOSE, "as written");
        for (String type : new String[] {null, UNVERSIONED}) {
            String what = type == null ? "without a type" : "under a type without a version";
            Response held = draft(type, loose);
            assertThat(held.jsonPath().getMap("fields.values")).as("%s: the create", what)
                .isEqualTo(Map.of(SUMMARY, "plain", LOOSE, "as written"));
            Response updated = patch(held, Map.of("values", Map.of(SUMMARY, "plainer")));
            assertThat(updated.statusCode()).as(updated.asString()).isEqualTo(200);
            assertThat(updated.jsonPath().getMap("fields.values"))
                .as("RED STATE expected before the core step: %s every value is answered as "
                    + "written. The answer of an update", what)
                .isEqualTo(looseShown);
            withheld(what, held, looseShown);
            readFilter.reset();
            assertThat(given().get(path(held)).statusCode()).isEqualTo(200);
            assertThat(readFilter.undeclaredCalls()).extracting(RecordReadFilter.Call::field)
                .as("%s every name is asked as undeclared", what)
                .containsOnly(SUMMARY, CONTACTS, LOOSE);
            assertThat(readFilter.calls()).as("%s none passes as a field's", what).isEmpty();
        }
    }

    // =======================================================================
    // K5: the listing refusals, measured
    // =======================================================================

    /** A filter by a field with members is ARGUMENT_INVALID at filter.fields.name. */
    @Test
    void k5_a_filter_by_a_field_with_members_is_argument_invalid() {
        for (String field : List.of(CONTACTS, SITE)) {
            Response refused = given().queryParam("filter.fields." + field, "Ada")
                .get(collection());
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .containsExactly("filter.fields." + field);
            assertThat(refused.asString()).doesNotContain("Ada");
        }
    }

    /**
     * A sort by a field with members is SORT_UNDECLARED naming sort and the
     * field: marked many, or projected in no version (REA-0027 D5).
     */
    @Test
    void k5_a_sort_by_a_field_with_members_is_sort_undeclared() {
        Map<String, List<String>> offenders = Map.of(
            "fields." + CONTACTS, List.of("sort", "fields." + CONTACTS),
            "fields." + SITE, List.of("sort", "fields." + SITE));
        offenders.forEach((sort, named) -> {
            Response refused = given().queryParam("sort", sort).get(collection());
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
            assertThat(refused.jsonPath().getList("data.offenders", String.class))
                .as(sort).containsExactlyElementsOf(named);
        });
    }

    /**
     * The listing question (REA-0019 D15) is asked for a field with members at
     * the top of a schema, before its refusal, and for no name declared only
     * as a member, which stays the refusal it is.
     */
    @Test
    void k5_the_listing_question_is_asked_for_a_record_at_the_top_and_for_no_member() {
        readFilter.reset();
        Response member = given().queryParam("filter.fields." + CITY, "Berlin")
            .get(collection());
        assertThat(member.jsonPath().getString("reason")).as(member.asString())
            .isEqualTo("PREDICATE_UNKNOWN");
        Response sortedByMember = given().queryParam("sort", "fields." + CITY).get(collection());
        assertThat(sortedByMember.jsonPath().getString("reason")).as(sortedByMember.asString())
            .isEqualTo("SORT_UNDECLARED");
        assertThat(readFilter.listingCalls()).as("a member is asked nothing").isEmpty();

        Response atTheTop = given().queryParam("filter.fields." + CONTACTS, "Ada")
            .get(collection());
        assertThat(atTheTop.jsonPath().getString("reason")).as(atTheTop.asString())
            .isEqualTo("ARGUMENT_INVALID");
        assertThat(readFilter.listingCalls())
            .as("RED STATE, observed: the record at the top is asked, then refused as before")
            .containsExactly(CONTACTS);
    }

    /** A name declared only as a member is PREDICATE_UNKNOWN, and no member is accepted. */
    @Test
    void k5_a_name_declared_only_as_a_member_is_predicate_unknown() {
        Response refused = given().queryParam("filter.fields." + CITY, "Berlin")
            .get(collection());
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(422);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("PREDICATE_UNKNOWN");
        assertThat(refused.jsonPath().getList("data.offenders", String.class))
            .containsExactly("filter");
        assertThat(refused.jsonPath().getList("data.accepts", String.class))
            .as("the fields at the top are accepted")
            .contains("filter.fields.summary", "filter.fields.tags")
            .as("no member is")
            .doesNotContain("filter.fields.name", "filter.fields.phones",
                "filter.fields.address", "filter.fields.city", "filter.fields.street",
                "filter.fields.label", "filter.fields.visits", "filter.fields.day");
        assertThat(refused.asString()).doesNotContain("Berlin");
    }

    // =======================================================================
    // R6: tenant isolation of the tree
    // =======================================================================

    /**
     * The rows of the tree are the tenant's alone: under the runtime role with
     * another tenant bound, or with none, no element, no list and no member
     * declaration is visible; with its own bound, every one is.
     */
    @Test
    void r6_another_tenant_sees_no_row_of_the_tree() throws SQLException {
        Response item = intake(sent());
        String act = acts(item.jsonPath().getString("fields.id")).get(0);
        String elements = "SELECT count(*) FROM worklist.item_field_list_element e "
            + "JOIN worklist.item_field_list l ON l.id = e.field_list_id WHERE l.act_id = "
            + Long.parseLong(act);
        String all = "SELECT count(*) FROM worklist.item_field_list_element";
        String lists = "SELECT count(*) FROM worklist.item_field_list WHERE act_id = "
            + Long.parseLong(act);
        String members = "SELECT count(*) FROM worklist.control_field "
            + "WHERE parent_field_id IS NOT NULL";

        assertThat(count(TENANT, elements)).as("RED STATE expected before the core step: "
            + "the tree of the intake, as its own tenant reads it").isEqualTo(14);
        assertThat(count(TENANT, lists)).isEqualTo(3);
        assertThat(count(TENANT, members)).isGreaterThanOrEqualTo(9);

        UUID other = UUID.randomUUID();
        assertThat(List.of(count(other, all), count(other, lists), count(other, members)))
            .as("another tenant sees no element, no list and no member").containsExactly(0L,
                0L, 0L);
        assertThat(List.of(count(null, all), count(null, lists), count(null, members)))
            .as("and none bound sees none").containsExactly(0L, 0L, 0L);
    }

    // -----------------------------------------------------------------------

    /** A tree that does not fit, armed for a field. */
    private record Unfit(String what, String field, CheckedNode tree) {
    }

    /** The answer lines of the version {@link #dossier()}: name type many parent. */
    private static final List<String> DECLARED = List.of(
        "summary text false -", "hidden text false -", "contacts record true -",
        "name text false 2", "phones text true 2", "address record false 2",
        "city text false 5", "street text false 5", "name text false 5",
        "site record false -", "label text false 9", "visits record true 9",
        "day date false 11", "tags text true -");

    /** The version of the type {@code dossier}, every field optional. */
    private static Map<String, Object> dossier() {
        return Map.of("schema", List.of(
                entry(SUMMARY, TEXT, false, null),
                entry(HIDDEN, TEXT, false, null),
                entry(CONTACTS, RECORD, true, null),
                entry(NAME, TEXT, false, 2),
                entry(PHONES, TEXT, true, 2),
                entry(ADDRESS, RECORD, false, 2),
                entry(CITY, TEXT, false, 5),
                entry(STREET, TEXT, false, 5),
                entry(NAME, TEXT, false, 5),
                entry(SITE, RECORD, false, null),
                entry(LABEL, TEXT, false, 9),
                entry(VISITS, RECORD, true, 9),
                entry(DAY, "date", false, 11),
                entry(TAGS, TEXT, true, null)),
            "enumerations", List.of());
    }

    private static Map<String, Object> entry(String name, String type, boolean many,
                                             @Nullable Integer parent) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        entry.put("many", many);
        if (parent != null) {
            entry.put("parent", parent);
        }
        return entry;
    }

    /** The values of an intake: two contacts, one with an empty list and one missing a member. */
    private static Map<String, Object> sent() {
        Map<String, Object> ada = new LinkedHashMap<>();
        ada.put(NAME, "Ada");
        ada.put(PHONES, List.of());
        ada.put(ADDRESS, Map.of(CITY, "Berlin"));
        Map<String, Object> site = new LinkedHashMap<>();
        site.put(LABEL, "HQ");
        site.put(VISITS, List.of(Map.of(DAY, "2026-12-01")));
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(SUMMARY, "a record probe");
        values.put(HIDDEN, SECRET);
        values.put(CONTACTS, List.of(ada, Map.of(NAME, "Bob")));
        values.put(SITE, site);
        values.put(TAGS, List.of("x", "y"));
        return values;
    }

    /** The values of {@link #sent()} as the read answers them, the hidden one hidden. */
    private static Map<String, Object> answered() {
        Map<String, Object> answered = new LinkedHashMap<>(sent());
        answered.put(HIDDEN, RecordReadFilter.HIDDEN);
        return answered;
    }

    private static CheckedNode value(String text) {
        return new CheckedNode.Value(TypedValue.ofText(text));
    }

    private static CheckedNode members(Object... pairs) {
        Map<String, CheckedNode> members = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            members.put((String) pairs[i], (CheckedNode) pairs[i + 1]);
        }
        return new CheckedNode.Members(members);
    }

    /** The entries of a schema as lines: name type many parent, {@code -} at the top. */
    private static List<String> schemaLines(List<Map<String, Object>> schema) {
        return schema.stream()
            .map(entry -> entry.get("name") + " " + entry.get("type") + " " + entry.get("many")
                + " " + (entry.containsKey("parent") ? entry.get("parent") : "-"))
            .toList();
    }

    private static String collection() {
        return "/api/" + SLUG + "/" + Selector.ITEM;
    }

    private static String path(Response item) {
        String address = item.jsonPath().getString("address");
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }

    /** A draft of the type given, or of none, with the values given. */
    private static Response draft(@Nullable String type, Map<String, Object> values) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "a draft");
        if (type != null) {
            body.put("type", type);
        }
        body.put("values", values);
        Response created = given().contentType(ContentType.JSON).body(body).post(collection());
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    /** An update of the fields given, under the current conflict token. */
    private static Response patch(Response item, Map<String, Object> fields) {
        String token = given().get(path(item)).jsonPath().getString("conflict_token");
        return given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + token + "\"")
            .body(fields)
            .patch(path(item));
    }

    /**
     * The read over REST and MCP and a listing answer the values given, and
     * none of the value withheld.
     */
    private static void withheld(String what, Response item, Map<String, Object> shown) {
        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getMap("fields.values")).as("%s: the read", what)
            .isEqualTo(shown);
        assertThat(read.asString()).as("%s: the read", what).doesNotContain("Berlin");

        Map<String, Object> overMcp = Mcp.answer(Mcp.call("worklist_read",
            Map.of("address", item.jsonPath().getString("address"))));
        assertThat(fieldsOf(overMcp).get("values")).as("%s: the read over MCP", what)
            .isEqualTo(shown);

        Response listed = given().queryParam("page_size", 200).get(collection());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        List<Map<String, Object>> objects = listed.jsonPath().getList("objects");
        Object values = objects.stream()
            .map(RecordTreeIT::fieldsOf)
            .filter(fields -> item.jsonPath().getString("fields.id").equals(fields.get("id")))
            .map(fields -> fields.get("values"))
            .findFirst()
            .orElseThrow();
        assertThat(values).as("%s: the listing", what).isEqualTo(shown);
    }

    private static Response intake(Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", DOSSIER, "values", values))
            .post(collection() + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    private static Response update(Response item, Map<String, Object> values) {
        String token = given().get(path(item)).jsonPath().getString("conflict_token");
        return given().contentType(ContentType.JSON)
            .header("If-Match", "\"" + token + "\"")
            .body(Map.of("values", values))
            .patch(path(item));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldsOf(Object answer) {
        return (Map<String, Object>) ((Map<String, Object>) answer).get("fields");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> versionsOf(Map<String, Object> fields) {
        return (List<Map<String, Object>>) fields.get("versions");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object value) {
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return (Map<String, Object>) value;
    }

    /** The acts of an item, by identity, as the runtime role reads them. */
    private static List<String> acts(String itemId) throws SQLException {
        return rows("SELECT id FROM worklist.item_act WHERE item_id = ?::uuid ORDER BY id",
            itemId);
    }

    /**
     * The elements of the lists of an act as lines -- field kind member parent
     * ordinal type value -- the parent by its place among the elements of the
     * list in the order written, {@code -} where absent.
     */
    private static List<String> elements(String act) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (var st = c.prepareStatement("SELECT l.id, e.id, f.name, e.node_kind, m.name, "
                    + "e.parent_element_id, e.ordinal, e.value_type, COALESCE(e.text_value, "
                    + "e.date_value::text, e.number_value::text, e.boolean_value::text) "
                    + "FROM worklist.item_field_list_element e "
                    + "JOIN worklist.item_field_list l ON l.id = e.field_list_id "
                    + "JOIN worklist.control_field f ON f.id = l.control_field_id "
                    + "LEFT JOIN worklist.control_field m ON m.id = e.member_field_id "
                    + "WHERE l.act_id = ? ORDER BY l.id, e.id")) {
                st.setLong(1, Long.parseLong(act));
                Map<Long, Integer> places = new HashMap<>();
                Map<Long, Integer> counted = new HashMap<>();
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        long list = rs.getLong(1);
                        int place = counted.merge(list, 1, Integer::sum) - 1;
                        places.put(rs.getLong(2), place);
                        long parent = rs.getLong(6);
                        String parentPlace = rs.wasNull() ? "-" : String.valueOf(places.get(parent));
                        lines.add(String.join(" ", rs.getString(3), rs.getString(4),
                            orDash(rs.getString(5)), parentPlace, String.valueOf(rs.getInt(7)),
                            rs.getString(8), orDash(rs.getString(9))));
                    }
                }
            }
            c.rollback();
        }
        return lines;
    }

    /** The rows of a query as the runtime role reads them with the tenant bound, as lines. */
    private static List<String> rows(String sql, Object... parameters) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (var st = c.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    st.setObject(i + 1, parameters[i]);
                }
                try (ResultSet rs = st.executeQuery()) {
                    int columns = rs.getMetaData().getColumnCount();
                    while (rs.next()) {
                        List<String> line = new ArrayList<>();
                        for (int i = 1; i <= columns; i++) {
                            line.add(orDash(rs.getString(i)));
                        }
                        lines.add(String.join(" ", line));
                    }
                }
            }
            c.rollback();
        }
        return lines;
    }

    /** A count as the runtime role reads it with the tenant given bound, or none. */
    private static long count(@Nullable UUID tenant, String sql) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant);
            try (var st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                long counted = rs.getLong(1);
                c.rollback();
                return counted;
            }
        }
    }

    private static String orDash(@Nullable String value) {
        return value == null ? "-" : value;
    }
}

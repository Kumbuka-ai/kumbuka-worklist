/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.contract.ControlFieldWire.Way;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.SelectorRegistry;
import ai.kumbuka.worklist.domain.VocabularyRegistry;
import ai.kumbuka.worklist.domain.WorkstreamService;
import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.StoreRows;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The conformance probe of the control fields of the worklist (REA-0026 D8,
 * ADR-0027/C3; REA-0019 S3), written against DEC-0060 and DEC-0056 after the
 * conformance probe of the dispatch service at 5d46ad4 and carried over to the
 * item, its type, the version of its schema and its acts.
 *
 * <p>Runs against a real PostgreSQL, the service under its runtime role
 * {@code kumbuka_worklist} with forced row level security and the grants of
 * production, through REST and through the assistant surface, with every log
 * line of the service captured where a value is refused. The types and their
 * versions are written by the calls {@code type_declare}, {@code define} and
 * {@code activate}; a field of a type the community build does not carry is
 * planted under the runtime role past {@code define}, which refuses it. Every
 * expected value is a literal of this class, written from DEC-0060 and
 * DEC-0056, and no class of the production code is read for one. Two values
 * are taken from the service under probe, and only to find rows, never as a
 * value expected: the identity and number of an item from the answer of the
 * act that wrote it, and the identity of the type {@code catalogue} from the
 * store ({@code catalogueTypeId}). K17 uses them to name the item and the type
 * whose rows the copies of a list member must point at; what it expects of a
 * member -- its ordinal, its type and its value -- stays a literal.
 *
 * <h2>The fixture</h2>
 *
 * The type {@code catalogue} declares each type of the community part of the
 * catalogue (DEC-0060/C1: boolean, number, date, text, choice, ref,
 * secret_ref) as an optional single field {@code one_<type>} and as an
 * optional field marked many {@code many_<type>} (C2), the choices of the
 * enumeration {@code level} low, mid, high. The type {@code needs} requires
 * the text {@code need_one} and the list of texts {@code need_many}. The type
 * {@code uncarried} declares the text {@code plain} and, planted, the field
 * {@code nested} of the type record and {@code pinned} of the type
 * versioned_ref. An act is the intake over REST and the submit of a draft over
 * MCP (the first act), or an update (a later act).
 *
 * <h2>The cases</h2>
 *
 * Each case below names its subject, its precondition, its steps and its
 * expectation. A refusal is expected by its code and the path
 * {@code fields.values.<field>} under {@code data.offenders}, and neither the
 * answer nor a captured log line carries the value sent (DEC-0056/C21).
 *
 * <ol>
 *   <li><b>K01, an undeclared field.</b> Precondition: the catalogue in force.
 *       Steps: a first act and an update with a field the version does not
 *       declare, on both surfaces. Expectation: {@code
 *       CONTRACT_FIELD_UNDECLARED}, naming the fields the version declares and
 *       not the name sent; the same act without it is taken.</li>
 *   <li><b>K02, a value of another type.</b> Precondition: the catalogue.
 *       Steps: a first act with a value of another type for each of the seven
 *       single fields, and with a string for a boolean, a string for a number,
 *       an impossible day and a number for a text. Expectation: {@code
 *       CONTRACT_FIELD_MISTYPED} by the field's path, each.</li>
 *   <li><b>K03, a missing required field.</b> Precondition: the type {@code
 *       needs} in force. Steps: a first act without the required text, with
 *       the required list empty, and without the required list; an update that
 *       writes the required list empty. Expectation: {@code
 *       CONTRACT_FIELD_MISSING} by the field's path, each.</li>
 *   <li><b>K04, a choice outside its enumeration.</b> Steps: a single choice
 *       and an element of a list outside {@code level}. Expectation: {@code
 *       CONTRACT_VALUE_UNENUMERATED} by the field's path.</li>
 *   <li><b>K05, a ref that is no platform address.</b> Steps: four such
 *       refs, single and in a list. Expectation: {@code
 *       CONTRACT_FIELD_MISTYPED}; a platform address is taken.</li>
 *   <li><b>K06, a secret_ref outside the form of DEC-0060/C8.</b> Steps: the
 *       empty name, 256 characters, a blank, an at sign, a letter outside
 *       ASCII; then 255 characters of the form and {@code
 *       vault:prod/db.password}. Expectation: the first five refused as
 *       mistyped, the last two taken and read back as sent.</li>
 *   <li><b>K07, a value twice in a list.</b> Steps: a choice twice, a ref
 *       twice, a text twice. Expectation: the choice and the ref refused as
 *       mistyped; the texts kept in their order, the repeated one twice.</li>
 *   <li><b>K08, the bound of a text.</b> Steps: 4,097 characters, single and
 *       in a list; 4,096 characters outside the basic plane. Expectation: the
 *       first two refused as mistyped, the third taken and read back byte for
 *       byte.</li>
 *   <li><b>K09, one or many.</b> Steps: a list for each single field and a
 *       single value for each field marked many. Expectation: each refused as
 *       mistyped.</li>
 *   <li><b>K10, a type the community build does not carry.</b> Precondition:
 *       the type {@code uncarried} in force with its planted fields. Steps: a
 *       first act and an update with a record value, a text for the record, and
 *       a versioned reference. Expectation: each refused as mistyped by the
 *       field's path; the store holds no row more.</li>
 *   <li><b>K11, a number the store cannot hold.</b> Steps: {@code 1e200000},
 *       {@code 1e-20000}, {@code -1e200000} at a first act and at an update,
 *       and one in a list. Expectation: refused as mistyped, never an
 *       unexpected failure.</li>
 *   <li><b>K12, the bound of a list.</b> Steps: 1,001 elements of texts and of
 *       numbers at a first act and at an update; then 1,000. Expectation: the
 *       1,001 refused as mistyped with no row written to any table; the 1,000
 *       taken and read back as 1,000.</li>
 *   <li><b>K13, the version of the item.</b> Precondition: a type with version
 *       1 in force and an item under it. Steps: define and put in force
 *       version 2, which adds a field; write the new field to the old item and
 *       to a new one. Expectation: the old item keeps version 1 and refuses
 *       the field as undeclared; the new item takes version 2 and the
 *       field.</li>
 *   <li><b>K14, exact numbers.</b> Steps: 0.1, 0.2, 30 integer digits, 30
 *       fraction digits and 1.50, single and in a list, written over each
 *       surface and read over each; 1e3. Expectation: each read back as the
 *       literal written; 1e3 as 1000, without an exponent, in the answer of
 *       the act and of a read.</li>
 *   <li><b>K15, a text as sent.</b> Steps: a text of e and U+0301, quotes, a
 *       backslash and a line break, single and in a list with 4,096
 *       characters outside the basic plane. Expectation: read back byte for
 *       byte, unnormalised, over both surfaces, and so held by the
 *       store.</li>
 *   <li><b>K16, a list of each type.</b> Steps: three elements of each type;
 *       then an empty list of each type. Expectation: each read back in its
 *       order; an empty list in force read back as {@code []} and a field
 *       never written absent.</li>
 *   <li><b>K17, the members of a list in force.</b> Steps: a first act with
 *       two lists; an update of one list; an update of it with another list;
 *       an update of it with {@code []}. Expectation: after each act the
 *       members of the list it wrote are its elements alone, as a set
 *       replaced, with the copies of type, number and field name; the list the
 *       acts did not write keeps its members; after {@code []} no member
 *       stands and the list reads {@code []}.</li>
 *   <li><b>K18 to K21, a single field of each type not read back above.</b>
 *       Steps: a boolean, a date, a choice and a ref, each as the single
 *       field, two values by a first act and the first again by an update,
 *       written over each surface and read over each. Expectation: each read
 *       back as the JSON literal sent.</li>
 * </ol>
 *
 * <h2>Red first</h2>
 *
 * The refusal cases K01 to K12 meet the check of Part 1 of S3, whose six
 * refusals were recorded red on the checks of that pull request before the
 * check was built; the cases K13 to K17 and the exact reading of numbers were
 * recorded red or green on the commit that adds this class, before any change
 * to the service, as the return of the order names. The cases K18 to K21 were
 * added after the service already read every type back, and were green from
 * their first run.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ControlFieldConformanceIT {

    /**
     * The category of the service's own loggers. application.properties holds
     * it at INFO, and the line of a refusal is DEBUG: the capture lowers it to
     * DEBUG for the calls it captures and restores it afterwards. The
     * categories of the persistence provider and the driver stay at INFO, as
     * application.properties holds them, because they write values at DEBUG.
     */
    private static final String SERVICE_CATEGORY = "ai.kumbuka.worklist";

    private static final String SLUG = "control-field-conformance";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf03");
    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    /** The seven types of the community part of the catalogue, in the order of DEC-0060/C1. */
    private static final List<String> TYPES = List.of("boolean", "number", "date", "text",
        "choice", "ref", "secret_ref");

    private static final String CATALOGUE = "catalogue";
    private static final String NEEDS = "needs";
    private static final String UNCARRIED = "uncarried";
    private static final String VERSIONED = "versioned";

    private static final String MISSING = "CONTRACT_FIELD_MISSING";
    private static final String UNDECLARED = "CONTRACT_FIELD_UNDECLARED";
    private static final String MISTYPED = "CONTRACT_FIELD_MISTYPED";
    private static final String UNENUMERATED = "CONTRACT_VALUE_UNENUMERATED";

    /** A number no answer and no line may carry. */
    private static final String MARKER_NUMBER = "4242.4242424242";

    /** U+1F600, one code point outside the basic plane, two UTF-16 units. */
    private static final String GRINNING = new String(Character.toChars(0x1F600));

    /** Whether the types are declared and in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    private final ControlFieldWire wire = new ControlFieldWire(SLUG);

    /** The text no answer and no line may carry, fresh per test. */
    private String marker;

    /** The code of every refusal a case met, in order, fresh per test. */
    private static final List<String> REFUSED = new CopyOnWriteArrayList<>();

    @BeforeEach
    void aScopeWithTheCatalogueInForce() throws SQLException {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        vocabulary.declareStatus(SCOPE, "doing", 2, true, true, false, false);
        vocabulary.declareStatus(SCOPE, "done", 3, false, false, true, true);
        workstreams.requireDefault(SCOPE);
        if (!inForce) {
            ControlFields.inForce(SLUG, CATALOGUE, catalogue());
            ControlFields.inForce(SLUG, NEEDS, Map.of("schema", List.of(
                    ControlFields.field("need_one", "text", false, true, null),
                    ControlFields.field("need_many", "text", true, true, null)),
                "enumerations", List.of()));
            uncarriedInForce();
            inForce = true;
        }
        marker = "zzmark" + UUID.randomUUID().toString().substring(0, 8);
        REFUSED.clear();
    }

    // =======================================================================
    // The refusal cases of DEC-0060/C5, each on both surfaces
    // =======================================================================

    @Test
    void k01_a_field_the_version_does_not_declare_is_refused_as_undeclared() {
        String undeclared = "zzfield_" + marker;
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                assertRefused(way, "an undeclared field at a first act", wire.act(way, CATALOGUE,
                        "{\"" + undeclared + "\":\"" + marker + "\"}"),
                    UNDECLARED, declaredPaths(), marker, undeclared);
                JsonNode item = taken(way, wire.act(way, CATALOGUE, "{\"one_text\":\"a text\"}"));
                assertRefused(way, "an undeclared field at an update", wire.update(way, item,
                        "{\"one_text\":\"b\",\"" + undeclared + "\":\"" + marker + "\"}"),
                    UNDECLARED, declaredPaths(), marker, undeclared);
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k02_a_value_of_another_type_is_refused_as_mistyped_for_each_type() {
        Map<String, String> wrong = new LinkedHashMap<>();
        wrong.put("one_boolean", "\"" + marker + "-true\"");
        wrong.put("one_number", "\"" + MARKER_NUMBER + "\"");
        wrong.put("one_date", "\"2087-13-31\"");
        wrong.put("one_text", MARKER_NUMBER);
        wrong.put("one_choice", MARKER_NUMBER);
        wrong.put("one_ref", MARKER_NUMBER);
        wrong.put("one_secret_ref", MARKER_NUMBER);
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                for (Map.Entry<String, String> value : wrong.entrySet()) {
                    assertRefused(way, value.getKey() + " = " + value.getValue(),
                        wire.act(way, CATALOGUE, "{\"" + value.getKey() + "\":"
                            + value.getValue() + "}"),
                        MISTYPED, List.of(path(value.getKey())), marker, MARKER_NUMBER,
                        "2087-13-31");
                }
                for (String example : List.of("{\"one_boolean\":\"true\"}",
                        "{\"one_number\":\"0.1\"}", "{\"one_date\":\"2026-13-01\"}",
                        "{\"one_text\":7}")) {
                    assertRefused(way, example, wire.act(way, CATALOGUE, example), MISTYPED,
                        List.of(path(example.substring(2, example.indexOf("\":")))));
                }
            }
            taken(Way.REST, wire.act(Way.REST, CATALOGUE, "{\"one_boolean\":true,"
                + "\"one_number\":0.1,\"one_date\":\"2026-12-01\",\"one_text\":\"7\"}"));
        });
        assertUnlogged(lines, marker, MARKER_NUMBER, "2087-13-31");
    }

    @Test
    void k03_a_missing_required_field_and_an_empty_required_list_are_refused_as_missing() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                assertRefused(way, "the required single field absent", wire.act(way, NEEDS,
                        "{\"need_many\":[\"" + marker + "\"]}"),
                    MISSING, List.of(path("need_one")), marker);
                assertRefused(way, "the required list as []", wire.act(way, NEEDS,
                        "{\"need_one\":\"" + marker + "\",\"need_many\":[]}"),
                    MISSING, List.of(path("need_many")), marker);
                assertRefused(way, "the required list absent", wire.act(way, NEEDS,
                        "{\"need_one\":\"" + marker + "\"}"),
                    MISSING, List.of(path("need_many")), marker);
                JsonNode item = taken(way, wire.act(way, NEEDS,
                    "{\"need_one\":\"a text\",\"need_many\":[\"one element\"]}"));
                assertRefused(way, "the required list written [] by an update",
                    wire.update(way, item, "{\"need_one\":\"" + marker + "\",\"need_many\":[]}"),
                    MISSING, List.of(path("need_many")), marker);
                taken(way, wire.update(way, item, "{\"need_one\":\"another text\"}"));
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k04_a_choice_outside_its_enumeration_is_refused_single_and_in_a_list() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                assertRefused(way, "a single choice", wire.act(way, CATALOGUE,
                        "{\"one_choice\":\"" + marker + "\"}"),
                    UNENUMERATED, List.of(path("one_choice")), marker);
                assertRefused(way, "an element of a list", wire.act(way, CATALOGUE,
                        "{\"many_choice\":[\"low\",\"" + marker + "\"]}"),
                    UNENUMERATED, List.of(path("many_choice")), marker);
            }
            taken(Way.REST, wire.act(Way.REST, CATALOGUE,
                "{\"one_choice\":\"high\",\"many_choice\":[\"low\",\"high\"]}"));
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k05_a_ref_that_is_no_platform_address_is_refused_as_mistyped() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                for (String ref : List.of("https://example.org/x", "document://",
                        "document://a b", "https://example.org/" + marker)) {
                    assertRefused(way, ref, wire.act(way, CATALOGUE,
                            "{\"one_ref\":\"" + ref + "\"}"),
                        MISTYPED, List.of(path("one_ref")), marker, "example.org",
                        "document://a b");
                }
                assertRefused(way, "an element of a list", wire.act(way, CATALOGUE,
                        "{\"many_ref\":[\"document://acme/1\",\"https://example.org/" + marker
                            + "\"]}"),
                    MISTYPED, List.of(path("many_ref")), marker);
            }
            taken(Way.MCP, wire.act(Way.MCP, CATALOGUE,
                "{\"one_ref\":\"document://acme/report/7\"}"));
        });
        assertUnlogged(lines, marker, "example.org", "document://a b");
    }

    @Test
    void k06_a_secret_ref_outside_the_form_of_c8_is_refused_and_the_form_is_taken() {
        String tooLong = marker + "x".repeat(256 - marker.length());
        String longest = "Az09._/:-".repeat(28) + "abc";
        assertThat(tooLong).hasSize(256);
        assertThat(longest).hasSize(255);
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                for (String name : List.of("", tooLong, marker + " x", marker + "@x",
                        marker + "\u00e4")) {
                    assertRefused(way, "[" + name + "]", wire.act(way, CATALOGUE,
                            "{\"one_secret_ref\":\"" + name + "\"}"),
                        MISTYPED, List.of(path("one_secret_ref")), marker);
                }
                for (String name : List.of(longest, "vault:prod/db.password")) {
                    String address = address(taken(way, wire.act(way, CATALOGUE,
                        "{\"one_secret_ref\":\"" + name + "\"}")));
                    assertThat(ControlFieldWire.valueOf(wire.read(way, address),
                            "one_secret_ref").asText())
                        .as("%s is taken and read back as given", name)
                        .isEqualTo(name);
                }
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k07_a_repeated_choice_or_ref_is_refused_and_a_repeated_text_is_kept_in_order() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                assertRefused(way, "a choice twice", wire.act(way, CATALOGUE,
                        "{\"many_choice\":[\"high\",\"low\",\"high\"],\"one_text\":\"" + marker
                            + "\"}"),
                    MISTYPED, List.of(path("many_choice")), marker);
                assertRefused(way, "a ref twice", wire.act(way, CATALOGUE,
                        "{\"many_ref\":[\"document://" + marker + "/1\",\"document://" + marker
                            + "/1\"]}"),
                    MISTYPED, List.of(path("many_ref")), marker);
                String address = address(taken(way, wire.act(way, CATALOGUE,
                    "{\"many_text\":[\"b\",\"a\",\"b\"]}")));
                assertThat(texts(ControlFieldWire.valueOf(wire.read(way, address), "many_text")))
                    .as("a text list takes a value twice, in its order")
                    .containsExactly("b", "a", "b");
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k08_a_text_above_4096_characters_is_refused_and_4096_outside_the_plane_taken() {
        String above = marker + "x".repeat(4097 - marker.length());
        String outside = GRINNING.repeat(4096);
        assertThat(outside.length()).as("8192 UTF-16 units").isEqualTo(8192);
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                assertRefused(way, "4097 characters", wire.act(way, CATALOGUE,
                        "{\"one_text\":\"" + above + "\"}"),
                    MISTYPED, List.of(path("one_text")), marker);
                assertRefused(way, "4097 characters in a list", wire.act(way, CATALOGUE,
                        "{\"many_text\":[\"" + above + "\"]}"),
                    MISTYPED, List.of(path("many_text")), marker);
                String address = address(taken(way, wire.act(way, CATALOGUE,
                    "{\"one_text\":\"" + outside + "\"}")));
                assertThat(ControlFieldWire.valueOf(wire.read(way, address), "one_text").asText()
                        .getBytes(StandardCharsets.UTF_8))
                    .as("4096 characters outside the basic plane are taken and read back byte "
                        + "for byte")
                    .isEqualTo(outside.getBytes(StandardCharsets.UTF_8));
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k09_a_list_for_a_single_field_and_a_single_value_for_a_list_are_refused() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                for (String type : TYPES) {
                    assertRefused(way, "a list for one_" + type, wire.act(way, CATALOGUE,
                            "{\"one_" + type + "\":[\"" + marker + "\"]}"),
                        MISTYPED, List.of(path("one_" + type)), marker);
                    assertRefused(way, "a single value for many_" + type, wire.act(way,
                            CATALOGUE, "{\"many_" + type + "\":\"" + marker + "\"}"),
                        MISTYPED, List.of(path("many_" + type)), marker);
                }
            }
            taken(Way.REST, wire.act(Way.REST, CATALOGUE,
                "{\"one_text\":\"a text\",\"many_text\":[\"a text\"]}"));
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k10_a_field_of_a_type_the_build_does_not_carry_is_refused_at_every_act() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                JsonNode item = taken(way, wire.act(way, UNCARRIED, "{\"plain\":\"a text\"}"));
                Map<String, Long> before = StoreRows.counts();
                for (String value : List.of(
                        "{\"nested\":{\"inner\":\"" + marker + "\"}}",
                        "{\"nested\":\"" + marker + "\"}",
                        "{\"pinned\":\"document://" + marker + "/1\"}",
                        "{\"pinned\":{\"address\":\"document://" + marker
                            + "/1\",\"version\":1}}")) {
                    String field = value.substring(2, value.indexOf("\":"));
                    if (way == Way.REST) {
                        assertRefused(way, "a first act with " + field, wire.act(way, UNCARRIED,
                            value), MISTYPED, List.of(path(field)), marker);
                    }
                    assertRefused(way, "an update with " + field, wire.update(way, item, value),
                        MISTYPED, List.of(path(field)), marker);
                }
                assertThat(StoreRows.counts()).as("no refused act over %s wrote a row", way)
                    .isEqualTo(before);
                JsonNode drafted = wire.draft(UNCARRIED, "{\"nested\":{\"inner\":\"" + marker
                    + "\"},\"pinned\":\"document://" + marker + "/1\"}");
                Map<String, Long> drafts = StoreRows.counts();
                assertRefused(Way.MCP, "the submit of a record and a versioned ref",
                    wire.submit(drafted), MISTYPED, List.of(path("nested")), marker);
                assertThat(StoreRows.counts())
                    .as("the refused submit over MCP wrote no row of any table")
                    .isEqualTo(drafts);
            }
        });
        assertUnlogged(lines, marker);
    }

    @Test
    void k11_a_number_the_store_cannot_hold_is_refused_as_mistyped_and_never_fails() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                JsonNode item = taken(way, wire.act(way, CATALOGUE, "{\"one_number\":1}"));
                for (String number : List.of("1e200000", "1e-20000", "-1e200000")) {
                    if (way == Way.REST) {
                        assertRefused(way, number + " at a first act", wire.act(way, CATALOGUE,
                            "{\"one_number\":" + number + "}"), MISTYPED,
                            List.of(path("one_number")), number);
                    }
                    assertRefused(way, number + " at an update", wire.update(way, item,
                            "{\"one_number\":" + number + "}"), MISTYPED,
                        List.of(path("one_number")), number);
                }
                assertRefused(way, "in a list", wire.update(way, item,
                        "{\"many_number\":[1,1e200000]}"),
                    MISTYPED, List.of(path("many_number")), "1e200000");
            }
            taken(Way.REST, wire.act(Way.REST, CATALOGUE, "{\"one_number\":1e3}"));
        });
        assertUnlogged(lines, "1e200000", "1e-20000");
    }

    @Test
    void k12_a_list_above_1000_elements_is_refused_and_one_of_1000_taken() {
        List<String> lines = captured(() -> {
            for (Way way : Way.values()) {
                for (String field : List.of("many_text", "many_number")) {
                    String above = "{\"" + field + "\":" + elements(field, 1_001) + "}";
                    // Over MCP the draft the submit acts on is written first, unchecked.
                    JsonNode drafted = way == Way.MCP ? wire.draft(CATALOGUE, above) : null;
                    Map<String, Long> before = StoreRows.counts();
                    assertRefused(way, "1,001 elements of " + field + " at a first act",
                        drafted == null ? wire.act(way, CATALOGUE, above) : wire.submit(drafted),
                        MISTYPED, List.of(path(field)), marker, MARKER_NUMBER);
                    assertThat(StoreRows.counts())
                        .as("the refused first act over %s wrote no row of any table", way)
                        .isEqualTo(before);

                    JsonNode item = taken(way, wire.act(way, CATALOGUE,
                        "{\"" + field + "\":" + elements(field, 1_000) + "}"));
                    assertThat(ControlFieldWire.valueOf(wire.read(way, address(item)), field)
                            .size())
                        .as("1,000 elements of %s are taken at a first act over %s and read "
                            + "back as 1,000", field, way)
                        .isEqualTo(1_000);

                    before = StoreRows.counts();
                    assertRefused(way, "1,001 elements of " + field + " at an update",
                        wire.update(way, item, "{\"" + field + "\":" + elements(field, 1_001)
                            + "}"),
                        MISTYPED, List.of(path(field)), marker, MARKER_NUMBER);
                    assertThat(StoreRows.counts())
                        .as("the refused update over %s wrote no row of any table", way)
                        .isEqualTo(before);
                }
            }
        });
        assertUnlogged(lines, marker, MARKER_NUMBER);
    }

    // =======================================================================
    // The version of the item (DEC-0060/C5, DEC-0056/C8)
    // =======================================================================

    @Test
    void k13_a_later_act_is_checked_against_the_version_of_the_item_not_the_one_in_force() {
        ControlFields.inForce(SLUG, VERSIONED, Map.of("schema", List.of(
            ControlFields.field("note", "text", false, false, null)), "enumerations", List.of()));
        Map<Way, JsonNode> before = new LinkedHashMap<>();
        for (Way way : Way.values()) {
            before.put(way, taken(way, wire.act(way, VERSIONED, "{\"note\":\"under one\"}")));
        }
        Response defined = ControlFields.define(SLUG, VERSIONED, Map.of("schema", List.of(
                ControlFields.field("note", "text", false, false, null),
                ControlFields.field("added", "text", false, false, null)),
            "enumerations", List.of()));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        Response activated = ControlFields.activate(SLUG, VERSIONED, 2);
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);

        for (Way way : Way.values()) {
            JsonNode old = before.get(way);
            assertThat(wire.read(way, address(old)).path("fields").path("schema_version").asInt())
                .as("the item written under version 1 keeps it over %s", way).isEqualTo(1);
            assertRefused(way, "the field of version 2 on the item of version 1",
                wire.update(way, old, "{\"added\":\"" + marker + "\"}"), UNDECLARED,
                List.of(path("note")), marker);

            JsonNode later = taken(way, wire.act(way, VERSIONED,
                "{\"note\":\"under two\",\"added\":\"a value\"}"));
            JsonNode read = wire.read(way, address(later));
            assertThat(read.path("fields").path("schema_version").asInt())
                .as("a new item over %s takes the version in force", way).isEqualTo(2);
            assertThat(ControlFieldWire.valueOf(read, "added").asText()).isEqualTo("a value");
        }
    }

    // =======================================================================
    // Exact numbers and texts as sent (DEC-0060/C7, C12; REA-0026 D9, D23)
    // =======================================================================

    @Test
    void k14_a_number_written_through_rest_and_mcp_reads_back_as_the_same_json_literal() {
        for (Way written : Way.values()) {
            for (String number : List.of("0.1", "0.2", "123456789012345678901234567890",
                    "0.123456789012345678901234567890", "1.50")) {
                String address = address(taken(written, wire.act(written, CATALOGUE,
                    "{\"one_number\":" + number + ",\"many_number\":[" + number + ",0.10,3]}")));
                for (Way read : Way.values()) {
                    String raw = wire.raw(read, address);
                    assertThat(ControlFieldWire.literal(raw, "one_number"))
                        .as("%s written over %s, read over %s", number, written, read)
                        .isEqualTo(number);
                    assertThat(ControlFieldWire.literal(raw, "many_number"))
                        .as("the list of %s written over %s, read over %s", number, written,
                            read)
                        .isEqualTo("[" + number + ",0.10,3]");
                }
            }
            Response act = wire.act(written, CATALOGUE, "{\"one_number\":1e3}");
            String answered = ControlFieldWire.text(act);
            String address = address(taken(written, act));
            assertThat(ControlFieldWire.literal(answered, "one_number"))
                .as("the answer of the act over %s carries 1e3 without an exponent", written)
                .isEqualTo("1000");
            for (Way read : Way.values()) {
                assertThat(ControlFieldWire.literal(wire.raw(read, address), "one_number"))
                    .as("1e3 written over %s, read over %s, without an exponent", written, read)
                    .isEqualTo("1000");
            }
        }
    }

    @Test
    void k15_a_text_reads_back_exactly_as_it_was_sent_and_is_stored_so() throws SQLException {
        String sent = "e\u0301 \"quoted\"\\\nnext";
        String json = "\"e\u0301 \\\"quoted\\\"\\\\\\nnext\"";
        String outside = GRINNING.repeat(4096);
        for (Way way : Way.values()) {
            JsonNode item = taken(way, wire.act(way, CATALOGUE,
                "{\"one_text\":" + json + ",\"many_text\":[" + json + ",\"" + outside + "\"]}"));
            for (Way read : Way.values()) {
                JsonNode answered = wire.read(read, address(item));
                assertThat(ControlFieldWire.valueOf(answered, "one_text").asText()
                        .getBytes(StandardCharsets.UTF_8))
                    .as("over %s, read over %s: the text as sent, not normalised", way, read)
                    .isEqualTo(sent.getBytes(StandardCharsets.UTF_8));
                assertThat(texts(ControlFieldWire.valueOf(answered, "many_text")))
                    .containsExactly(sent, outside);
            }
            assertThat(storedTexts(item.path("fields").path("id").asText(), "one_text"))
                .as("the store holds the two code points e and U+0301, not their composition")
                .containsExactly(sent)
                .doesNotContain("\u00e9 \"quoted\"\\\nnext");
        }
    }

    // =======================================================================
    // Lists (DEC-0060/C2, C3; REA-0026 D4, D22; DEC-0056/C10)
    // =======================================================================

    @Test
    void k16_a_list_of_each_type_reads_back_in_its_order_an_empty_one_as_empty() {
        Map<String, String> lists = threeOfEach();
        StringBuilder values = new StringBuilder("{");
        lists.forEach((field, list) -> values.append('"').append(field).append("\":")
            .append(list).append(','));
        values.setCharAt(values.length() - 1, '}');
        for (Way way : Way.values()) {
            String address = address(taken(way, wire.act(way, CATALOGUE, values.toString())));
            String raw = wire.raw(way, address);
            lists.forEach((field, list) -> assertThat(ControlFieldWire.literal(raw, field))
                .as("%s over %s, in the order given", field, way)
                .isEqualTo(list));

            for (String type : TYPES) {
                String empty = address(taken(way, wire.act(way, CATALOGUE,
                    "{\"many_" + type + "\":[]}")));
                JsonNode answered = wire.read(way, empty);
                assertThat(ControlFieldWire.valueOf(answered, "many_" + type).isArray()
                        && ControlFieldWire.valueOf(answered, "many_" + type).isEmpty())
                    .as("an empty %s list over %s reads as []", type, way).isTrue();
                List<String> names = new ArrayList<>();
                answered.path("fields").path("values").fieldNames().forEachRemaining(names::add);
                assertThat(names).as("a field never written is absent, the empty one is there")
                    .containsExactly("many_" + type);
            }
        }
    }

    @Test
    void k17_the_members_in_force_are_replaced_as_a_set_by_the_act_that_writes_the_list()
            throws SQLException {
        for (Way way : Way.values()) {
            JsonNode item = taken(way, wire.act(way, CATALOGUE,
                "{\"many_text\":[\"c\",\"a\",\"b\"],\"many_choice\":[\"high\",\"low\"]}"));
            String id = item.path("fields").path("id").asText();
            long number = item.path("fields").path("number").asLong();
            assertThat(members(id, "many_text"))
                .as("after the first act over %s, the elements of its list, with the copies", way)
                .containsExactly(member(0, "c", number, "many_text"),
                    member(1, "a", number, "many_text"), member(2, "b", number, "many_text"));
            assertThat(members(id, "many_choice")).as("a choice list has its two members")
                .hasSize(2);

            item = taken(way, wire.update(way, item,
                "{\"many_text\":[\"x\",\"y\"],\"many_number\":[0.1,2.50]}"));
            assertThat(members(id, "many_text"))
                .as("after an update over %s, the list it wrote alone", way)
                .containsExactly(member(0, "x", number, "many_text"),
                    member(1, "y", number, "many_text"));
            assertThat(members(id, "many_number")).extracting(m -> m.split(" ")[2])
                .containsExactly("0.1", "2.50");
            assertThat(members(id, "many_choice"))
                .as("a list the update did not write keeps its members").hasSize(2);

            item = taken(way, wire.update(way, item, "{\"many_text\":[\"z\"]}"));
            assertThat(members(id, "many_text"))
                .as("after a second update with another list, only its elements")
                .containsExactly(member(0, "z", number, "many_text"));

            taken(way, wire.update(way, item, "{\"many_text\":[]}"));
            assertThat(members(id, "many_text"))
                .as("after an update with [] no member stands").isEmpty();
            for (Way read : Way.values()) {
                assertThat(ControlFieldWire.literal(wire.raw(read, address(item)), "many_text"))
                    .as("and the list in force reads as [] over %s", read).isEqualTo("[]");
            }
        }
    }

    // =======================================================================
    // A single field of each remaining type (DEC-0060/C1, C2)
    // =======================================================================

    @Test
    void k18_a_single_boolean_written_through_rest_and_mcp_reads_back_as_sent() {
        assertSingleReadsBackAsSent("one_boolean", "true", "false");
    }

    @Test
    void k19_a_single_date_written_through_rest_and_mcp_reads_back_as_sent() {
        assertSingleReadsBackAsSent("one_date", "\"2026-12-10\"", "\"2024-02-29\"");
    }

    @Test
    void k20_a_single_choice_written_through_rest_and_mcp_reads_back_as_sent() {
        assertSingleReadsBackAsSent("one_choice", "\"low\"", "\"high\"");
    }

    @Test
    void k21_a_single_ref_written_through_rest_and_mcp_reads_back_as_sent() {
        assertSingleReadsBackAsSent("one_ref", "\"document://acme/report/7\"",
            "\"worklist://acme/item/12\"");
    }

    /**
     * Each literal, written as the single field over each surface by a first
     * act, is read back over each surface as the same JSON literal; the last
     * one is written again by an update and read back so.
     */
    private void assertSingleReadsBackAsSent(String field, String... literals) {
        for (Way written : Way.values()) {
            JsonNode item = null;
            for (String literal : literals) {
                item = taken(written, wire.act(written, CATALOGUE,
                    "{\"" + field + "\":" + literal + "}"));
                for (Way read : Way.values()) {
                    assertThat(ControlFieldWire.literal(wire.raw(read, address(item)), field))
                        .as("%s = %s written over %s, read over %s", field, literal, written,
                            read)
                        .isEqualTo(literal);
                }
            }
            String first = literals[0];
            item = taken(written, wire.update(written, item, "{\"" + field + "\":" + first
                + "}"));
            for (Way read : Way.values()) {
                assertThat(ControlFieldWire.literal(wire.raw(read, address(item)), field))
                    .as("%s = %s written by an update over %s, read over %s", field, first,
                        written, read)
                    .isEqualTo(first);
            }
        }
    }

    // =======================================================================
    // Mechanics
    // =======================================================================

    /** The answer of a call that was taken: the item. */
    private static JsonNode taken(Way way, Response response) {
        return ControlFieldWire.taken(way, response);
    }

    private static String address(JsonNode item) {
        return item.path("address").asText();
    }

    /**
     * A refusal by its code and the paths it names under {@code
     * data.offenders} -- for an undeclared field the paths of the fields the
     * version declares, among them -- and none of the values given anywhere in
     * the answer.
     */
    private static void assertRefused(Way way, String what, Response response, String code,
                                      List<String> paths, String... values) {
        String body = ControlFieldWire.text(response);
        JsonNode refusal = ControlFieldWire.refusal(way, response);
        assertThat(refusal.path("reason").asText())
            .as("%s over %s is refused by its code: %s", what, way, body)
            .isEqualTo(code);
        REFUSED.add(code);
        List<String> named = new ArrayList<>();
        refusal.path("data").path("offenders").forEach(path -> named.add(path.asText()));
        if (UNDECLARED.equals(code)) {
            assertThat(named).as("naming the fields the version declares: %s", body)
                .containsAll(paths);
        } else {
            assertThat(named).as("naming the field by its path: %s", body)
                .containsExactlyElementsOf(paths);
        }
        for (String value : values) {
            assertThat(body).as("%s over %s carries no value sent", what, way)
                .doesNotContain(value);
        }
    }

    /** The paths of every field the catalogue declares, in its order. */
    private static List<String> declaredPaths() {
        List<String> paths = new ArrayList<>();
        for (String prefix : List.of("one_", "many_")) {
            TYPES.forEach(type -> paths.add(path(prefix + type)));
        }
        return paths;
    }

    private static String path(String field) {
        return "fields.values." + field;
    }

    private static List<String> texts(JsonNode list) {
        List<String> texts = new ArrayList<>();
        list.forEach(element -> texts.add(element.asText()));
        return texts;
    }

    /**
     * A list of the field given as raw JSON, of the length given: texts that
     * carry the marker, or numbers that are the marker number.
     */
    private String elements(String field, int length) {
        List<String> elements = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            elements.add("many_text".equals(field) ? "\"" + marker + "-" + i + "\""
                : MARKER_NUMBER);
        }
        return "[" + String.join(",", elements) + "]";
    }

    /** Three elements of each type, as raw JSON, by field. */
    private static Map<String, String> threeOfEach() {
        Map<String, String> lists = new LinkedHashMap<>();
        lists.put("many_boolean", "[true,false,true]");
        lists.put("many_number", "[3,0.1,2.50]");
        lists.put("many_date", "[\"2026-12-10\",\"2026-01-31\",\"2025-06-01\"]");
        lists.put("many_text", "[\"c\",\"a\",\"b\"]");
        lists.put("many_choice", "[\"high\",\"low\",\"mid\"]");
        lists.put("many_ref", "[\"document://acme/3\",\"document://acme/item/1\","
            + "\"document://acme/review/2.1\"]");
        lists.put("many_secret_ref", "[\"vault:b\",\"vault:a\",\"env/c\"]");
        return lists;
    }

    // =======================================================================
    // The fixture
    // =======================================================================

    /** The version of the catalogue: each type single and marked many, all optional. */
    private static Map<String, Object> catalogue() {
        List<Map<String, Object>> schema = new ArrayList<>();
        for (String prefix : List.of("one_", "many_")) {
            for (String type : TYPES) {
                schema.add(ControlFields.field(prefix + type, type, "many_".equals(prefix), false,
                    "choice".equals(type) ? "level" : null));
            }
        }
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", schema);
        version.put("enumerations", List.of(Map.of("name", "level",
            "values", List.of("low", "mid", "high"))));
        return version;
    }

    /**
     * Declares the type {@code uncarried}, defines a version with the text
     * {@code plain}, plants the fields {@code nested} of the type record and
     * {@code pinned} of the type versioned_ref into that draft under the
     * service's role, past {@code define}, which refuses both, and puts the
     * version in force.
     */
    private static void uncarriedInForce() throws SQLException {
        Response declared = ControlFields.declare(SLUG, UNCARRIED);
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
        Response defined = ControlFields.define(SLUG, UNCARRIED, Map.of(
            "schema", List.of(ControlFields.field("plain", "text", false, false, null)),
            "enumerations", List.of()));
        assertThat(defined.statusCode()).as(defined.asString()).isEqualTo(200);
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("""
                    INSERT INTO worklist.control_field
                        (tenant_id, scope_id, definition_version_id, name, type, many, required)
                    SELECT v.tenant_id, v.scope_id, v.id, f.name, f.type, false, false
                      FROM worklist.type_schema_version v
                      JOIN worklist.item_type t ON t.id = v.item_type_id
                     CROSS JOIN (VALUES ('nested', 'record'), ('pinned', 'versioned_ref'))
                           AS f (name, type)
                     WHERE v.scope_id = ? AND t.name = ? AND v.version = 1
                    """)) {
                st.setObject(1, SCOPE);
                st.setString(2, UNCARRIED);
                assertThat(st.executeUpdate()).as("the two fields were planted").isEqualTo(2);
            }
            c.commit();
        }
        Response activated = ControlFields.activate(SLUG, UNCARRIED, 1);
        assertThat(activated.statusCode()).as(activated.asString()).isEqualTo(200);
    }

    // =======================================================================
    // The store, under the runtime role
    // =======================================================================

    /** A member as {@link #members} answers it, of the type catalogue. */
    private static String member(int ordinal, String value, long number, String field)
            throws SQLException {
        return ordinal + " text " + value + " " + catalogueTypeId() + " " + number + " " + field;
    }

    /**
     * The members in force of a field of an item, as the runtime role reads
     * them under the bound tenant, each as {@code ordinal type value type-id
     * number field}.
     */
    private static List<String> members(String itemId, String field) throws SQLException {
        List<String> members = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT ordinal, value_type, "
                    + "coalesce(boolean_value::text, number_value::text, date_value::text, "
                    + "text_value, choice_value_id::text) AS value, item_type_id, item_number, "
                    + "field_name FROM worklist.item_field_member "
                    + "WHERE item_id = ?::uuid AND field_name = ? ORDER BY ordinal")) {
                st.setString(1, itemId);
                st.setString(2, field);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        members.add(rs.getInt(1) + " " + rs.getString(2) + " " + rs.getString(3)
                            + " " + rs.getLong(4) + " " + rs.getLong(5) + " " + rs.getString(6));
                    }
                }
            }
            c.rollback();
        }
        return members;
    }

    /** The texts the store holds of a single field of an item, act by act. */
    private static List<String> storedTexts(String itemId, String field) throws SQLException {
        List<String> texts = new ArrayList<>();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT v.text_value "
                    + "FROM worklist.field_value v "
                    + "JOIN worklist.item_act a ON a.id = v.act_id "
                    + "JOIN worklist.control_field f ON f.id = v.control_field_id "
                    + "WHERE a.item_id = ?::uuid AND f.name = ? ORDER BY a.id")) {
                st.setString(1, itemId);
                st.setString(2, field);
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        texts.add(rs.getString(1));
                    }
                }
            }
            c.rollback();
        }
        return texts;
    }

    private static long catalogueTypeId() throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement("SELECT id FROM worklist.item_type "
                    + "WHERE scope_id = ? AND name = ?")) {
                st.setObject(1, SCOPE);
                st.setString(2, CATALOGUE);
                try (ResultSet rs = st.executeQuery()) {
                    assertThat(rs.next()).as("the type catalogue is declared").isTrue();
                    long id = rs.getLong(1);
                    c.rollback();
                    return id;
                }
            }
        }
    }

    // =======================================================================
    // The log
    // =======================================================================

    /**
     * Every line any logger writes while the calls run, with the text of what
     * it was thrown with: the service's own at DEBUG and above, where the line
     * of a refusal stands, and every other at the level its category is
     * configured at.
     */
    private static List<String> captured(Runnable calls) {
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord logged) {
                lines.add(logged.getLoggerName() + " "
                    + (logged instanceof ExtLogRecord ext ? ext.getFormattedMessage()
                        : String.valueOf(logged.getMessage()))
                    + (logged.getThrown() == null ? "" : " " + logged.getThrown()));
            }

            @Override
            public void flush() {
                // nothing buffered
            }

            @Override
            public void close() {
                // nothing held
            }
        };
        Logger root = Logger.getLogger("");
        Logger service = Logger.getLogger(SERVICE_CATEGORY);
        Level rootBefore = root.getLevel();
        Level serviceBefore = service.getLevel();
        capture.setLevel(Level.ALL);
        root.addHandler(capture);
        root.setLevel(Level.ALL);
        service.setLevel(Level.FINE);
        try {
            calls.run();
        } finally {
            service.setLevel(serviceBefore);
            root.setLevel(rootBefore);
            root.removeHandler(capture);
        }
        return List.copyOf(lines);
    }

    /**
     * The capture saw the line of every refusal the case met, by its code, and
     * no captured line carries a value sent: the absence of a value is asserted
     * only of a capture that is shown to hold the refusals' own lines.
     */
    private static void assertUnlogged(List<String> lines, String... values) {
        assertThat(lines).as("the capture saw the lines of the calls, so its silence on the "
            + "values below is no capture that saw nothing").isNotEmpty();
        assertThat(REFUSED).as("the case met refusals").isNotEmpty();
        for (String code : REFUSED) {
            assertThat(lines).as("the capture saw the service's line of the refusal, "
                    + "\"refusal: %s\"", code)
                .anyMatch(line -> line.contains("refusal: " + code));
        }
        for (String value : values) {
            assertThat(lines).as("no log line carries a value sent")
                .noneMatch(line -> line.contains(value));
        }
    }
}

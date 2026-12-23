/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.ControlFields;
import ai.kumbuka.worklist.surface.SurfaceFixture;
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;
import org.jboss.logging.Logger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The plan of a listing sorted by a control field reads the values in force
 * by the same indexes with the binding of the sort to the declarations the
 * listing was admitted with as without it: asked about the two statements the
 * service issues for a page sorted by a field -- the items with a value, and
 * those without one -- as the runtime role {@code kumbuka_worklist} with the
 * tenant bound and row level security forced, the plan of each statement as
 * recorded and the plan of the same statement with its condition {@code
 * control_field_id IN (...)} taken out, which is the statement as it stood
 * before that condition, scan the same indexes of {@code item_field_value} in
 * the same order. The indexes of the other tables are logged beside them and
 * not compared: measured on these rows, the binding moves the read of the
 * declaring field from one unique index of {@code control_field} to another.
 *
 * <p>The rows: one item type with two optional numbers, {@code rank} and
 * {@code weight}; 100,000 items planted by SQL as the container's superuser,
 * copies of an item taken in through the service, each with its intake act; a
 * value in force of {@code weight} on every item, and of {@code rank} on two of
 * every three, its value the number of the item modulo 997. The statistics of
 * every table written follow.
 *
 * <p>The statements are the ones Hibernate prepares for the first page of 50
 * of {@code sort=fields.rank}, recorded by {@link RecordedStatements} on two
 * items, one with a value and one without, so that the page reads both parts;
 * each is handed to {@code EXPLAIN (FORMAT JSON)} as a prepared statement
 * whose parameters take the value of the column they are compared with.
 *
 * <p>The indexes each plan scans are logged and written under {@code
 * target/field-sort-plans}.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class FieldSortPlanIT {

    private static final Logger LOG = Logger.getLogger(FieldSortPlanIT.class);

    private static final String SLUG = "plan-field-sort";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf43");
    private static final String TYPE = "ranked";
    private static final int OBJECTS = 100_000;
    private static final long FIRST_PLANTED = 100_000;
    private static final int PAGE = 50;

    /** The instant the planted item {@code g} is created at, a minute after the one before. */
    private static final String PLANTED_AT =
        "timestamptz '2026-01-01 00:00:00+00' + g * interval '1 minute'";

    /** The binding of the sort to its declarations, as Hibernate writes it. */
    private static final Pattern BINDING = Pattern.compile(
        "\\s+and\\s+\\w+\\.control_field_id\\s+in\\s*\\(\\s*\\?\\s*\\)", Pattern.CASE_INSENSITIVE);

    /** The column a parameter is compared with: the text before it. */
    private static final Pattern COMPARED = Pattern.compile("\\.(\\w+)\\s*=\\s*$");
    private static final Pattern LISTED = Pattern.compile("\\.(\\w+)\\s+in\\s*\\(\\s*$");
    private static final Pattern BOUND = Pattern.compile("(fetch first|limit)\\s*$");

    /** The comparison of a value in force by the name of its field. */
    private static final Pattern NAMED = Pattern.compile("\\.field_name\\s*=\\s*\\?");

    /** The first table a statement reads. */
    private static final Pattern MAIN_TABLE = Pattern.compile("\\bfrom\\s+worklist\\.(\\w+)\\s");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The two statements and the fields of the type, once for the class. */
    private static @Nullable Staged staged;

    /** Whether the staging was begun, so that a failed one is not begun again. */
    private static boolean begun;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;

    /** The statements of the two parts of the page, and the planted version and fields. */
    private record Staged(String valued, String unvalued, long type, long version, long rank) {
    }

    @BeforeEach
    void stage() throws Exception {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        if (!begun) {
            begun = true;
            staged = staging();
        }
    }

    @Test
    void the_items_with_a_value_are_read_by_the_same_indexes_as_before_the_binding() {
        assertSamePlan("valued", current().valued());
    }

    @Test
    void the_items_without_a_value_are_read_by_the_same_indexes_as_before_the_binding() {
        assertSamePlan("unvalued", current().unvalued());
    }

    private void assertSamePlan(String part, String bound) {
        Matcher binding = BINDING.matcher(bound);
        assertThat(binding.find()).as("the statement of %s binds the sort: %s", part, bound)
            .isTrue();
        String before = binding.replaceFirst("");
        assertThat(BINDING.matcher(before).find())
            .as("the statement of %s binds the sort once", part).isFalse();

        List<String> withBinding = scanned(plan(part + "-bound", bound));
        List<String> without = scanned(plan(part + "-before", before));
        LOG.infof("The page of %s scans %s, and %s without the binding", part, withBinding,
            without);
        List<String> ofValues = indexesOf("item_field_value");
        List<String> valuesBound = withBinding.stream().filter(ofValues::contains).toList();
        List<String> valuesBefore = without.stream().filter(ofValues::contains).toList();
        assertThat(valuesBound)
            .as("the part %s reads the values in force by an index: %s", part, withBinding)
            .isNotEmpty();
        assertThat(valuesBound)
            .as("the part %s reads the values in force by the indexes it read them by before "
                + "the binding: %s, before %s", part, withBinding, without)
            .containsExactlyElementsOf(valuesBefore);
    }

    // -----------------------------------------------------------------------
    // The staging
    // -----------------------------------------------------------------------

    private static Staged current() {
        assertThat(staged).as("the staging ran").isNotNull();
        return staged;
    }

    private Staged staging() throws Exception {
        for (String view : Selector.VIEWS) {
            selectors.open(SCOPE, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(SCOPE, "open", 1, true, false, false, false);
        workstreams.requireDefault(SCOPE);
        ControlFields.inForce(SLUG, TYPE, Schemas.version(Schemas.optional("rank", "number"),
            Schemas.optional("weight", "number")));
        intake(Map.of("rank", 1, "weight", 1));
        intake(Map.of("weight", 2));

        RecordedStatements.start();
        Response page = given().queryParam("sort", "fields.rank").queryParam("page_size", PAGE)
            .get("/api/" + SLUG + "/" + Selector.ITEM);
        List<String> statements = RecordedStatements.stop();
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        assertThat(page.jsonPath().getList("objects")).as("both items, one in each part")
            .hasSize(2);
        List<String> valued = statements.stream()
            .filter(sql -> "item_field_value".equals(mainTable(sql)) && sorted(sql)).toList();
        List<String> unvalued = statements.stream()
            .filter(sql -> "item".equals(mainTable(sql)) && sorted(sql)
                && sql.toLowerCase(Locale.ROOT).contains("not exists")).toList();
        assertThat(valued).as("the statement of the items with a value: %s", statements)
            .hasSize(1);
        assertThat(unvalued).as("the statement of the items without one: %s", statements)
            .hasSize(1);

        long type;
        long version;
        long rank;
        long weight;
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant());
            type = single(c, "SELECT id FROM worklist.item_type WHERE scope_id = '" + SCOPE
                + "' AND name = '" + TYPE + "'");
            version = single(c, "SELECT id FROM worklist.type_schema_version WHERE "
                + "item_type_id = " + type + " AND state = 'active'");
            rank = single(c, "SELECT id FROM worklist.control_field WHERE "
                + "definition_version_id = " + version + " AND name = 'rank'");
            weight = single(c, "SELECT id FROM worklist.control_field WHERE "
                + "definition_version_id = " + version + " AND name = 'weight'");
            c.rollback();
        }
        plant(version, rank, weight);
        return new Staged(valued.get(0), unvalued.get(0), type, version, rank);
    }

    private static void intake(Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "recorded", "type", TYPE, "values", values))
            .post("/api/" + SLUG + "/" + Selector.ITEM + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    /**
     * Plants the items, their intake acts, the values those acts wrote and the
     * values in force: {@code weight} on every item, {@code rank} on two of
     * every three.
     */
    private static void plant(long version, long rank, long weight) throws SQLException {
        String t = "'" + tenant() + "'::uuid";
        String s = "'" + SCOPE + "'::uuid";
        String ofScope = " i.tenant_id = " + t + " AND i.scope_id = " + s
            + " AND i.number > " + FIRST_PLANTED;
        String fields = "(VALUES (" + rank + "::bigint, 'rank'), (" + weight + "::bigint, "
            + "'weight')) AS f(control_field_id, name)";
        String valuedHere = "(f.name = 'weight' OR i.number % 3 <> 0)";
        try (Connection c = Db.asAdmin(); Statement st = c.createStatement()) {
            List<String> columns = itemColumns(c);
            st.execute("INSERT INTO worklist.item (" + String.join(", ", columns) + ") SELECT "
                + columns.stream().map(column -> switch (column) {
                    case "id" -> "gen_random_uuid()";
                    case "number" -> FIRST_PLANTED + " + g";
                    case "created_at", "changed_at" -> PLANTED_AT;
                    case "conflict_token" -> "to_char((" + PLANTED_AT
                        + ") AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')";
                    default -> "t." + column;
                }).collect(Collectors.joining(", "))
                + " FROM worklist.item t, generate_series(1, " + OBJECTS + ") g "
                + "WHERE t.tenant_id = " + t + " AND t.scope_id = " + s
                + " AND t.type_schema_version_id = " + version
                + " AND t.number = (SELECT min(number) FROM worklist.item WHERE tenant_id = " + t
                + " AND scope_id = " + s + " AND type_schema_version_id = " + version + ")");
            st.execute("ANALYZE worklist.item");
            st.execute("INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, "
                + "actor_subject, path, at) SELECT i.tenant_id, i.scope_id, i.id, 'intake', "
                + "'planted', 'interface', i.created_at FROM worklist.item i WHERE" + ofScope);
            st.execute("ANALYZE worklist.item_act");
            st.execute("INSERT INTO worklist.field_value (tenant_id, scope_id, act_id, "
                + "control_field_id, value_type, number_value) SELECT a.tenant_id, a.scope_id, "
                + "a.id, f.control_field_id, 'number', i.number % 997 "
                + "FROM worklist.item i JOIN worklist.item_act a ON a.tenant_id = i.tenant_id "
                + "AND a.item_id = i.id CROSS JOIN " + fields + " WHERE" + ofScope
                + " AND " + valuedHere);
            st.execute("ANALYZE worklist.field_value");
            st.execute("INSERT INTO worklist.item_field_value (tenant_id, scope_id, item_id, "
                + "control_field_id, field_value_id, act_id, number_value, item_type_id, "
                + "item_number, field_name) SELECT i.tenant_id, i.scope_id, i.id, "
                + "v.control_field_id, v.id, a.id, v.number_value, i.item_type_id, i.number, "
                + "f.name FROM worklist.item i JOIN worklist.item_act a "
                + "ON a.tenant_id = i.tenant_id AND a.item_id = i.id "
                + "JOIN worklist.field_value v ON v.tenant_id = a.tenant_id AND v.act_id = a.id "
                + "JOIN " + fields + " ON f.control_field_id = v.control_field_id WHERE"
                + ofScope);
            st.execute("ANALYZE worklist.item_field_value");
            c.commit();
        }
        assertThat(count("SELECT count(*) FROM worklist.item i WHERE" + ofScope))
            .as("the planted items").isEqualTo(OBJECTS);
        assertThat(count("SELECT count(*) FROM worklist.item_field_value v JOIN worklist.item i "
            + "ON i.id = v.item_id WHERE" + ofScope + " AND v.control_field_id = " + rank))
            .as("two of every three planted items hold a rank")
            .isEqualTo(OBJECTS - OBJECTS / 3);
    }

    /** The columns of an item a copy writes: every column that is not generated. */
    private static List<String> itemColumns(Connection c) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT "
                + "column_name FROM information_schema.columns WHERE table_schema = 'worklist' "
                + "AND table_name = 'item' AND is_identity = 'NO' AND is_generated = 'NEVER' "
                + "ORDER BY ordinal_position")) {
            while (rs.next()) {
                columns.add(rs.getString(1));
            }
        }
        return List.copyOf(columns);
    }

    // -----------------------------------------------------------------------
    // The plan
    // -----------------------------------------------------------------------

    /** Whether a statement compares the field by its name and orders: a part of the page. */
    private static boolean sorted(String sql) {
        String lower = sql.toLowerCase(Locale.ROOT);
        return NAMED.matcher(lower).find() && lower.contains(" order by ");
    }

    private static @Nullable String mainTable(String sql) {
        Matcher main = MAIN_TABLE.matcher(sql.toLowerCase(Locale.ROOT));
        return main.find() ? main.group(1) : null;
    }

    /** The plan of a statement, each parameter given the value of its column. */
    private static JsonNode plan(String name, String sql) {
        Staged at = current();
        Map<String, String> constants = new LinkedHashMap<>();
        constants.put("tenant_id", "'" + tenant() + "'::uuid");
        constants.put("scope_id", "'" + SCOPE + "'::uuid");
        constants.put("type_schema_version_id", String.valueOf(at.version()));
        constants.put("item_type_id", String.valueOf(at.type()));
        constants.put("field_name", "'rank'");
        constants.put("control_field_id", String.valueOf(at.rank()));

        StringBuilder numbered = new StringBuilder();
        List<String> literals = new ArrayList<>();
        for (int i = 0; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (ch != '?') {
                numbered.append(ch);
                continue;
            }
            String before = sql.substring(Math.max(0, i - 60), i).toLowerCase(Locale.ROOT);
            Matcher compared = COMPARED.matcher(before);
            Matcher listed = LISTED.matcher(before);
            String literal;
            if (BOUND.matcher(before).find()) {
                literal = String.valueOf(PAGE + 1);
            } else if (compared.find() && constants.containsKey(compared.group(1))) {
                literal = constants.get(compared.group(1));
            } else if (listed.find() && constants.containsKey(listed.group(1))) {
                literal = constants.get(listed.group(1));
            } else {
                throw new AssertionError("no value for the parameter after '" + before
                    + "' in " + sql);
            }
            literals.add(literal);
            numbered.append('$').append(literals.size());
        }
        try (Connection c = Db.asService(); Statement s = c.createStatement()) {
            try {
                Db.bindTenant(c, tenant());
                s.execute("SET plan_cache_mode = force_custom_plan");
                s.execute("PREPARE sorted_page AS " + numbered);
                try (ResultSet rs = s.executeQuery("EXPLAIN (FORMAT JSON) EXECUTE sorted_page("
                        + String.join(", ", literals) + ")")) {
                    rs.next();
                    String plan = rs.getString(1);
                    keepPlan(name, numbered + "\n\n" + plan);
                    return JSON.readTree(plan).get(0).get("Plan");
                }
            } finally {
                c.rollback();
            }
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("the plan could not be read: " + numbered, e);
        }
    }

    private static void keepPlan(String name, String text) throws IOException {
        Path plans = Path.of("target", "field-sort-plans");
        Files.createDirectories(plans);
        Files.writeString(plans.resolve(name + ".txt"), text);
    }

    /** The names of the indexes a plan scans, by any kind of scan, in the order of the plan. */
    private static List<String> scanned(JsonNode plan) {
        List<String> names = new ArrayList<>();
        collect(plan, names);
        return names;
    }

    private static void collect(JsonNode node, List<String> names) {
        if (node.path("Node Type").asText().contains("Index") && node.has("Index Name")) {
            names.add(node.path("Index Name").asText());
        }
        for (JsonNode child : node.path("Plans")) {
            collect(child, names);
        }
    }

    /** The names of the indexes of a table of the store. */
    private static List<String> indexesOf(String table) {
        List<String> names = new ArrayList<>();
        try (Connection c = Db.asAdmin(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT indexname FROM pg_indexes WHERE "
                 + "schemaname = 'worklist' AND tablename = '" + table + "'")) {
            while (rs.next()) {
                names.add(rs.getString(1));
            }
            c.rollback();
        } catch (SQLException e) {
            throw new IllegalStateException("the indexes of " + table + " could not be read", e);
        }
        assertThat(names).as("the indexes of %s", table).isNotEmpty();
        return List.copyOf(names);
    }

    private static UUID tenant() {
        return UUID.fromString(ConfigProvider.getConfig()
            .getValue("worklist.tenant-id", String.class));
    }

    /** One number a statement of the container's superuser answers. */
    private static long count(String sql) {
        try (Connection c = Db.asAdmin(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            long answer = rs.getLong(1);
            c.rollback();
            return answer;
        } catch (SQLException e) {
            throw new IllegalStateException("the count could not be read: " + sql, e);
        }
    }

    /** One number a statement of the runtime role answers. */
    private static long single(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertThat(rs.next()).as("a row of %s", sql).isTrue();
            return rs.getLong(1);
        }
    }
}

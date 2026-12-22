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
import ai.kumbuka.worklist.tenancy.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestIdentityAssociation;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

import java.io.IOException;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The planner answers a filter by membership from the index of its type: asked
 * about the statement the service issues for a page of {@code query} narrowed
 * by a field marked many, as the runtime role {@code kumbuka_worklist} with the
 * tenant bound and row level security forced, on the rows of the fixed generator
 * of REA-0026 annex A4, the plan of each of the seven types of the community
 * part scans the partial index of that type of {@code item_field_member}
 * (REA-0026 D16, REA-0019 S4).
 *
 * <p>The generator, as annex A4 fixes it: 100,000 items in one scope of one
 * tenant and 10,000 in each of two other tenants; one version with one list
 * field per type, {@code many_<type>}; the length of each list drawn uniformly
 * from 0 to 5, its values from 50 distinct values per field, all 120,000 items
 * drawn from one {@link Random} seeded with 239, in a fixed order -- the first
 * tenant, then the two others; a page of 50; and the filter takes the value the
 * most items of the first tenant hold. A list of a choice and of a ref repeats
 * no value, as the store's uniqueness requires; every list but one of flags
 * draws its values without repetition too, and a flag has two values only, so
 * its lists repeat them. The fifty values of a field are its number plus a
 * fixed origin in its type: the number itself, a day after 2026-01-01, a text,
 * a choice of an enumeration of fifty values, a document reference, a secret
 * reference; a flag is the parity of the number.
 *
 * <p>The type and its version are written through the service in every
 * tenant, and one item of it as the template of the rest. The rows of the
 * generator are planted by SQL as the container's superuser, each tenant's
 * under its own tenant and scope, consistently with the store and under its
 * keys: per item a copy of the template under a new number, created a minute
 * after the one before and, as a new item, changed at that instant with the
 * conflict token it renders to, its intake act,
 * per field a list of that act -- also an empty one -- with its elements, and
 * the members of the list in force, which are the elements of that list, with
 * the copies of the type, the number and the field. The drawn shape goes to a
 * temporary table by {@code COPY} and from there into the store, each step
 * followed by the statistics of what it wrote.
 *
 * <p>The statement is the one Hibernate prepares for the page, recorded by
 * {@link RecordedStatements} while a call of {@code query} runs on the wire,
 * and handed to {@code EXPLAIN (FORMAT JSON)} as a prepared statement whose
 * parameters each take the value of the column it is compared with: the
 * tenant, the scope, the version, the type, the field by its name and its
 * identity, the most frequent value -- inside the digest of a text, a ref and
 * a secret reference too -- and the fifty-one rows a page of fifty reads.
 *
 * <p>RED STATE: the check reports a plan that scans no index of the type, from
 * the statement of one type held to the index of another
 * ({@link #the_check_reports_a_plan_that_scans_another_index}). Before the
 * listing by control fields, the recorded filter of a list is refused as an
 * unknown filter and the staging fails.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class MemberListingPlanIT {

    private static final String SLUG = "plan-members";
    private static final UUID SCOPE = UUID.fromString("0c0a11e5-0000-4000-8000-00000000cf16");
    private static final String TYPE = "planned";
    private static final int OBJECTS = 100_000;
    private static final int OTHER_OBJECTS = 10_000;
    private static final int LONGEST = 5;
    private static final int VALUES = 50;
    private static final long SEED = 239;
    private static final long FIRST_PLANTED = 100_000;
    private static final int PAGE = 50;

    /** The instant the planted item {@code g} is created at, a minute after the one before. */
    private static final String PLANTED_AT =
        "timestamptz '2026-01-01 00:00:00+00' + g * interval '1 minute'";

    /** The seven types of the community part, in the order of DEC-0060/C1. */
    private static final List<String> TYPES = List.of("boolean", "number", "date", "text",
        "choice", "ref", "secret_ref");

    /** The index a filter by membership of each type scans, by its name in V5. */
    private static final Map<String, String> INDEX = Map.of(
        "boolean", "idx_item_field_member_boolean",
        "number", "idx_item_field_member_number",
        "date", "idx_item_field_member_date",
        "text", "idx_item_field_member_text",
        "choice", "idx_item_field_member_choice",
        "ref", "idx_item_field_member_ref",
        "secret_ref", "idx_item_field_member_secret_ref");

    /** The first table a statement reads, which is the table its page lists. */
    private static final Pattern MAIN_TABLE = Pattern.compile("\\bfrom\\s+worklist\\.(\\w+)\\s");

    /** The column a parameter is compared with: the text before it. */
    private static final Pattern COMPARED = Pattern.compile("\\.(\\w+)\\s*=\\s*$");
    private static final Pattern DIGESTED = Pattern.compile("replace\\(\\s*$");
    private static final Pattern BOUND = Pattern.compile("(fetch first|limit)\\s*$");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the staging recorded and planted, once for the class. */
    private static @Nullable Staged staged;

    /** Whether the type is declared and its version in force, once for the class. */
    private static boolean inForce;

    @Inject TestIdentityAssociation identity;
    @Inject SelectorRegistry selectors;
    @Inject VocabularyRegistry vocabulary;
    @Inject WorkstreamService workstreams;
    @Inject ScopeSettingService settings;
    @Inject ItemTypeService types;
    @Inject ItemService items;
    @Inject TenantContext tenants;

    /**
     * The statements recorded per type, the version planted in the first
     * tenant, and the constant of the most frequent value of each type.
     */
    private record Staged(Map<String, String> statements, Planted planted,
                          Map<String, String> frequent) {
    }

    /** A planted version: its type, its version, its fields by type, its enumeration. */
    private record Planted(long type, long version, Map<String, Long> fields, long enumeration) {
    }

    @BeforeEach
    void stage() throws Exception {
        SurfaceFixture.stage();
        SurfaceFixture.asMember(identity);
        SurfaceFixture.publishScope(SLUG, SCOPE, "project", false);
        open(SCOPE);
        if (staged == null) {
            staged = staging();
        }
    }

    // -----------------------------------------------------------------------
    // The plans
    // -----------------------------------------------------------------------

    @Test
    void a_filter_by_membership_of_each_type_scans_the_index_of_its_type() {
        for (String type : TYPES) {
            JsonNode plan = plan(type);
            assertThat(scanned(plan))
                .as("fields.many_%s: the plan scans %s: %s", type, INDEX.get(type), plan)
                .contains(INDEX.get(type));
        }
    }

    @Test
    void the_most_frequent_value_is_held_by_many_items_of_the_planted_tenant() {
        for (String type : TYPES) {
            long holding = count("SELECT count(DISTINCT m.item_id) FROM worklist.item_field_member m "
                + "WHERE m.tenant_id = '" + tenant() + "' AND m.item_type_id = "
                + current().planted().type() + " AND m.field_name = 'many_" + type + "' AND m."
                + column(type) + " = " + current().frequent().get(type));
            assertThat(holding).as("the value fields.many_%s is filtered by is held by many of "
                + "the planted items", type).isGreaterThan(OBJECTS / 25);
        }
    }

    // -----------------------------------------------------------------------
    // The check, red
    // -----------------------------------------------------------------------

    @Test
    void the_check_reports_a_plan_that_scans_another_index() {
        JsonNode number = plan("number");
        assertThat(scanned(number))
            .as("RED STATE, planted: the statement of a number held to the index of a date "
                + "is reported as one that does not scan it")
            .doesNotContain(INDEX.get("date"));
    }

    // -----------------------------------------------------------------------
    // The staging
    // -----------------------------------------------------------------------

    private static Staged current() {
        assertThat(staged).as("the staging ran").isNotNull();
        return staged;
    }

    /**
     * The staging of the class: the statement of each type recorded on two
     * items made by calls, then the generator's rows planted beside them.
     */
    private Staged staging() throws Exception {
        if (!inForce) {
            ControlFields.inForce(SLUG, TYPE, version());
            inForce = true;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("many_boolean", List.of(true));
        values.put("many_number", List.of(1, 2));
        values.put("many_date", List.of(day(1)));
        values.put("many_text", List.of(text(1)));
        values.put("many_choice", List.of(level(1)));
        values.put("many_ref", List.of(ref(1)));
        values.put("many_secret_ref", List.of(secret(1)));
        intake(values);
        intake(Map.of());

        Map<String, String> recorded = new LinkedHashMap<>();
        for (String type : TYPES) {
            Object value = ((List<?>) values.get("many_" + type)).get(0);
            RecordedStatements.start();
            Response page = given().queryParam("filter.fields.many_" + type, String.valueOf(value))
                .get("/api/" + SLUG + "/" + Selector.ITEM);
            List<String> statements = RecordedStatements.stop();
            assertThat(page.statusCode()).as("the recorded filter of %s: %s", type,
                page.asString()).isEqualTo(200);
            assertThat(page.jsonPath().getList("objects")).as("the recorded filter of %s lists "
                + "the item that holds its value", type).hasSize(1);
            List<String> listing = statements.stream()
                .filter(MemberListingPlanIT::isMemberListing).toList();
            assertThat(listing).as("the page of %s issued its statement: %s", type, statements)
                .hasSize(1);
            recorded.put(type, listing.get(0));
        }

        UUID tenant = tenant();
        Planted planted;
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenant);
            planted = planted(c, SCOPE);
            c.rollback();
        }
        Random generator = new Random(SEED);
        Map<String, Integer> frequent = plant(tenant, SCOPE, planted, OBJECTS, generator, true);
        for (int other = 0; other < 2; other++) {
            UUID otherTenant = UUID.randomUUID();
            UUID otherScope = UUID.randomUUID();
            Planted there;
            try (AutoCloseable bound = tenants.bind(otherTenant)) {
                settings.create(otherScope, Map.of());
                open(otherScope);
                Schemas.inForce(types, otherScope, TYPE, version());
                items.create(otherScope,
                        Acting.creating("probe-subject"), Map.of("title", "the template",
                    "status", "open", "type", TYPE), true);
            }
            try (Connection c = Db.asService()) {
                Db.bindTenant(c, otherTenant);
                there = planted(c, otherScope);
                c.rollback();
            }
            plant(otherTenant, otherScope, there, OTHER_OBJECTS, generator, false);
        }
        try (Connection admin = Db.asAdmin()) {
            for (String table : List.of("item", "item_act", "item_field_list",
                    "item_field_list_element", "item_field_member")) {
                Db.exec(admin, "ANALYZE worklist." + table);
            }
            admin.commit();
        }

        Map<String, String> constants = new LinkedHashMap<>();
        for (String type : TYPES) {
            constants.put(type, constant(type, frequent.get(type), planted));
        }
        return new Staged(recorded, planted, constants);
    }

    private void open(UUID scope) {
        for (String view : Selector.VIEWS) {
            selectors.open(scope, view);
        }
        // name, rank, actionable, in_progress, closed, successful
        vocabulary.declareStatus(scope, "open", 1, true, false, false, false);
        workstreams.requireDefault(scope);
    }

    /** The version of the type: one optional list per type, the choice of fifty values. */
    private static Map<String, Object> version() {
        List<Map<String, Object>> schema = new ArrayList<>();
        for (String type : TYPES) {
            schema.add(Schemas.field("many_" + type, type, true, false,
                "choice".equals(type) ? "level" : null));
        }
        String[] levels = new String[VALUES];
        for (int v = 0; v < VALUES; v++) {
            levels[v] = level(v);
        }
        return Schemas.version(schema, List.of(Schemas.enumeration("level", levels)));
    }

    private static void intake(Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "recorded", "type", TYPE, "values", values))
            .post("/api/" + SLUG + "/" + Selector.ITEM + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    /** The type, its version in force and its fields in a scope, read as the runtime role. */
    private static Planted planted(Connection c, UUID scope) throws SQLException {
        long type = single(c, "SELECT id FROM worklist.item_type WHERE scope_id = '" + scope
            + "' AND name = '" + TYPE + "'");
        long version = single(c, "SELECT id FROM worklist.type_schema_version WHERE "
            + "item_type_id = " + type + " AND state = 'active'");
        Map<String, Long> fields = new LinkedHashMap<>();
        for (String t : TYPES) {
            fields.put(t, single(c, "SELECT id FROM worklist.control_field WHERE "
                + "definition_version_id = " + version + " AND name = 'many_" + t + "'"));
        }
        long enumeration = single(c, "SELECT id FROM worklist.enumeration WHERE "
            + "definition_version_id = " + version + " AND name = 'level'");
        return new Planted(type, version, fields, enumeration);
    }

    /**
     * Draws the lists of the items given and plants them with their items,
     * acts, lists, elements and members; answers, per type, the value most
     * items hold where asked to count, the smallest of a tie.
     */
    private static Map<String, Integer> plant(UUID tenant, UUID scope, Planted planted,
                                              int objects, Random random, boolean count)
            throws SQLException, IOException {
        StringBuilder drawn = new StringBuilder();
        int[][] holding = new int[TYPES.size()][VALUES];
        for (int n = 1; n <= objects; n++) {
            for (int f = 0; f < TYPES.size(); f++) {
                boolean flag = "boolean".equals(TYPES.get(f));
                int length = random.nextInt(LONGEST + 1);
                Set<Integer> list = new HashSet<>();
                for (int ordinal = 0; ordinal < length; ordinal++) {
                    int value = random.nextInt(flag ? 2 : VALUES);
                    while (!flag && list.contains(value)) {
                        value = random.nextInt(VALUES);
                    }
                    list.add(value);
                    drawn.append(n).append('\t').append(f).append('\t').append(ordinal)
                        .append('\t').append(value).append('\n');
                }
                for (int value : list) {
                    holding[f][value]++;
                }
            }
        }
        insert(tenant, scope, planted, objects, drawn.toString());
        Map<String, Integer> frequent = new LinkedHashMap<>();
        if (count) {
            for (int f = 0; f < TYPES.size(); f++) {
                int most = 0;
                for (int value = 1; value < VALUES; value++) {
                    if (holding[f][value] > holding[f][most]) {
                        most = value;
                    }
                }
                frequent.put(TYPES.get(f), most);
            }
        }
        return frequent;
    }

    /** Plants the items and the drawn lists of one tenant, in one session. */
    private static void insert(UUID tenant, UUID scope, Planted planted, int objects,
                               String drawn) throws SQLException, IOException {
        String t = "'" + tenant + "'::uuid";
        String s = "'" + scope + "'::uuid";
        String ofScope = " i.tenant_id = " + t + " AND i.scope_id = " + s
            + " AND i.number > " + FIRST_PLANTED;
        try (Connection c = Db.asAdmin(); Statement st = c.createStatement()) {
            st.execute("CREATE TEMPORARY TABLE drawn (number BIGINT, field INTEGER, "
                + "ordinal INTEGER, value INTEGER)");
            st.execute("CREATE TEMPORARY TABLE planted_field (field INTEGER, control_field_id "
                + "BIGINT, type TEXT, name TEXT, enumeration_id BIGINT)");
            for (int f = 0; f < TYPES.size(); f++) {
                String type = TYPES.get(f);
                st.execute("INSERT INTO planted_field VALUES (" + f + ", "
                    + planted.fields().get(type) + ", '" + type + "', 'many_" + type + "', "
                    + ("choice".equals(type) ? planted.enumeration() : "NULL") + ")");
            }
            c.unwrap(PGConnection.class).getCopyAPI()
                .copyIn("COPY drawn FROM STDIN", new StringReader(drawn));
            st.execute("ANALYZE drawn");
            st.execute("ANALYZE planted_field");
            List<String> columns = itemColumns(c);
            st.execute("INSERT INTO worklist.item (" + String.join(", ", columns) + ") SELECT "
                + columns.stream().map(column -> switch (column) {
                    case "id" -> "gen_random_uuid()";
                    case "number" -> FIRST_PLANTED + " + g";
                    // As a new item carries them: changed when created, and the
                    // conflict token that instant as the service renders it.
                    case "created_at", "changed_at" -> PLANTED_AT;
                    case "conflict_token" -> "to_char((" + PLANTED_AT
                        + ") AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')";
                    default -> "t." + column;
                }).collect(Collectors.joining(", "))
                + " FROM worklist.item t, generate_series(1, " + objects + ") g "
                + "WHERE t.tenant_id = " + t + " AND t.scope_id = " + s
                + " AND t.type_schema_version_id = " + planted.version()
                + " AND t.number = (SELECT min(number) FROM worklist.item WHERE tenant_id = " + t
                + " AND scope_id = " + s + " AND type_schema_version_id = " + planted.version()
                + ")");
            st.execute("ANALYZE worklist.item");
            st.execute("INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, "
                + "actor_subject, path, at) SELECT i.tenant_id, i.scope_id, i.id, 'intake', "
                + "'planted', 'interface', i.created_at FROM worklist.item i WHERE" + ofScope);
            st.execute("ANALYZE worklist.item_act");
            st.execute("INSERT INTO worklist.item_field_list (tenant_id, scope_id, act_id, "
                + "control_field_id, value_type) SELECT a.tenant_id, a.scope_id, a.id, "
                + "f.control_field_id, f.type FROM worklist.item i JOIN worklist.item_act a "
                + "ON a.tenant_id = i.tenant_id AND a.item_id = i.id "
                + "CROSS JOIN planted_field f WHERE" + ofScope);
            st.execute("ANALYZE worklist.item_field_list");
            st.execute("INSERT INTO worklist.item_field_list_element (tenant_id, scope_id, "
                + "field_list_id, control_field_id, ordinal, value_type, enumeration_id, "
                + "boolean_value, number_value, date_value, text_value, choice_value_id) "
                + "SELECT l.tenant_id, l.scope_id, l.id, l.control_field_id, d.ordinal, f.type, "
                + "f.enumeration_id, "
                + "CASE WHEN f.type = 'boolean' THEN d.value % 2 = 0 END, "
                + "CASE WHEN f.type = 'number' THEN d.value END, "
                + "CASE WHEN f.type = 'date' THEN date '2026-01-01' + d.value END, "
                + "CASE f.type WHEN 'text' THEN 'planted-' || d.value "
                + "WHEN 'ref' THEN 'document://acme/' || d.value "
                + "WHEN 'secret_ref' THEN 'vault:planted-' || d.value END, "
                + "CASE WHEN f.type = 'choice' THEN e.id END "
                + "FROM drawn d JOIN planted_field f ON f.field = d.field "
                + "JOIN worklist.item i ON i.tenant_id = " + t + " AND i.scope_id = " + s
                + " AND i.number = " + FIRST_PLANTED + " + d.number "
                + "JOIN worklist.item_act a ON a.tenant_id = i.tenant_id AND a.item_id = i.id "
                + "JOIN worklist.item_field_list l ON l.tenant_id = a.tenant_id "
                + "AND l.act_id = a.id AND l.control_field_id = f.control_field_id "
                + "LEFT JOIN worklist.enumeration_value e ON f.type = 'choice' "
                + "AND e.tenant_id = i.tenant_id AND e.enumeration_id = f.enumeration_id "
                + "AND e.value = 'level-' || d.value WHERE" + ofScope);
            st.execute("ANALYZE worklist.item_field_list_element");
            st.execute("INSERT INTO worklist.item_field_member (tenant_id, scope_id, item_id, "
                + "control_field_id, field_list_id, ordinal, value_type, boolean_value, "
                + "number_value, date_value, text_value, choice_value_id, item_type_id, "
                + "item_number, field_name) SELECT e.tenant_id, e.scope_id, i.id, "
                + "e.control_field_id, e.field_list_id, e.ordinal, e.value_type, "
                + "e.boolean_value, e.number_value, e.date_value, e.text_value, "
                + "e.choice_value_id, i.item_type_id, i.number, f.name "
                + "FROM worklist.item i JOIN worklist.item_act a ON a.tenant_id = i.tenant_id "
                + "AND a.item_id = i.id "
                + "JOIN worklist.item_field_list l ON l.tenant_id = a.tenant_id AND l.act_id = a.id "
                + "JOIN worklist.item_field_list_element e ON e.tenant_id = l.tenant_id "
                + "AND e.field_list_id = l.id "
                + "JOIN planted_field f ON f.control_field_id = e.control_field_id WHERE"
                + ofScope);
            c.commit();
        }
        long members = count("SELECT count(*) FROM worklist.item_field_member m "
            + "JOIN worklist.item i ON i.id = m.item_id WHERE" + ofScope);
        assertThat(members).as("every element drawn of %s is a member of a list in force",
            tenant).isEqualTo(drawn.chars().filter(ch -> ch == '\n').count());
        assertThat(count("SELECT count(*) FROM worklist.item i WHERE" + ofScope))
            .as("the items of %s", tenant).isEqualTo(objects);
    }

    /** The columns of an item a copy writes: every column that is not generated. */
    private static List<String> itemColumns(Connection c) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT column_name "
                + "FROM information_schema.columns WHERE table_schema = 'worklist' "
                + "AND table_name = 'item' AND is_identity = 'NO' AND is_generated = 'NEVER' "
                + "ORDER BY ordinal_position")) {
            try (ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return List.copyOf(columns);
    }

    // -----------------------------------------------------------------------
    // The values
    // -----------------------------------------------------------------------

    private static String day(int value) {
        return LocalDate.of(2026, 1, 1).plusDays(value).toString();
    }

    private static String text(int value) {
        return "planted-" + value;
    }

    private static String level(int value) {
        return "level-" + value;
    }

    private static String ref(int value) {
        return "document://acme/" + value;
    }

    private static String secret(int value) {
        return "vault:planted-" + value;
    }

    /** The column of a member a type compares in. */
    private static String column(String type) {
        return switch (type) {
            case "boolean" -> "boolean_value";
            case "number" -> "number_value";
            case "date" -> "date_value";
            case "choice" -> "choice_value_id";
            default -> "text_value";
        };
    }

    /** The value of the number given in the type given, as a constant of SQL. */
    private static String constant(String type, int value, Planted planted) {
        return switch (type) {
            case "boolean" -> String.valueOf(value % 2 == 0);
            case "number" -> String.valueOf(value);
            case "date" -> "date '" + day(value) + "'";
            case "text" -> "'" + text(value) + "'";
            case "ref" -> "'" + ref(value) + "'";
            case "secret_ref" -> "'" + secret(value) + "'";
            case "choice" -> String.valueOf(count("SELECT id FROM worklist.enumeration_value "
                + "WHERE enumeration_id = " + planted.enumeration() + " AND value = '"
                + level(value) + "'"));
            default -> throw new IllegalArgumentException(type);
        };
    }

    // -----------------------------------------------------------------------
    // The plan
    // -----------------------------------------------------------------------

    /**
     * Whether a statement is the page statement of a listing of items narrowed
     * by a member: it reads the items first, asks for a member, and orders.
     */
    private static boolean isMemberListing(String sql) {
        String lower = sql.toLowerCase(Locale.ROOT);
        Matcher main = MAIN_TABLE.matcher(lower);
        return main.find() && "item".equals(main.group(1))
            && lower.contains("worklist.item_field_member") && lower.contains(" order by ");
    }

    /** The plan of the statement recorded for a type, each parameter given its value. */
    private JsonNode plan(String type) {
        String sql = current().statements().get(type);
        assertThat(sql).as("the statement of %s was recorded", type).isNotNull();
        Planted planted = current().planted();
        Map<String, String> constants = new LinkedHashMap<>();
        constants.put("tenant_id", "'" + tenant() + "'::uuid");
        constants.put("scope_id", "'" + SCOPE + "'::uuid");
        constants.put("type_schema_version_id", String.valueOf(planted.version()));
        constants.put("item_type_id", String.valueOf(planted.type()));
        constants.put("field_name", "'many_" + type + "'");
        constants.put("control_field_id", String.valueOf(planted.fields().get(type)));
        constants.put(column(type), current().frequent().get(type));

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
            String literal;
            if (DIGESTED.matcher(before).find()) {
                literal = current().frequent().get(type);
            } else if (BOUND.matcher(before).find()) {
                literal = String.valueOf(PAGE + 1);
            } else if (compared.find() && constants.containsKey(compared.group(1))) {
                literal = constants.get(compared.group(1));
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
                s.execute("PREPARE member_page AS " + numbered);
                try (ResultSet rs = s.executeQuery("EXPLAIN (FORMAT JSON) EXECUTE member_page("
                        + String.join(", ", literals) + ")")) {
                    rs.next();
                    return JSON.readTree(rs.getString(1)).get(0).get("Plan");
                }
            } finally {
                c.rollback();
            }
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("the plan could not be read: " + numbered, e);
        }
    }

    /** The names of the indexes a plan scans, by any kind of scan. */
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

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.tenancy.MigrationHarness;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.worklist.tenancy.TenantMigrationCallback;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * V7 of the store line: a choice and a ref are unique under a parent element
 * per member. The two partial unique indexes on the elements under a parent
 * carry {@code member_field_id} in their key, right after
 * {@code parent_element_id} (REA-0027 D4 as corrected).
 *
 * <p>A database of this class's own is migrated by the real chain to V6, a
 * tree under a record is planted as the image before V7 writes it, and the
 * chain is then run to its end. The probes write their rows straight into the
 * tables under the runtime role {@code kumbuka_worklist}, logged in as itself,
 * with the tenant bound and row level security forced; the community build
 * takes no record, so no call of the service writes such a tree.
 *
 * <ul>
 *   <li>R1 a record with two members of type ref and the same address is
 *       taken;</li>
 *   <li>R2 a record with two members of type choice of one enumeration and the
 *       same value is taken;</li>
 *   <li>R3 the same choice twice and the same ref twice under an element of
 *       kind list, and twice under the same member of the same parent, are
 *       refused with a unique violation on their index;</li>
 *   <li>R4 the rows written before V7, elements under a parent among them,
 *       come through V7 unchanged, and the chain runs to its end;</li>
 *   <li>R5 the catalogue shows each index once, under its name, with
 *       {@code member_field_id} in its key and its predicate as before.</li>
 * </ul>
 *
 * <p>Every expectation is a literal written here. Before V7, R1, R2 and R5 are
 * red: R1 and R2 end in a unique violation, R5 reads the key without the
 * member.
 */
class StoreLineV7IT {

    private static final String MIGRATOR = "store_line_v7_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-store-line-v7-password";
    private static final String SERVICE = SubstrateDatabaseResource.SERVICE_ROLE;

    /** The SQLSTATE of unique_violation. */
    private static final String UNIQUE_VIOLATION = "23505";

    private static final String CHOICE_PARENT = "uq_item_field_list_element_choice_parent";
    private static final String REF_PARENT = "uq_item_field_list_element_ref_parent";

    private static final String ADDRESS = "https://example.org/people/ada";
    private static final String OTHER_ADDRESS = "https://example.org/people/bob";

    private static MigrationHarness postgres;
    private static String tenant;
    private static String url;

    /** The scope of the tree the image before V7 wrote. */
    private static final UUID BEFORE = UUID.randomUUID();
    private static List<String> elementsBeforeV7;
    private static List<String> listsBeforeV7;
    private static MigrateResult toTheEnd;
    private static int pendingAfter;

    @BeforeAll
    static void aStoreOfV6WithATreeMigratedToTheEnd() throws SQLException {
        postgres = MigrationHarness.start();
        tenant = ConfigProvider.getConfig().getValue("worklist.tenant-id", String.class);
        asSuperuser(postgres.jdbcUrl(), "CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE "
            + "NOSUPERUSER NOBYPASSRLS PASSWORD '" + MIGRATOR_PASSWORD + "'");
        url = freshDatabase("store_line_v7");

        migrate("6");
        try (Connection c = superuser()) {
            plantBeforeV7(c, scaffold(c, BEFORE));
        }
        elementsBeforeV7 = rows("SELECT to_jsonb(e)::text FROM worklist.item_field_list_element e "
            + "WHERE scope_id = ? ORDER BY id", BEFORE);
        listsBeforeV7 = rows("SELECT to_jsonb(l)::text FROM worklist.item_field_list l "
            + "WHERE scope_id = ? ORDER BY id", BEFORE);

        toTheEnd = migrate("latest");
        pendingAfter = flyway("latest").info().pending().length;
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    // ==================================================================
    // R1, R2: a record holds two members with the same ref or choice.
    // ==================================================================

    @Test
    void r1_a_record_with_two_ref_members_of_the_same_address_is_taken() throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            value(c, t, record, t.reporter(), 0, "ref", ADDRESS, null);
            value(c, t, record, t.owner(), 1, "ref", ADDRESS, null);
            assertThat(children(c, record))
                .as("both members of the record hold the same address")
                .containsExactly(
                    "reporter value ref https://example.org/people/ada",
                    "owner value ref https://example.org/people/ada");
        }
    }

    @Test
    void r2_a_record_with_two_choice_members_of_the_same_value_is_taken() throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            value(c, t, record, t.levelA(), 0, "choice", null, t.low());
            value(c, t, record, t.levelB(), 1, "choice", null, t.low());
            assertThat(children(c, record))
                .as("both members of the record hold the same value of the one enumeration")
                .containsExactly("level_a value choice low", "level_b value choice low");
        }
    }

    // ==================================================================
    // R3: a repetition under a list, and under one member, stays refused.
    // ==================================================================

    @Test
    void r3_the_same_ref_twice_in_a_list_is_refused() throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            long links = list(c, t, record, t.links(), 0, "ref", null);
            value(c, t, links, t.links(), 0, "ref", ADDRESS, null);
            assertRefused(() -> value(c, t, links, t.links(), 1, "ref", ADDRESS, null),
                REF_PARENT);
            assertThat(children(c, links)).as("the list keeps the first ref alone")
                .containsExactly("links value ref https://example.org/people/ada");
        }
    }

    @Test
    void r3_the_same_choice_twice_in_a_list_is_refused() throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            long levels = list(c, t, record, t.levels(), 0, "choice", t.enumeration());
            value(c, t, levels, t.levels(), 0, "choice", null, t.low());
            assertRefused(() -> value(c, t, levels, t.levels(), 1, "choice", null, t.low()),
                CHOICE_PARENT);
            assertThat(children(c, levels)).as("the list keeps the first choice alone")
                .containsExactly("levels value choice low");
        }
    }

    @Test
    void r3_the_same_ref_twice_under_one_member_of_one_parent_is_refused() throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            value(c, t, record, t.reporter(), 0, "ref", ADDRESS, null);
            assertRefused(() -> value(c, t, record, t.reporter(), 1, "ref", ADDRESS, null),
                REF_PARENT);
        }
    }

    @Test
    void r3_the_same_choice_twice_under_one_member_of_one_parent_is_refused()
            throws SQLException {
        Tree t = tree();
        try (Connection c = asService()) {
            long record = record(c, t);
            value(c, t, record, t.levelA(), 0, "choice", null, t.low());
            assertRefused(() -> value(c, t, record, t.levelA(), 1, "choice", null, t.low()),
                CHOICE_PARENT);
        }
    }

    // ==================================================================
    // R4: the rows before V7 come through it unchanged.
    // ==================================================================

    @Test
    void r4_the_rows_written_before_v7_come_through_it_unchanged() throws SQLException {
        assertThat(toTheEnd.success).as("the chain ran from V6 to its end").isTrue();
        assertThat(pendingAfter).as("and leaves no migration pending").isZero();
        assertThat(elementsBeforeV7)
            .as("the tree before V7: a record, four members, two lists of two items each")
            .hasSize(11);
        assertThat(rows("SELECT count(*)::text FROM worklist.item_field_list_element "
                + "WHERE scope_id = ? AND parent_element_id IS NOT NULL", BEFORE))
            .as("ten of its elements stand under a parent").containsExactly("10");
        assertThat(rows("SELECT to_jsonb(e)::text FROM worklist.item_field_list_element e "
                + "WHERE scope_id = ? ORDER BY id", BEFORE))
            .as("every element stays as it was in every column")
            .isEqualTo(elementsBeforeV7);
        assertThat(rows("SELECT to_jsonb(l)::text FROM worklist.item_field_list l "
                + "WHERE scope_id = ? ORDER BY id", BEFORE))
            .as("and so does its list")
            .isEqualTo(listsBeforeV7);
    }

    // ==================================================================
    // R5: the two indexes in the catalogue.
    // ==================================================================

    @Test
    void r5_each_index_stands_once_with_the_member_in_its_key_and_its_predicate()
            throws SQLException {
        assertThat(rows("SELECT pg_get_indexdef(c.oid) FROM pg_class c "
                + "WHERE c.relkind = 'i' AND c.relname = ?", CHOICE_PARENT))
            .as("one index %s, keyed on the member", CHOICE_PARENT)
            .containsExactly("CREATE UNIQUE INDEX uq_item_field_list_element_choice_parent "
                + "ON worklist.item_field_list_element USING btree (tenant_id, scope_id, "
                + "field_list_id, parent_element_id, member_field_id, choice_value_id) "
                + "WHERE ((value_type = 'choice'::text) AND (parent_element_id IS NOT NULL))");
        assertThat(rows("SELECT pg_get_indexdef(c.oid) FROM pg_class c "
                + "WHERE c.relkind = 'i' AND c.relname = ?", REF_PARENT))
            .as("one index %s, keyed on the member", REF_PARENT)
            .containsExactly("CREATE UNIQUE INDEX uq_item_field_list_element_ref_parent "
                + "ON worklist.item_field_list_element USING btree (tenant_id, scope_id, "
                + "field_list_id, parent_element_id, member_field_id, "
                + "sha256((replace(text_value, '\\'::text, '\\\\'::text))::bytea)) "
                + "WHERE ((value_type = 'ref'::text) AND (parent_element_id IS NOT NULL))");

        String byPredicate = "SELECT c.relname::text FROM pg_index i "
            + "JOIN pg_class c ON c.oid = i.indexrelid "
            + "WHERE i.indrelid = 'worklist.item_field_list_element'::regclass "
            + "AND pg_get_expr(i.indpred, i.indrelid) = ? ORDER BY 1";
        assertThat(rows(byPredicate,
                "((value_type = 'choice'::text) AND (parent_element_id IS NOT NULL))"))
            .as("no other index of the table holds a choice under a parent")
            .containsExactly(CHOICE_PARENT);
        assertThat(rows(byPredicate,
                "((value_type = 'ref'::text) AND (parent_element_id IS NOT NULL))"))
            .as("no other index of the table holds a ref under a parent")
            .containsExactly(REF_PARENT);
    }

    // ------------------------------------------------------------------
    // The tree.
    // ------------------------------------------------------------------

    /**
     * The declarations of a version: a record field {@code contact} with the
     * members {@code reporter} and {@code owner} (ref), {@code level_a} and
     * {@code level_b} (choice of the enumeration {@code level}), and
     * {@code links} (ref) and {@code levels} (choice), each marked many; an item
     * of the type with its first act, and the list of {@code contact} that act
     * wrote.
     */
    private record Tree(UUID scope, long fieldList, long contact, long reporter, long owner,
                        long levelA, long levelB, long links, long levels, long enumeration,
                        long low, long high) {
    }

    /** A tree in a scope of its own, its scaffold planted as the superuser. */
    private static Tree tree() throws SQLException {
        try (Connection c = superuser()) {
            return scaffold(c, UUID.randomUUID());
        }
    }

    /**
     * The scope with its selectors, a default workstream, a status, an item
     * type with a version in force and its declarations, an item with its first
     * act, and the list of the record field. Written as the superuser, which no
     * policy binds, naming only the columns V5 knows.
     */
    private static Tree scaffold(Connection c, UUID scope) throws SQLException {
        for (String view : Selector.VIEWS) {
            execute(c, "INSERT INTO worklist.selector (tenant_id, scope_id, token) "
                + "VALUES (?::uuid, ?, ?)", tenant, scope, view);
        }
        execute(c, "INSERT INTO worklist.workstream "
            + "(tenant_id, scope_id, number, token, description, is_default, updated_at) "
            + "VALUES (?::uuid, ?, 1, 'default', 'planted', true, now())", tenant, scope);
        long status = returning(c, "INSERT INTO worklist.item_status (tenant_id, scope_id, "
            + "name, rank, actionable, in_progress, closed, successful) "
            + "VALUES (?::uuid, ?, 'open', 1, true, false, false, false) RETURNING pk",
            tenant, scope);
        long type = returning(c, "INSERT INTO worklist.item_type (tenant_id, scope_id, name, "
            + "created_at) VALUES (?::uuid, ?, 'contactable', now()) RETURNING id", tenant, scope);
        long version = returning(c, "INSERT INTO worklist.type_schema_version (tenant_id, "
            + "scope_id, item_type_id, version, state, activated_at, created_at) "
            + "VALUES (?::uuid, ?, ?, 1, 'active', now(), now()) RETURNING id",
            tenant, scope, type);
        long enumeration = returning(c, "INSERT INTO worklist.enumeration (tenant_id, scope_id, "
            + "definition_version_id, name) VALUES (?::uuid, ?, ?, 'level') RETURNING id",
            tenant, scope, version);
        long low = enumerationValue(c, scope, enumeration, "low", 1);
        long high = enumerationValue(c, scope, enumeration, "high", 2);
        long contact = field(c, scope, version, "contact", "record", null, false, null);
        long reporter = field(c, scope, version, "reporter", "ref", null, false, contact);
        long owner = field(c, scope, version, "owner", "ref", null, false, contact);
        long levelA = field(c, scope, version, "level_a", "choice", enumeration, false, contact);
        long levelB = field(c, scope, version, "level_b", "choice", enumeration, false, contact);
        long links = field(c, scope, version, "links", "ref", null, true, contact);
        long levels = field(c, scope, version, "levels", "choice", enumeration, true, contact);
        UUID item = UUID.fromString(text(c, "INSERT INTO worklist.item (tenant_id, scope_id, "
            + "title, number, status_pk, workstream_number, changed_at, phase, item_type_id, "
            + "type_schema_version_id) VALUES (?::uuid, ?, 'a planted item', 1, ?, 1, now(), "
            + "'open', ?, ?) RETURNING id::text", tenant, scope, status, type, version));
        long act = returning(c, "INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, "
            + "kind, actor_subject, path, at) VALUES (?::uuid, ?, ?, 'submit', 'planter', "
            + "'interface', now()) RETURNING id", tenant, scope, item);
        long fieldList = returning(c, "INSERT INTO worklist.item_field_list (tenant_id, "
            + "scope_id, act_id, control_field_id, value_type) "
            + "VALUES (?::uuid, ?, ?, ?, 'record') RETURNING id", tenant, scope, act, contact);
        return new Tree(scope, fieldList, contact, reporter, owner, levelA, levelB, links, levels,
            enumeration, low, high);
    }

    /**
     * The tree as the image before V7 writes it: the record, its four single
     * members with different values, and both lists with two different items.
     */
    private static void plantBeforeV7(Connection c, Tree t) throws SQLException {
        long record = record(c, t);
        value(c, t, record, t.reporter(), 0, "ref", ADDRESS, null);
        value(c, t, record, t.owner(), 1, "ref", OTHER_ADDRESS, null);
        value(c, t, record, t.levelA(), 2, "choice", null, t.low());
        value(c, t, record, t.levelB(), 3, "choice", null, t.high());
        long links = list(c, t, record, t.links(), 4, "ref", null);
        value(c, t, links, t.links(), 0, "ref", ADDRESS, null);
        value(c, t, links, t.links(), 1, "ref", OTHER_ADDRESS, null);
        long levels = list(c, t, record, t.levels(), 5, "choice", t.enumeration());
        value(c, t, levels, t.levels(), 0, "choice", null, t.low());
        value(c, t, levels, t.levels(), 1, "choice", null, t.high());
    }

    /** The record at the top of the list; its id. */
    private static long record(Connection c, Tree t) throws SQLException {
        return element(c, t, null, null, 0, "record", "record", null, null, null);
    }

    /** An element of kind list under a parent, holding the items of a member marked many. */
    private static long list(Connection c, Tree t, long parent, long member, int ordinal,
                             String type, @Nullable Long enumeration) throws SQLException {
        return element(c, t, parent, member, ordinal, "list", type, enumeration, null, null);
    }

    /** An element of kind value under a parent, of the member given. */
    private static long value(Connection c, Tree t, long parent, long member, int ordinal,
                              String type, @Nullable String text, @Nullable Long choice)
            throws SQLException {
        return element(c, t, parent, member, ordinal, "value", type,
            choice == null ? null : t.enumeration(), text, choice);
    }

    private static long element(Connection c, Tree t, @Nullable Long parent,
                                @Nullable Long member, int ordinal, String kind, String type,
                                @Nullable Long enumeration, @Nullable String text,
                                @Nullable Long choice) throws SQLException {
        return returning(c, "INSERT INTO worklist.item_field_list_element (tenant_id, scope_id, "
            + "field_list_id, control_field_id, ordinal, parent_element_id, member_field_id, "
            + "node_kind, value_type, enumeration_id, text_value, choice_value_id) VALUES "
            + "(?::uuid, ?, ?, ?, ?, ?::bigint, ?::bigint, ?, ?, ?::bigint, ?::text, ?::bigint) "
            + "RETURNING id",
            tenant, t.scope(), t.fieldList(), t.contact(), ordinal, parent, member, kind, type,
            enumeration, text, choice);
    }

    /** The children of an element as the session sees them: member kind type value. */
    private static List<String> children(Connection c, long parent) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (PreparedStatement st = prepare(c, "SELECT f.name || ' ' || e.node_kind || ' ' "
                + "|| e.value_type || ' ' || coalesce(e.text_value, v.value) "
                + "FROM worklist.item_field_list_element e "
                + "JOIN worklist.control_field f ON f.id = e.member_field_id "
                + "LEFT JOIN worklist.enumeration_value v ON v.id = e.choice_value_id "
                + "WHERE e.parent_element_id = ? ORDER BY e.ordinal", parent);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
    }

    private static long enumerationValue(Connection c, UUID scope, long enumeration,
                                         String value, int ordinal) throws SQLException {
        return returning(c, "INSERT INTO worklist.enumeration_value (tenant_id, scope_id, "
            + "enumeration_id, value, ordinal) VALUES (?::uuid, ?, ?, ?, ?) RETURNING id",
            tenant, scope, enumeration, value, ordinal);
    }

    private static long field(Connection c, UUID scope, long version, String name, String type,
                              @Nullable Long enumeration, boolean many, @Nullable Long parent)
            throws SQLException {
        return returning(c, "INSERT INTO worklist.control_field (tenant_id, scope_id, "
            + "definition_version_id, name, type, enumeration_id, many, parent_field_id) "
            + "VALUES (?::uuid, ?, ?, ?, ?, ?::bigint, ?, ?::bigint) RETURNING id",
            tenant, scope, version, name, type, enumeration, many, parent);
    }

    /** The refusal: a unique violation on the index named, as the database reports it. */
    private static void assertRefused(ThrowingCallable write, String index) {
        Throwable refused = catchThrowable(write);
        assertThat(refused).as("the write is refused").isInstanceOf(PSQLException.class);
        PSQLException e = (PSQLException) refused;
        assertThat(e.getSQLState()).as("as a unique violation: %s", e.getMessage())
            .isEqualTo(UNIQUE_VIOLATION);
        ServerErrorMessage server = e.getServerErrorMessage();
        assertThat(server).as("with the report of the server").isNotNull();
        assertThat(server.getConstraint()).as("on %s", index).isEqualTo(index);
    }

    // ------------------------------------------------------------------
    // The harness.
    // ------------------------------------------------------------------

    private static Flyway flyway(String target) {
        return Flyway.configure()
            .dataSource(url, MIGRATOR, MIGRATOR_PASSWORD)
            .schemas("worklist")
            .defaultSchema("worklist")
            .createSchemas(true)
            .locations("classpath:db/migration")
            .target(target)
            .callbacks(new TenantMigrationCallback())
            .load();
    }

    /** The real chain, to the version given or to its end ({@code latest}). */
    private static MigrateResult migrate(String target) {
        return flyway(target).migrate();
    }

    /** A database of this class's own. */
    private static String freshDatabase(String name) throws SQLException {
        asSuperuser(postgres.jdbcUrl(), "DROP DATABASE IF EXISTS " + name,
            "CREATE DATABASE " + name,
            "GRANT CREATE ON DATABASE " + name + " TO " + MIGRATOR);
        return postgres.jdbcUrl().replace("/kumbuka?", "/" + name + "?");
    }

    private static Connection superuser() throws SQLException {
        return DriverManager.getConnection(url, postgres.username(), postgres.password());
    }

    /** The runtime role, logged in as itself, with the tenant bound. */
    private static Connection asService() throws SQLException {
        Connection c = DriverManager.getConnection(url, SERVICE,
            SubstrateDatabaseResource.SERVICE_PASSWORD);
        try (PreparedStatement st = prepare(c,
                "SELECT set_config('app.tenant_id', ?, false)", tenant)) {
            st.execute();
        }
        return c;
    }

    /** The first column of every row a query answers, read as the superuser. */
    private static List<String> rows(String sql, Object... values) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = superuser();
             PreparedStatement st = prepare(c, sql, values);
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                rows.add(rs.getString(1));
            }
        }
        return rows;
    }

    private static void asSuperuser(String database, String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(database,
                postgres.username(), postgres.password());
             Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }

    private static long returning(Connection c, String sql, Object... values)
            throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String text(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void execute(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement st = prepare(c, sql, values)) {
            st.execute();
        }
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... values)
            throws SQLException {
        PreparedStatement st = c.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) {
            st.setObject(i + 1, values[i]);
        }
        return st;
    }
}

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code db/bootstrap/bootstrap-scope.sql} declares a scope against the schema
 * the migrations of this build produce, and a second run changes nothing.
 *
 * <h2>What is being defended</h2>
 *
 * <p>The script lives outside {@code db/migration}, so Flyway never runs it
 * and no migration test reads it. A migration that drops a column the script
 * names leaves every other test green while the one path its own header calls
 * the way to declare a scope fails on its first statement. This probe runs
 * the shipped file the way that header prescribes: through psql, as the
 * migrator, with the tenancy axis bound ahead of the file.
 *
 * <p>After the run the scope carries the four views, the vocabulary the
 * script declares and the default workstream, and the service, running under
 * its own role, can create an item in it. A second run exits cleanly and
 * leaves every row it touched as it was.
 *
 * <h2>The red state, and how it was observed</h2>
 *
 * <p>With the script restored to its earlier joins over {@code selector.id},
 * {@code number_space.selector_id} and {@code attribute_option.definition_id},
 * the first run exits non-zero and both cases fail, the psql error naming the
 * missing column. Measured 2026-10-02 against the schema without those columns.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class BootstrapScopeScriptIT {

    private static final String SCRIPT = "db/bootstrap/bootstrap-scope.sql";
    private static final String TENANT = SubstrateDatabaseResource.TENANT_ID;

    @Inject ItemService items;
    @Inject ItemTypeService types;

    @Test
    void the_script_declares_a_scope_in_which_the_service_can_create_an_item()
            throws Exception {
        assertThat(highestAppliedMigration())
            .as("the probe runs against the schema of the highest migration this "
                + "build ships, which is the one the script has to match")
            .isEqualTo(highestShippedMigration());

        UUID scope = UUID.randomUUID();
        Container.ExecResult run = bootstrap(scope);
        assertThat(run.getExitCode())
            .as("bootstrap-scope.sql ran against the migrated schema; psql said:%n%s",
                run.getStderr())
            .isZero();

        Map<String, List<String>> declared = snapshot(scope);
        assertThat(declared.get("selectors"))
            .as("the four views")
            .containsExactly("item", "iteration", "milestone", "workstream");
        assertThat(declared.get("statuses"))
            .containsExactly("new", "open", "done", "dropped", "obsolete");
        assertThat(declared.get("status_phases"))
            .as("every status the script declares is bound to one phase, by the projection "
                + "TAR-0002 B3 fixes, and none to draft (REA-0011 S9)")
            .containsExactly("new:open", "open:open", "done:closed", "dropped:closed",
                "obsolete:closed");
        assertThat(declared.get("item_types"))
            .as("each declared item type with its schema version in force and the number "
                + "of its control fields")
            .containsExactly("feature:1:active:4", "bugfix:1:active:4", "chore:1:active:4",
                "test:1:active:4", "doc:1:active:4");
        assertThat(declared.get("seeds"))
            .as("every version the script writes is marked seed: a provisioning wrote it, "
                + "not a define")
            .containsExactly("feature:1:true", "bugfix:1:true", "chore:1:true", "test:1:true",
                "doc:1:true");
        assertThat(declared.get("type_acts"))
            .as("and the script writes no act on a type or a version: no caller acts")
            .isEmpty();
        assertThat(declared.get("fields"))
            .as("the control fields of a version, each with its type, its list mark and "
                + "the number of values of its enumeration")
            .containsExactly("cluster:choice:false:8", "priority:choice:false:3",
                "size:choice:false:3", "component:text:true:0");
        assertThat(declared.get("relation_types"))
            .as("each relation type with its target status: duplicate_of closes into "
                + "obsolete (REA-0011 D18), depends_on names none")
            .containsExactly("depends_on:-", "duplicate_of:obsolete");
        assertThat(declared.get("usages"))
            .as("the scope uses priority and severity and none of the optional predicates "
                + "(DEC-0037 C5, REA-0011 S3)")
            .containsExactly("priority", "severity");
        assertThat(declared.get("workstreams")).containsExactly("1:default:true");
        assertThat(declared.get("counters"))
            .as("the counters the script opens, by view, with their mark and the selector "
                + "they still name: one per view, the workstream counter past the default "
                + "workstream's number 1")
            .containsExactly("item:0:item", "iteration:0:iteration", "milestone:0:milestone",
                "workstream:1:workstream");

        Map<String, Object> item = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "the first item of a bootstrapped scope",
            Field.STATUS.canonicalName(), "open")).answer();
        assertThat(item.get(Field.NUMBER.canonicalName()))
            .as("the service, under its own role, allocates from the item counter "
                + "the script opened")
            .isEqualTo(1L);
        assertThat(item)
            .as("a create makes a draft, in the status of the phase open it named "
                + "(REA-0011 D12)")
            .containsEntry("phase", "draft")
            .containsEntry(Field.STATUS.canonicalName(), "open");

        Map<String, Object> valued = items.create(scope, Acting.creating("probe-subject"), Map.of(
            Field.TITLE.canonicalName(), "an item with priority and severity",
            Field.STATUS.canonicalName(), "open",
            Field.PRIORITY.canonicalName(), "high",
            Field.SEVERITY.canonicalName(), "major")).answer();
        assertThat(valued)
            .as("the scope keeps the two properties it had before the usage existed")
            .containsEntry(Field.PRIORITY.canonicalName(), "high")
            .containsEntry(Field.SEVERITY.canonicalName(), "major");
        @SuppressWarnings("unchecked")
        Map<String, Object> predicates =
            (Map<String, Object>) valued.get(Field.PREDICATES.canonicalName());
        assertThat(predicates)
            .as("and its items answer none of the optional predicates")
            .doesNotContainKeys("reviewed", "approved", "verified");
    }

    /**
     * A call on the schema of a type the script declared is the first act of
     * the type: it takes the first place of its sequence, and the version a
     * {@code define} writes is no seed.
     */
    @Test
    void the_first_call_on_a_bootstrapped_type_takes_the_first_place_and_writes_no_seed()
            throws Exception {
        UUID scope = UUID.randomUUID();
        Container.ExecResult run = bootstrap(scope);
        assertThat(run.getExitCode()).as("psql said:%n%s", run.getStderr()).isZero();

        types.define(scope, "feature", Schemas.version(Schemas.optional("note", "text")),
            Set.of(), Acting.managingSchemas());

        Map<String, List<String>> declared = snapshot(scope);
        assertThat(declared.get("type_acts"))
            .as("the define is the first act of the type, naming its version 2")
            .containsExactly("feature:1:define:2");
        assertThat(declared.get("seeds"))
            .as("the version the script wrote stays a seed, the one define wrote is none")
            .containsExactly("feature:1:true", "feature:2:false", "bugfix:1:true",
                "chore:1:true", "test:1:true", "doc:1:true");
    }

    @Test
    void a_second_run_changes_nothing() throws Exception {
        UUID scope = UUID.randomUUID();
        Container.ExecResult first = bootstrap(scope);
        assertThat(first.getExitCode())
            .as("first run; psql said:%n%s", first.getStderr())
            .isZero();
        Map<String, List<String>> afterFirst = snapshot(scope);

        Container.ExecResult second = bootstrap(scope);
        assertThat(second.getExitCode())
            .as("second run; psql said:%n%s", second.getStderr())
            .isZero();
        assertThat(snapshot(scope))
            .as("every insert carries ON CONFLICT DO NOTHING and the one update "
                + "is a GREATEST, so a repeat leaves the scope as it was")
            .isEqualTo(afterFirst);
    }

    /** The shipped script, with the tenancy axis bound ahead of it as its header says. */
    private static Container.ExecResult bootstrap(UUID scope)
            throws IOException, InterruptedException {
        String script;
        try (InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(SCRIPT)) {
            assertThat(in).as("the script is on the classpath at " + SCRIPT).isNotNull();
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        return SubstrateDatabaseResource.psqlAsMigrator(
            "SET app.tenant_id = '" + TENANT + "';\n" + script,
            "tenant_id=" + TENANT, "scope_id=" + scope);
    }

    /**
     * What the scope carries, read as the administrator so the read itself
     * is not filtered by the policy it does not need to probe.
     */
    private static Map<String, List<String>> snapshot(UUID scope) throws SQLException {
        Map<String, List<String>> rows = new LinkedHashMap<>();
        try (Connection c = Db.asAdmin()) {
            rows.put("settings", column(c, scope, """
                SELECT max_planned_iterations || '/' || warn_planned_iterations || '/'
                       || max_memberships_per_iteration || '/' || warn_memberships_per_iteration
                  FROM worklist.scope_setting WHERE tenant_id = ?::uuid AND scope_id = ?::uuid
                """));
            rows.put("selectors", column(c, scope, """
                SELECT token FROM worklist.selector
                 WHERE tenant_id = ?::uuid AND scope_id = ?::uuid ORDER BY token
                """));
            rows.put("statuses", column(c, scope, """
                SELECT name FROM worklist.item_status
                 WHERE tenant_id = ?::uuid AND scope_id = ?::uuid ORDER BY rank
                """));
            rows.put("status_phases", column(c, scope, """
                SELECT name || ':' || phase FROM worklist.item_status
                 WHERE tenant_id = ?::uuid AND scope_id = ?::uuid ORDER BY rank
                """));
            rows.put("item_types", column(c, scope, """
                SELECT t.name || ':' || v.version || ':' || v.state || ':' || count(f.id)
                  FROM worklist.item_type t
                  JOIN worklist.type_schema_version v
                    ON v.tenant_id = t.tenant_id AND v.item_type_id = t.id
                  LEFT JOIN worklist.control_field f
                         ON f.tenant_id = v.tenant_id AND f.definition_version_id = v.id
                 WHERE t.tenant_id = ?::uuid AND t.scope_id = ?::uuid
                 GROUP BY t.id, t.name, v.version, v.state ORDER BY t.id, v.version
                """));
            rows.put("seeds", column(c, scope, """
                SELECT t.name || ':' || v.version || ':' || v.seed
                  FROM worklist.type_schema_version v
                  JOIN worklist.item_type t
                    ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
                 WHERE v.tenant_id = ?::uuid AND v.scope_id = ?::uuid
                 ORDER BY t.id, v.version
                """));
            rows.put("type_acts", column(c, scope, """
                SELECT t.name || ':' || a.sequence || ':' || a.kind || ':'
                       || coalesce(v.version::text, '-')
                  FROM worklist.item_type_act a
                  JOIN worklist.item_type t
                    ON t.tenant_id = a.tenant_id AND t.id = a.item_type_id
                  LEFT JOIN worklist.type_schema_version v
                         ON v.tenant_id = a.tenant_id AND v.id = a.definition_version_id
                 WHERE a.tenant_id = ?::uuid AND a.scope_id = ?::uuid
                 ORDER BY t.id, a.sequence
                """));
            rows.put("fields", column(c, scope, """
                SELECT f.name || ':' || f.type || ':' || f.many || ':' || count(ev.id)
                  FROM worklist.control_field f
                  JOIN worklist.type_schema_version v
                    ON v.tenant_id = f.tenant_id AND v.id = f.definition_version_id
                  JOIN worklist.item_type t
                    ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
                  LEFT JOIN worklist.enumeration_value ev
                         ON ev.tenant_id = f.tenant_id AND ev.enumeration_id = f.enumeration_id
                 WHERE f.tenant_id = ?::uuid AND f.scope_id = ?::uuid AND t.name = 'feature'
                 GROUP BY f.id, f.name, f.type, f.many ORDER BY f.id
                """));
            rows.put("enumeration_values", column(c, scope, """
                SELECT t.name || ':' || e.name || ':' || ev.value || ':' || ev.ordinal
                  FROM worklist.enumeration_value ev
                  JOIN worklist.enumeration e
                    ON e.tenant_id = ev.tenant_id AND e.id = ev.enumeration_id
                  JOIN worklist.type_schema_version v
                    ON v.tenant_id = e.tenant_id AND v.id = e.definition_version_id
                  JOIN worklist.item_type t
                    ON t.tenant_id = v.tenant_id AND t.id = v.item_type_id
                 WHERE ev.tenant_id = ?::uuid AND ev.scope_id = ?::uuid
                 ORDER BY t.id, e.name, ev.ordinal
                """));
            rows.put("relation_types", column(c, scope, """
                SELECT t.name || ':' || coalesce(s.name, '-')
                  FROM worklist.relation_type t
                  LEFT JOIN worklist.item_status s
                         ON s.tenant_id = t.tenant_id AND s.pk = t.target_status_pk
                 WHERE t.tenant_id = ?::uuid AND t.scope_id = ?::uuid ORDER BY t.rank
                """));
            rows.put("usages", column(c, scope, """
                SELECT name FROM worklist.scope_usage
                 WHERE tenant_id = ?::uuid AND scope_id = ?::uuid ORDER BY name
                """));
            rows.put("workstreams", column(c, scope, """
                SELECT number || ':' || token || ':' || is_default FROM worklist.workstream
                 WHERE tenant_id = ?::uuid AND scope_id = ?::uuid ORDER BY number
                """));
            rows.put("counters", column(c, scope, """
                SELECT n.view || ':' || n.high_water_mark || ':' || s.token
                  FROM worklist.number_space n
                  JOIN worklist.selector s ON s.tenant_id = n.tenant_id AND s.pk = n.selector_pk
                 WHERE n.tenant_id = ?::uuid AND n.scope_id = ?::uuid ORDER BY n.view
                """));
            c.rollback();
        }
        return rows;
    }

    private static List<String> column(Connection c, UUID scope, String sql)
            throws SQLException {
        List<String> values = new ArrayList<>();
        try (var st = c.prepareStatement(sql)) {
            st.setString(1, TENANT);
            st.setString(2, scope.toString());
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getString(1));
                }
            }
        }
        return values;
    }

    private static int highestAppliedMigration() throws SQLException {
        try (Connection c = Db.asAdmin();
             var st = c.prepareStatement("""
                 SELECT max(version::int) FROM worklist.flyway_schema_history
                  WHERE success AND version IS NOT NULL
                 """);
             ResultSet rs = st.executeQuery()) {
            rs.next();
            int version = rs.getInt(1);
            c.rollback();
            return version;
        }
    }

    /** The highest {@code V<n>__} this build ships under {@code db/migration}. */
    private static int highestShippedMigration() throws IOException {
        Path direct = Paths.get("src", "main", "resources", "db", "migration");
        Path dir = Files.isDirectory(direct)
            ? direct : Paths.get("backend").resolve(direct);
        try (Stream<Path> found = Files.list(dir)) {
            return found.map(f -> f.getFileName().toString())
                .filter(name -> name.matches("V\\d+__.*\\.sql"))
                .mapToInt(name -> Integer.parseInt(name.substring(1, name.indexOf("__"))))
                .max()
                .orElseThrow();
        }
    }
}

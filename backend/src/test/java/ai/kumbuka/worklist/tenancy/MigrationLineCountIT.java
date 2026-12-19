package ai.kumbuka.worklist.tenancy;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cold start of this service's migration line: an empty database, and
 * afterwards the schema {@code worklist} with every versioned migration on disk
 * applied and the schema at the highest of them.
 *
 * <p>The cold start itself -- the migrator without SUPERUSER and BYPASSRLS, the
 * runtime role the migration configures, the owners of the schema's objects,
 * the runtime role reaching its tables through its grants -- is measured by the
 * conformance kit against the image (isolation.ColdStartProbe,
 * isolation.MigratorAttributeProbe, isolation.ServiceRoleAttributeGuardProbe,
 * isolation.ServiceRolePrivilegeProbe). The count of this service's migration
 * files and its named table stay here.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class MigrationLineCountIT {

    @Test
    void flyway_creates_the_schema_and_its_table() throws SQLException, IOException {
        try (Connection c = Db.asAdmin()) {
            assertThat(scalar(c, "SELECT count(*) FROM information_schema.schemata "
                + "WHERE schema_name = 'worklist'"))
                .as("the service's named schema must exist after boot")
                .isEqualTo("1");

            assertThat(scalar(c, "SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'worklist' AND table_name = 'item'"))
                .as("V1 must have created the item table")
                .isEqualTo("1");

            // The expectation is counted from the migration directory rather
            // than written here as a number. A literal would have to be
            // maintained alongside every new migration, and the failure when
            // somebody forgets reads as "a migration did not apply" — which
            // sends the next reader looking at the database instead of at
            // this line. The two sources are genuinely different: one is the
            // files on disk, the other is what the database recorded running.
            long expected = countVersionedMigrationFiles();
            assertThat(expected)
                .as("the migration directory must have been found at all")
                .isPositive();

            // Only the versioned rows are counted. Flyway records its own
            // schema creation as an unversioned entry, and counting that as a
            // migration would make the assertion drift with the tool rather
            // than with the migration set.
            assertThat(scalar(c, "SELECT count(*) FROM worklist.flyway_schema_history "
                + "WHERE success AND version IS NOT NULL"))
                .as("every versioned migration on disk must have applied successfully")
                .isEqualTo(String.valueOf(expected));

            assertThat(scalar(c, "SELECT max(version::int) FROM worklist.flyway_schema_history "
                + "WHERE success AND version IS NOT NULL"))
                .as("and the schema must stand at the highest of them")
                .isEqualTo(String.valueOf(expected));
        }
    }

    /**
     * Counts {@code V<n>__*.sql} files in the migration directory.
     *
     * <p>Deliberately not a constant: this is the one number in the test that
     * would otherwise need editing every time a migration is added, and the
     * edit that gets forgotten produces a failure describing the wrong thing.
     */
    private static long countVersionedMigrationFiles() throws IOException {
        Path dir = Files.isDirectory(Paths.get("src/main/resources/db/migration"))
            ? Paths.get("src/main/resources/db/migration")
            : Paths.get("backend/src/main/resources/db/migration");
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> f.getFileName().toString())
                .filter(n -> n.matches("V\\d+__.*\\.sql"))
                .count();
        }
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }
}

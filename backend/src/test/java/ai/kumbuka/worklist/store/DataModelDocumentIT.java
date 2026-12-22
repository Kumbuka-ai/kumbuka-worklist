/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.store;

import ai.kumbuka.worklist.tenancy.MigrationHarness;
import ai.kumbuka.worklist.tenancy.TenantMigrationCallback;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Part 1 of the data model document against the line it describes: the line
 * is applied to an empty PostgreSQL of the production major, and every table
 * and column the catalogue then shows, with its type, whether it is required,
 * the keys of each table and the privileges of the runtime role, must stand
 * in the document as it is; the document may name nothing the catalogue does
 * not show.
 *
 * <p>The red probe plants a column on the catalogue as read, not in the
 * migrations or the document, and shows that the check names it.
 */
class DataModelDocumentIT {

    private static final String MIGRATOR = "document_migrator";
    private static final String MIGRATOR_PASSWORD = "test-only-document-password";

    private static MigrationHarness postgres;
    private static StoreCatalog catalog;

    @BeforeAll
    static void migrateTheLine() throws SQLException {
        postgres = MigrationHarness.start();
        asSuperuser("CREATE ROLE " + MIGRATOR + " LOGIN CREATEROLE NOSUPERUSER NOBYPASSRLS "
            + "PASSWORD '" + MIGRATOR_PASSWORD + "'",
            "GRANT CREATE ON DATABASE kumbuka TO " + MIGRATOR);
        Flyway.configure()
            .dataSource(postgres.jdbcUrl(), MIGRATOR, MIGRATOR_PASSWORD)
            .schemas(StoreParity.WORKLIST_SCHEMA)
            .defaultSchema(StoreParity.WORKLIST_SCHEMA)
            .createSchemas(true)
            .locations("classpath:db/migration")
            .callbacks(new TenantMigrationCallback())
            .load()
            .migrate();
        try (Connection c = DriverManager.getConnection(postgres.jdbcUrl(), postgres.username(),
                postgres.password())) {
            catalog = StoreCatalog.read(c, StoreParity.WORKLIST_SCHEMA, StoreParity.WORKLIST_ROLE);
        }
    }

    @AfterAll
    static void stopDatabase() {
        if (postgres != null) {
            postgres.close();
        }
    }

    @Test
    void the_line_creates_its_tables() {
        assertThat(catalog.tables()).as("the line must have created its tables").isNotEmpty();
    }

    @Test
    void the_document_states_what_the_catalogue_of_the_line_shows() throws IOException {
        assertThat(DataModelCheck.againstCatalog(catalog, DataModelDocument.read()))
            .as("the findings of Part 1 against the catalogue of the migrated line")
            .isEmpty();
    }

    /** The red probe: a column the line would have and the document does not describe. */
    @Test
    void a_column_planted_on_the_catalogue_is_reported() throws IOException {
        Map<String, Map<String, String>> tables = new TreeMap<>();
        catalog.tables().forEach((name, table) -> tables.put(name, new TreeMap<>(table)));
        tables.get("item").put("column planted_note",
            "type=text not_null=false default= identity= generated=");

        assertThat(DataModelCheck.againstCatalog(
                new StoreCatalog(catalog.schema(), catalog.role(), tables),
                DataModelDocument.read()))
            .containsExactly("the column item.planted_note is not in the document");
    }

    private static void asSuperuser(String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(postgres.jdbcUrl(), postgres.username(),
                postgres.password());
             Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }
}

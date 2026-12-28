/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import org.testcontainers.containers.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.Transferable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * An empty PostgreSQL of the production major, for a probe that drives the
 * migration set without the service.
 *
 * <p>A migration test that needs a database of its own, because it migrates
 * to a version before the head or stages rows a booted service would already
 * have migrated past, runs Flyway directly against this container.
 *
 * <p>The one class of the test tree that starts a database container apart
 * from {@link SubstrateDatabaseResource} (C22.3): an integration test that
 * starts its own database does it through here, which is how the test
 * taxonomy tells it from one that runs against nothing.
 */
public final class MigrationHarness implements AutoCloseable {

    private final PostgreSQLContainer<?> postgres;

    private MigrationHarness(PostgreSQLContainer<?> postgres) {
        this.postgres = postgres;
    }

    /** Starts an empty PostgreSQL of the production major. */
    public static MigrationHarness start() {
        PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(SubstrateDatabaseResource.POSTGRES_IMAGE)
                .withDatabaseName("kumbuka")
                .withUsername("postgres_admin")
                .withPassword("test-only-admin-password");
        postgres.start();
        return new MigrationHarness(postgres);
    }

    /** The JDBC url of the database {@code kumbuka}. */
    public String jdbcUrl() {
        return postgres.getJdbcUrl();
    }

    /** The container superuser. */
    public String username() {
        return postgres.getUsername();
    }

    public String password() {
        return postgres.getPassword();
    }

    /** What psql answered: its exit status and what it wrote to its two streams. */
    public record Psql(int exitCode, String stdout, String stderr) {
    }

    /**
     * Runs a psql script inside the database container against one of its
     * databases, as the role given, with the given {@code -v name=value}
     * variables.
     *
     * <p>Through psql itself rather than JDBC, because a script written for
     * psql uses its meta-commands and variable interpolation, which a JDBC
     * statement would not parse. The client is the container's own, so the
     * probe needs nothing installed on the machine running it.
     */
    public Psql psql(String database, String role, String password, String script,
                     String... variables) throws IOException, InterruptedException {
        return psql(database, role, password, List.of(), script, variables);
    }

    /**
     * Runs a psql script as {@link #psql(String, String, String, String, String...)}
     * does, after the statements {@code before}, each given to psql with
     * {@code -c} ahead of the {@code -f} of the script. psql runs its
     * {@code -c} and {@code -f} options in their order in one session, so a
     * transaction a statement before opens, and what it sets locally, is still
     * open when the script starts.
     */
    public Psql psql(String database, String role, String password, List<String> before,
                     String script, String... variables)
            throws IOException, InterruptedException {
        String path = "/tmp/script-" + UUID.randomUUID() + ".sql";
        postgres.copyFileToContainer(Transferable.of(script), path);
        List<String> command = new ArrayList<>(List.of(
            "env", "PGPASSWORD=" + password,
            "psql", "-X", "-h", "localhost", "-U", role, "-d", database));
        for (String variable : variables) {
            command.add("-v");
            command.add(variable);
        }
        for (String statement : before) {
            command.add("-c");
            command.add(statement);
        }
        command.add("-f");
        command.add(path);
        Container.ExecResult result = postgres.execInContainer(command.toArray(String[]::new));
        return new Psql(result.getExitCode(), result.getStdout(), result.getStderr());
    }

    /**
     * Writes a file into the database container and answers its path there,
     * for a script that psql reads beside it (the file of the scope names of
     * the copy). The client runs in the container, so that is where the file
     * has to lie.
     */
    public String file(String content) {
        String path = "/tmp/file-" + UUID.randomUUID() + ".tsv";
        postgres.copyFileToContainer(Transferable.of(content), path);
        return path;
    }

    @Override
    public void close() {
        postgres.stop();
    }
}

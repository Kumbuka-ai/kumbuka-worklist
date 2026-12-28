/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import org.testcontainers.containers.Container;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

/**
 * The database of {@link SubstrateDatabaseResource} with a cut-over behind
 * it, for a probe that calls the service on a copied stock: before the
 * service starts, the previous line is applied into the schema worklist under
 * the migrator, one scope of the stock of {@link CutoverStock} is planted in
 * it for the tenant of the tests, and the rename moves it to worklist_legacy,
 * as the superuser of the container. The service then builds its line in an
 * empty schema worklist, as the image of the store line does in a cut-over,
 * and the probe runs the copy with {@link #copy}.
 */
public class CutoverStoreResource extends SubstrateDatabaseResource {

    /** The scope of the stock, in the tenant of the tests. */
    public static final UUID SCOPE = UUID.fromString("00000000-0000-4000-8000-0000000000c9");

    @Override
    public Map<String, String> start() {
        Map<String, String> configuration = super.start();
        String url = configuration.get("test.db.url");
        CutoverStock.legacyLine(url, MIGRATOR_ROLE, MIGRATOR_PASSWORD);
        try (Connection migrator = DriverManager.getConnection(url, MIGRATOR_ROLE,
                 MIGRATOR_PASSWORD);
             Connection admin = DriverManager.getConnection(url,
                 configuration.get("test.db.admin.username"),
                 configuration.get("test.db.admin.password"))) {
            CutoverStock.stage(migrator, UUID.fromString(TENANT_ID), SCOPE, "c9");
            String renamed = CutoverStock.outcome(admin, CutoverStock.RENAME);
            if (!CutoverStock.NOT_REFUSED.equals(renamed)) {
                throw new IllegalStateException("the rename refused: " + renamed);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to stage the previous line", e);
        }
        return configuration;
    }

    /**
     * The name of the scope of the stock, as the file of the scope names of
     * the copy gives it; the probe publishes the scope under the same name.
     */
    public static final String SCOPE_NAME = "copied-c9";

    /**
     * Runs the copy of migration/ with psql inside the database container,
     * as the migrator, with the actor given and the file of the scope names
     * of the stock: one line, the tenant of the tests, {@link #SCOPE} and
     * {@link #SCOPE_NAME}; as the copy is run in a cut-over.
     */
    public static Container.ExecResult copy(String actor) throws IOException, InterruptedException {
        String scopes = fileInContainer(TENANT_ID + "\t" + SCOPE + "\t" + SCOPE_NAME + "\n");
        return psqlAsMigrator(CutoverStock.script(CutoverStock.COPY), "ON_ERROR_STOP=1",
            "actor=" + actor, "scopes=" + scopes);
    }
}

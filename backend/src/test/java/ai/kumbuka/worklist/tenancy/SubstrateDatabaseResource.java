/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.Transferable;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Boots the database the probes actually need: a real PostgreSQL, with the
 * real role shape the service runs under.
 *
 * <p><strong>Why not DevServices.</strong> A development datasource connects
 * as a superuser, and a superuser bypasses row-level security
 * unconditionally. Every isolation assertion made against it passes whether
 * the policies exist or not, so the suite would be green on a schema with the
 * security removed. The one thing this service most needs to prove is the one
 * thing that setup cannot prove.
 *
 * <p>So the container is started here and four roles are kept apart:
 *
 * <ul>
 *   <li><b>the administrator</b> — the container's own superuser. It stages
 *       the other roles and the neighbour, and the service never uses it.</li>
 *   <li><b>the migrator</b> — CREATEROLE, and deliberately nothing more.
 *       Creating the service role is the one privileged act the migration set
 *       performs; superuser would additionally hand it BYPASSRLS and make its
 *       DML untestable.</li>
 *   <li><b>the service role</b> — created by the migration itself, so the
 *       cold start is exercised rather than staged. Neither superuser nor
 *       BYPASSRLS, and — unlike in the sibling service this harness is copied
 *       from — the owner of nothing. It reaches its own tables through the
 *       privileges the migrations enumerate table by table, which is what
 *       lets a probe ask whether it
 *       holds TRUNCATE and get a meaningful answer.</li>
 *   <li><b>the provider role</b> — created here, carrying BYPASSRLS, holding
 *       no grant on this service's schema. It is the operator boundary's
 *       counterparty, and BYPASSRLS is the point: a role that bypasses every
 *       policy still cannot read a table it was never granted, which is what
 *       makes the boundary a missing privilege rather than a filter.</li>
 * </ul>
 *
 * <p>A stand-in for a neighbouring service's schema is created as well — an
 * ordinary table in {@code public}, which is where the memory engine lives.
 * It is a stand-in and not a dependency: this service must not know that
 * service exists, and building a real one here would import exactly the
 * coupling the architecture forbids. What the stand-in makes observable is
 * one instance of a general claim; the general claim itself — that the
 * service role holds nothing outside its own schema — is asserted against the
 * whole catalog by the conformance kit's {@code ServiceRoleConformanceProbe}, which needs no stand-in
 * and would also see a real neighbour.
 */
public class SubstrateDatabaseResource implements QuarkusTestResourceLifecycleManager {

    /** Production major. Chosen over the newest so the gate tests what runs. */
    public static final String POSTGRES_IMAGE = "postgres:16";

    /**
     * The migrating role. CREATEROLE, and deliberately NOT a superuser.
     *
     * <p>A migrator needs exactly one privilege the service does not have —
     * the right to create the service's role — and CREATEROLE is that
     * privilege. Giving it superuser instead would hand it BYPASSRLS as a
     * side effect, and a migration that bypasses row-level security is one
     * whose DML cannot be observed failing when it forgets the tenant
     * binding. The template this service establishes therefore migrates
     * unprivileged, which is also the safer thing to hand to the next five
     * services.
     *
     * <p>It is also the OWNER of this schema and of everything in it,
     * including the Flyway history table. That is the deliberate difference
     * from the sibling service, where ownership is handed to the runtime role
     * after every migration — see {@code V1__schema_and_roles.sql}.
     */
    public static final String MIGRATOR_ROLE = "kumbuka_worklist_migrator";
    public static final String MIGRATOR_PASSWORD = "test-only-migrator-password";

    /**
     * The service role. Created by {@code V1__schema_and_roles.sql} — NOT staged here, so
     * the cold start is real.
     */
    public static final String SERVICE_ROLE = "kumbuka_worklist";
    public static final String SERVICE_PASSWORD = "change-me-kumbuka-worklist";

    /** The provider role. Deliberately BYPASSRLS, deliberately ungranted. */
    public static final String PROVIDER_ROLE = "kumbuka_operator";
    public static final String PROVIDER_PASSWORD = "test-only-operator-password";

    /** The neighbouring service's stand-in: schema and table it owns, we do not. */
    public static final String NEIGHBOUR_SCHEMA = "public";
    public static final String NEIGHBOUR_TABLE = "memory";

    /**
     * The platform's role, and the read contract it publishes.
     *
     * <p>The directory view is owned by this role rather than by the container
     * superuser, which is what a deployment's owner-normalisation sweep
     * arranges. The distinction is load-bearing: a view without
     * {@code security_invoker} reads its base tables with its OWNER's
     * privileges, so a superuser-owned view is exempt from
     * {@code FORCE ROW LEVEL SECURITY} — and the failure is silent, because
     * the view returns rows and raises nothing.
     */
    public static final String PLATFORM_ROLE = "kumbuka";
    public static final String PLATFORM_SCHEMA = "platform";
    public static final String DIRECTORY_VIEW = "scope_access";

    /**
     * The tag vocabulary of the platform (sprint/210): the table, which this
     * service holds nothing on, and the view it reads tags through.
     *
     * <p>Built here after the contract kumbuka-server publishes for it, so the
     * suite runs before that release: {@code platform.tag} with its tokens per
     * scope, and {@code platform.tag_access}, the tag joined to the scope
     * directory, which publishes only the tags of scopes the bound subject may
     * see.
     */
    public static final String TAG_TABLE = "tag";
    public static final String TAG_VIEW = "tag_access";

    /**
     * The columns the view publishes, in the order V24 of the core declares
     * them.
     *
     * <p>Named here so that a probe can assert the SHAPE of the contract
     * rather than only its answers. The core is pinned at v0.10.0 and this
     * list is transcribed from its migration, not read back from the view
     * this class builds — a list read from the substrate would agree with the
     * substrate whatever the core says.
     */
    public static final java.util.List<String> DIRECTORY_COLUMNS = java.util.List.of(
        "scope_id", "tenant_id", "slug", "archived", "kind", "locked", "can_write");

    /** The scope the directory publishes to the probing subject. */
    public static final String PROBE_SCOPE_SLUG = "probe-scope";
    public static final String PROBE_SUBJECT = "probe-subject";

    /**
     * The tenancy axis and the scope under test. Fixed rather than random so
     * that the value in a failure message can be recognised, and matched to
     * the same two values in the test configuration.
     */
    public static final String TENANT_ID = "00000000-0000-0000-0000-000000000001";
    public static final String SCOPE_ID  = "00000000-0000-0000-0000-000000000010";

    private static PostgreSQLContainer<?> postgres;

    @Override
    public Map<String, String> start() {
        postgres = new PostgreSQLContainer<>(POSTGRES_IMAGE)
            .withDatabaseName("kumbuka")
            .withUsername("postgres_admin")
            .withPassword("test-only-admin-password");
        postgres.start();

        seedRolesAndNeighbour();

        Map<String, String> cfg = new HashMap<>();

        // The runtime connection: the service's own role, created by
        // V1__schema_and_roles.sql.
        cfg.put("quarkus.datasource.jdbc.url", postgres.getJdbcUrl());
        cfg.put("quarkus.datasource.username", SERVICE_ROLE);
        cfg.put("quarkus.datasource.password", SERVICE_PASSWORD);

        // The migrating connection: CREATEROLE, and nothing more than that.
        cfg.put("quarkus.flyway.jdbc-url", postgres.getJdbcUrl());
        cfg.put("quarkus.flyway.username", MIGRATOR_ROLE);
        cfg.put("quarkus.flyway.password", MIGRATOR_PASSWORD);

        // Raw-JDBC coordinates for the probes, which open their own
        // connections under each role to see what that role can actually do.
        cfg.put("test.db.url", postgres.getJdbcUrl());
        cfg.put("test.db.admin.username", postgres.getUsername());
        cfg.put("test.db.admin.password", postgres.getPassword());

        return cfg;
    }

    /**
     * Creates what the migration must not create: the migrating role itself,
     * the provider role, and a neighbouring service's table.
     *
     * <p>Neither belongs in this service's migration set. The provider role is
     * the platform's, and a service that created its own counterparty could
     * quietly grant it something. The neighbour is another service's schema,
     * and reaching into it from here is the coupling the architecture rules
     * out. Both are staged from the test harness because the assertions are
     * about relationships between things this service does not own.
     */
    private void seedRolesAndNeighbour() {
        try (Connection c = adminConnection(); Statement s = c.createStatement()) {
            // The migrator. CREATEROLE lets it create the service role in
            // V1__schema_and_roles.sql;
            // NOSUPERUSER NOBYPASSRLS mean its own DML is subject to the
            // policies, which is what makes a forgotten tenant binding in a
            // migration observable instead of accidentally harmless.
            s.execute("""
                DO $$ BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '%s') THEN
                        CREATE ROLE %s LOGIN CREATEROLE NOSUPERUSER NOBYPASSRLS PASSWORD '%s';
                    END IF;
                END $$;
                """.formatted(MIGRATOR_ROLE, MIGRATOR_ROLE, MIGRATOR_PASSWORD));
            s.execute("GRANT CREATE ON DATABASE " + postgres.getDatabaseName()
                + " TO " + MIGRATOR_ROLE);

            s.execute("""
                DO $$ BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '%s') THEN
                        CREATE ROLE %s LOGIN BYPASSRLS PASSWORD '%s';
                    END IF;
                END $$;
                """.formatted(PROVIDER_ROLE, PROVIDER_ROLE, PROVIDER_PASSWORD));

            stagePlatformDirectory(s);

            // The neighbour. Owned by the migrator, granted to nobody. Its
            // one row exists so that a successful read is distinguishable
            // from a permitted read that happens to find nothing.
            s.execute("CREATE TABLE IF NOT EXISTS " + NEIGHBOUR_SCHEMA + "." + NEIGHBOUR_TABLE
                + " (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), content text NOT NULL)");
            s.execute("INSERT INTO " + NEIGHBOUR_SCHEMA + "." + NEIGHBOUR_TABLE + " (content) "
                + "SELECT 'a neighbouring service owns this row' "
                + "WHERE NOT EXISTS (SELECT 1 FROM " + NEIGHBOUR_SCHEMA + "." + NEIGHBOUR_TABLE + ")");
        } catch (SQLException e) {
            throw new IllegalStateException("failed to stage the roles and the neighbour", e);
        }
    }

    /**
     * Reconstructs the platform's published read contract, as a deployment
     * has it: base tables under FORCE row-level security, a view over them in
     * its own schema, and the consuming role holding SELECT on the view and
     * nothing else.
     *
     * <p>Staged here rather than migrated, because none of it belongs to this
     * service. Building it in a migration would mean this service creates the
     * contract it consumes, and a consumer that can create its own contract
     * can widen it.
     */
    private void stagePlatformDirectory(Statement s) throws SQLException {
        s.execute("""
            DO $$ BEGIN
                IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '%s') THEN
                    CREATE ROLE %s NOSUPERUSER NOBYPASSRLS;
                END IF;
            END $$;
            """.formatted(PLATFORM_ROLE, PLATFORM_ROLE));

        // The columns V24 of the core reads: `locked` and `created_by` on the
        // scope, `muted` on the account. They are staged here because the
        // view below is derived from them and a substrate that omitted them
        // could not reproduce the view's answers — only its column list.
        s.execute("""
            CREATE TABLE IF NOT EXISTS public.scope (
                id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id uuid NOT NULL,
                slug text NOT NULL,
                kind text NOT NULL,
                archived boolean NOT NULL DEFAULT false,
                locked boolean NOT NULL DEFAULT false,
                created_by text)
            """);
        s.execute("""
            CREATE TABLE IF NOT EXISTS public.user_account (
                id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id uuid NOT NULL,
                subject text NOT NULL,
                status text NOT NULL DEFAULT 'active',
                muted boolean NOT NULL DEFAULT false)
            """);

        for (String table : new String[] {"scope", "user_account"}) {
            s.execute("ALTER TABLE public." + table + " ENABLE ROW LEVEL SECURITY");
            s.execute("ALTER TABLE public." + table + " FORCE  ROW LEVEL SECURITY");
            s.execute("DROP POLICY IF EXISTS " + table + "_tenant_isolation ON public." + table);
            s.execute("CREATE POLICY " + table + "_tenant_isolation ON public." + table
                + " USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
                + " WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)");
        }

        s.execute("CREATE SCHEMA IF NOT EXISTS " + PLATFORM_SCHEMA);
        s.execute("REVOKE ALL ON SCHEMA " + PLATFORM_SCHEMA + " FROM PUBLIC");
        // The test view differs from the deployment view in one respect: the
        // subject filter is tolerant of an unbound session — that is,
        // {@code app.subject} being empty falls back to matching any active
        // account of the tenant. Deployment forbids this and it is here for
        // one reason: the domain-level tests do not run through the surface,
        // so no {@link ScopeDirectory} call reaches the session to bind
        // {@code app.subject}, and a projection that reads the view would
        // otherwise be unable to resolve any scope slug. Surface-level tests
        // bind the subject before reaching the domain, so the stricter check
        // still runs there and the stranger-visibility probes stay red-state
        // enforceable.
        // The view in the shape V24 of the core publishes it (kumbuka-server
        // v0.10.0, `V24__platform_read_contract.sql`): seven columns, and no
        // `kind = 'project'` filter — a service addresses all three kinds now
        // and refuses the ones it does not serve ITSELF, with a reason, rather
        // than being unable to see them.
        //
        // `can_write` is transcribed from the core's own derivation, term for
        // term, and not simplified: a locked scope refuses every
        // service-channel write, and a muted member loses shared writes while
        // keeping their private scope. Simplifying it here would make the
        // substrate answer differently from the deployment in exactly the
        // cases the probes are about.
        //
        // The one departure from the deployment view is the subject filter,
        // and it is the one this harness always had: `app.subject` being
        // unbound falls back to the probe subject, because the domain-level
        // tests do not run through the surface and so never reach a
        // ScopeDirectory call that binds it. The fallback names ONE subject
        // rather than admitting any active account, which the earlier form
        // did: a second account in the tenant — the muted member the
        // write-right probes need — would otherwise make the join produce two
        // rows per scope, with DIFFERENT `can_write`, and a query that reads
        // the first of them would answer by row order. Surface-level tests bind
        // the subject before reaching the domain, so the stricter check still
        // runs there and the stranger-visibility probes stay red-state
        // enforceable. The private-scope author check is written against the
        // bound subject alone, so under that fallback an authored private
        // scope is invisible — which is the deployment's answer too.
        s.execute("""
            CREATE OR REPLACE VIEW platform.scope_access AS
                SELECT sc.id AS scope_id, sc.tenant_id, sc.slug, sc.archived,
                       sc.kind, sc.locked,
                       (NOT sc.locked AND (sc.kind = 'private' OR NOT ua.muted)) AS can_write
                FROM public.scope sc
                JOIN public.user_account ua ON ua.tenant_id = sc.tenant_id
                WHERE sc.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
                  AND ua.subject = COALESCE(
                          NULLIF(current_setting('app.subject', true), ''), '%s')
                  AND ua.status   = 'active'
                  AND (sc.kind <> 'private'
                       OR sc.created_by IS NULL
                       OR sc.created_by = NULLIF(current_setting('app.subject', true), ''))
            """.formatted(PROBE_SUBJECT));

        // The owner-normalisation sweep, in the one respect this suite cares
        // about: the view must not be owned by a superuser.
        s.execute("ALTER TABLE public.scope        OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER TABLE public.user_account OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER VIEW  platform.scope_access OWNER TO " + PLATFORM_ROLE);

        stageTagVocabulary(s);

        // The grants are NOT issued here, and the omission is deliberate. The
        // service role does not exist yet — the migration creates it during
        // boot, which is after this runs — and in a deployment the platform
        // grants to a role the platform knows about, in its own migration.
        // PlatformFixture issues them once the role exists, which is also the
        // order a deployment has.

        // One project scope, and a subject that is an active member of its tenant.
        s.execute("SELECT set_config('app.tenant_id', '" + TENANT_ID + "', false)");
        s.execute("INSERT INTO public.scope (id, tenant_id, slug, kind) "
            + "SELECT '" + SCOPE_ID + "', '" + TENANT_ID + "', '" + PROBE_SCOPE_SLUG + "', 'project' "
            + "WHERE NOT EXISTS (SELECT 1 FROM public.scope WHERE id = '" + SCOPE_ID + "')");
        s.execute("INSERT INTO public.user_account (tenant_id, subject) "
            + "SELECT '" + TENANT_ID + "', '" + PROBE_SUBJECT + "' "
            + "WHERE NOT EXISTS (SELECT 1 FROM public.user_account "
            + "WHERE subject = '" + PROBE_SUBJECT + "')");
        s.execute("RESET app.tenant_id");
    }

    /**
     * The platform's tag vocabulary, in the shape of the contract kumbuka-server
     * publishes for sprint/210.
     *
     * <p>{@code platform.tag}: one row per token and scope, {@code declared} or
     * {@code withdrawn}, under the same forced tenant policy as the scope it
     * belongs to. The scope reference points at {@code public.scope}, which is
     * where this harness keeps what the core calls {@code platform.scope}.
     *
     * <p>{@code platform.tag_access}: the tag joined to {@code platform.scope_access}
     * over {@code scope_id}, so it inherits that view's tenant and subject filter
     * term for term and publishes only the tags of scopes the bound subject may
     * see. Owned by the platform role, like the scope view, and the service role
     * is granted SELECT on it and nothing on the table -- by
     * {@link ai.kumbuka.worklist.platform.PlatformFixture}, once the role exists.
     */
    private void stageTagVocabulary(Statement s) throws SQLException {
        s.execute("""
            CREATE TABLE IF NOT EXISTS platform.tag (
                id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id    uuid NOT NULL,
                scope_id     uuid NOT NULL REFERENCES public.scope (id),
                token        text NOT NULL CHECK (token ~ '^[a-z0-9][a-z0-9:-]{0,62}$'),
                description  text,
                status       text NOT NULL DEFAULT 'declared'
                                 CHECK (status IN ('declared', 'withdrawn')),
                created_by   text NOT NULL,
                created_at   timestamptz NOT NULL DEFAULT now(),
                withdrawn_at timestamptz,
                UNIQUE (scope_id, token))
            """);
        s.execute("ALTER TABLE platform.tag ENABLE ROW LEVEL SECURITY");
        s.execute("ALTER TABLE platform.tag FORCE  ROW LEVEL SECURITY");
        s.execute("DROP POLICY IF EXISTS tag_tenant_isolation ON platform.tag");
        s.execute("CREATE POLICY tag_tenant_isolation ON platform.tag"
            + " USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
            + " WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)");
        s.execute("""
            CREATE OR REPLACE VIEW platform.tag_access AS
                SELECT t.id AS tag_id, t.scope_id, t.token, t.description, t.status
                FROM platform.tag t
                JOIN platform.scope_access sa ON sa.scope_id = t.scope_id
            """);
        // The platform reaches its own schema: the key from platform.tag onto
        // the scope is checked under the table's owner when a scope row is
        // removed, and that check reads platform.tag.
        s.execute("GRANT USAGE ON SCHEMA " + PLATFORM_SCHEMA + " TO " + PLATFORM_ROLE);
        s.execute("ALTER TABLE platform.tag      OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER VIEW  platform.tag_access OWNER TO " + PLATFORM_ROLE);
    }

    /**
     * Runs a psql script inside the database container, connected as the
     * migrator, with the given {@code -v name=value} variables.
     *
     * <p>Through psql itself rather than JDBC, because a script written for
     * psql uses its meta-commands and variable interpolation, which a JDBC
     * statement would not parse. The client is the container's own, so the
     * probe needs nothing installed on the machine running it.
     */
    public static Container.ExecResult psqlAsMigrator(String script, String... variables)
            throws IOException, InterruptedException {
        String path = "/tmp/probe-" + UUID.randomUUID() + ".sql";
        postgres.copyFileToContainer(Transferable.of(script), path);
        List<String> command = new ArrayList<>(List.of(
            "env", "PGPASSWORD=" + MIGRATOR_PASSWORD,
            "psql", "-X", "-h", "localhost", "-U", MIGRATOR_ROLE,
            "-d", postgres.getDatabaseName()));
        for (String variable : variables) {
            command.add("-v");
            command.add(variable);
        }
        command.add("-f");
        command.add(path);
        return postgres.execInContainer(command.toArray(String[]::new));
    }

    /**
     * Writes a file into the database container and answers its path there,
     * for a script that psql reads beside it, as {@link #psqlAsMigrator} runs
     * it.
     */
    public static String fileInContainer(String content) {
        String path = "/tmp/probe-" + UUID.randomUUID() + ".tsv";
        postgres.copyFileToContainer(Transferable.of(content), path);
        return path;
    }

    private Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @Override
    public void stop() {
        if (postgres != null) {
            postgres.stop();
            postgres = null;
        }
    }
}

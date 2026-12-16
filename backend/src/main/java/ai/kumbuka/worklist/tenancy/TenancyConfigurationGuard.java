/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.config.ConfigValue;

import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

/**
 * Refuses to start without a tenant (C19.2).
 *
 * <h2>Why the value has no default</h2>
 *
 * A guessed tenant is the one fault row-level security cannot catch. Every
 * layer below this one — the ORM filter, the transaction-local session
 * setting, the policy — enforces the axis it is GIVEN; none of them can know
 * the value it was given is another estate's. A default therefore does not
 * make the service tolerant of a missing setting, it makes it read and write
 * somebody else's tenant confidently, and the deployment reports a clean
 * start. One installation serves one tenant (ADR-0035), and which one is the
 * installation's to say. A sentinel standing in for an unset variable is a
 * default by another name, and is refused as what it is: not a uuid.
 *
 * <h2>Why the check sits in two places and is written once</h2>
 *
 * The application's start and the migration run are two entries, and the
 * migration run is the earlier and the more damaging of the two: a migration
 * that seeds or backfills rows for the configured tenant has run before a
 * startup observer fires. So {@link TenantMigrationCallback} calls this before
 * every migration, {@link ConfiguredTenantResolver} calls it for the value it
 * answers, and the observer below calls it for a boot that migrates nothing —
 * an already-current database, or a deployment with migrate-at-start off. One
 * check, three callers; a second copy is how they would come to disagree about
 * what counts as set.
 *
 * <p><strong>Empty is not set.</strong> An exported-but-empty environment
 * variable is the ordinary shape of a misconfigured deployment — a compose
 * file with the value left off, a secret that resolved to nothing — and it
 * arrives as a present key with a blank value rather than as an absent one.
 * Treating it as set is how an empty string reaches a uuid cast and fails
 * there instead, with a message about SQL and no mention of the setting.
 *
 * <h2>Reach, stated rather than implied</h2>
 *
 * This refuses a value that is absent, unresolvable, blank, or not a uuid. It
 * cannot tell a well-formed tenant id that is WRONG from the right one — no
 * configuration guard can — and it does not pretend to.
 */
@ApplicationScoped
public class TenancyConfigurationGuard {

    /**
     * The name of this service, lower case: the one place in the tenancy
     * template that spells it. The key and the environment variable below are
     * derived from it.
     */
    public static final String SERVICE = "worklist";

    /** The tenancy axis for this deployment: {@code <service>.tenant-id}. */
    public static final String TENANT_KEY = SERVICE + ".tenant-id";

    /** The environment variable that serves {@link #TENANT_KEY}: {@code <SERVICE>_TENANT_ID}. */
    public static final String TENANT_VARIABLE = TENANT_KEY.replace('.', '_').replace('-', '_')
        .toUpperCase(Locale.ROOT);

    /**
     * The boot path that migrates nothing.
     *
     * <p>Observing the startup event rather than eagerly constructing this
     * bean: the value is read here and nowhere else in this class, so an
     * injection point would be a second place the same question is asked, and
     * a lazily constructed bean would be asked at the first request rather
     * than at the start — which is a running deployment answering calls with
     * no tenant, exactly what this refuses. At the platform's priority, so
     * that the refusal comes before any observer of the service's own.
     */
    void refuseToStartWithoutTheAxis(
            @Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) StartupEvent event) {
        requireConfigured(ConfigProvider.getConfig());
    }

    /**
     * The tenant, or a refusal naming the key and the variable.
     *
     * <p>Takes the {@link Config} rather than reaching for the ambient one, so
     * that the check can be run against a configuration a test assembles — in
     * particular against the shipped {@code application.properties} with no
     * environment behind it, which is the only way to observe that the default
     * is gone rather than that a test happened to set the value.
     *
     * @return the configured tenant
     * @throws IllegalStateException when it is absent, unresolvable, blank, or
     *                               not a uuid
     */
    public static UUID requireConfigured(Config config) {
        Optional<String> value = read(config);

        if (value.isEmpty() || value.get().isBlank()) {
            throw refused(value.isEmpty()
                ? TenancyLog.StartProblem.TENANT_NOT_SET
                : TenancyLog.StartProblem.TENANT_EMPTY, new IllegalStateException(
                "'" + TENANT_KEY + "' is " + (value.isEmpty() ? "not set" : "empty")
                    + ", and this service will not start without it. It names the estate "
                    + "this installation serves; one installation serves one tenant, and "
                    + "the value is never guessed, defaulted or inferred — a wrongly "
                    + "resolved tenant produces well-formed queries against the wrong "
                    + "estate's data, which row-level security cannot catch because "
                    + "nothing about such a query is malformed. Set the environment "
                    + "variable " + TENANT_VARIABLE + " to the estate's tenant id."));
        }

        try {
            return UUID.fromString(value.get().strip());
        } catch (IllegalArgumentException notAUuid) {
            throw refused(TenancyLog.StartProblem.TENANT_NOT_A_UUID, new IllegalStateException(
                "'" + TENANT_KEY + "' is set to something that is not a uuid. A tenant id "
                    + "is a uuid; a value of another shape would reach the session "
                    + "binding and fail there, in a message about a cast rather than "
                    + "about this setting. Set " + TENANT_VARIABLE + " to the estate's "
                    + "tenant id.", notAUuid));
        }
    }

    /**
     * The raw value, an empty text for a key present with a blank value, or
     * an empty Optional for an absent key and for a value that cannot be
     * resolved at all.
     *
     * <p>{@code getConfigValue} and not {@code getOptionalValue}: the optional
     * form converts an empty string to an absent value, so a guard reading it
     * would report "not set" for an exported-but-empty variable, which is the
     * case an operator most needs named correctly. A property written as a
     * reference to an absent variable raises rather than answering, in the
     * wording of the expansion machinery; caught here, it arrives at the
     * caller as the absent key it is, named by this service.
     */
    private static Optional<String> read(Config config) {
        try {
            ConfigValue raw = config.getConfigValue(TENANT_KEY);
            return raw == null ? Optional.empty() : Optional.ofNullable(raw.getValue());
        } catch (NoSuchElementException unresolvable) {
            return Optional.empty();
        }
    }

    /**
     * The refusal of the start, written on a line of its own before it is
     * thrown (C13.3, WARN: the deployment's configuration). The log format
     * prints no exception (C13.1), so a reason carried only by the exception
     * would leave an operator with a start that failed and no word why. The
     * line names the problem; neither the line nor the exception repeats the
     * value that was wrong.
     */
    private static IllegalStateException refused(TenancyLog.StartProblem problem,
                                                 IllegalStateException refusal) {
        TenancyLog.startRefused(problem);
        return refusal;
    }
}

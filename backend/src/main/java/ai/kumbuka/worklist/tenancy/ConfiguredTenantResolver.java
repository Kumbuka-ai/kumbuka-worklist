/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.Config;

import java.util.UUID;

/**
 * The substrate's tenant resolver: one configured tenant for the whole
 * deployment.
 *
 * <p>The service authenticates against the tenant realm, so an authenticated
 * caller is by construction a caller of this deployment's tenant. Deriving a
 * per-request tenant from an organisation claim is the multi-tenant edition's
 * business and is deliberately absent here: the substrate establishes the
 * axis and its enforcement, not the directory that populates it. Everything
 * downstream — the ORM filter, the GUC, the policy — is indifferent to which
 * of the two produced the value, which is why the second can be added later
 * without touching any of them.
 *
 * <p>The value is judged by {@link TenancyConfigurationGuard#requireConfigured}
 * on every call, the method the start-up observer and the migration callback
 * call, and is not held here. Injected as a {@code UUID}, an empty or
 * malformed value would fail in the container's own configuration validation,
 * with a message that names the key and not the variable to set; and a copy
 * held here would be a second place holding the axis. In a started
 * application the value has already passed the guard, so the call answers.
 */
@ApplicationScoped
public class ConfiguredTenantResolver implements TenantResolver {

    private final Config config;

    @Inject
    ConfiguredTenantResolver(Config config) {
        this.config = config;
    }

    @Override
    public UUID currentTenant() {
        return TenancyConfigurationGuard.requireConfigured(config);
    }
}

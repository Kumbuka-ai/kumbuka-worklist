/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import ai.kumbuka.worklist.fixture.LogLines;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.LogRecord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The deployment's tenant is mandatory, and the service does not start
 * without it (C19.2): {@link TenancyConfigurationGuard#requireConfigured},
 * observed refusing each unusable value against a configuration the test
 * assembles, and answering the tenant of a usable one.
 *
 * <p>The guard is a copy of the canonical tenancy template; that the shipped
 * configuration names the variable with no default and that the guard observes
 * the start is the kit's {@code TenancyConfigurationGuardProbe}. What stays
 * here is the refusal as this service meets it: the key and the variable of
 * the worklist, and the line each refusal leaves in the log before it is
 * thrown.
 */
class TenancyStartRefusalTest {

    private static final String KEY = "worklist.tenant-id";
    private static final String VARIABLE = "WORKLIST_TENANT_ID";
    private static final UUID TENANT = UUID.fromString("3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f");

    @Test
    void a_tenant_that_is_set_is_answered() {
        assertThat(TenancyConfigurationGuard.requireConfigured(configOf(KEY, " " + TENANT + " ")))
            .isEqualTo(TENANT);
    }

    @Test
    void an_absent_key_refuses_the_start_and_names_the_variable() {
        assertThatThrownBy(() -> TenancyConfigurationGuard.requireConfigured(configOf()))
            .as("RED STATE, observed: no key at all refuses the start, naming the key and "
                + "the variable to set")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(KEY + "' is not set")
            .hasMessageContaining(VARIABLE);
    }

    @Test
    void a_key_whose_variable_is_unresolved_refuses_the_start_as_absent() {
        Config unresolved = new SmallRyeConfigBuilder()
            .addDefaultInterceptors()
            .withSources(new PropertiesConfigSource(Map.of(KEY, "${" + VARIABLE + "}"),
                "a file that names the variable", 250))
            .build();
        assertThatThrownBy(() -> TenancyConfigurationGuard.requireConfigured(unresolved))
            .as("RED STATE, observed: a reference to a variable nobody set is refused as "
                + "the absent key it is, in the service's words")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(KEY + "' is not set");
    }

    @Test
    void an_empty_value_refuses_the_start_as_empty() {
        for (String empty : List.of("", "   ")) {
            assertThatThrownBy(() -> TenancyConfigurationGuard.requireConfigured(
                    configOf(KEY, empty)))
                .as("RED STATE, observed: value '%s' is refused as empty, not as absent", empty)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(KEY + "' is empty")
                .hasMessageContaining(VARIABLE);
        }
    }

    @Test
    void a_value_that_is_no_uuid_refuses_the_start() {
        assertThatThrownBy(() -> TenancyConfigurationGuard.requireConfigured(
                configOf(KEY, VARIABLE + "_UNSET")))
            .as("RED STATE, observed: a sentinel standing in for an unset variable is a "
                + "default by another name, and is refused as what it is: not a uuid")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("is set to something that is not a uuid")
            .hasMessageContaining(VARIABLE);
    }

    @Test
    void each_refusal_stands_in_a_log_line_of_its_own_without_the_value() {
        List<LogRecord> lines = LogLines.of(TenancyLog.class, () -> {
            try {
                TenancyConfigurationGuard.requireConfigured(configOf(KEY, "zqvaluezq"));
            } catch (IllegalStateException refused) {
                // The refusal is the subject of the cases above; here its log line is.
            }
        });
        assertThat(lines).hasSize(1);
        assertThat(LogLines.text(lines.get(0)))
            .isEqualTo("start refused: TENANT_NOT_A_UUID")
            .doesNotContain("zqvaluezq");
    }

    private static Config configOf(String... namesAndValues) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            properties.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return new SmallRyeConfigBuilder()
            .withSources(new PropertiesConfigSource(properties, "the test's own", 100))
            .build();
    }
}

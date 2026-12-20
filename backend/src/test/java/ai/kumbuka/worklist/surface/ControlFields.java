/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import io.restassured.http.ContentType;
import io.restassured.response.Response;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The item types and schema versions the probes of the control fields write,
 * as a caller holding {@code worklist.schema.manage} writes them: declared with
 * {@code type_declare}, defined with {@code define}, put into force with
 * {@code activate}, each over REST at the collection of the item view.
 */
public final class ControlFields {

    /** The type every probe of the control fields declares. */
    public static final String DEFECT = "defect";

    private ControlFields() {
    }

    /** {@code type_declare} over REST, answered as it came. */
    public static Response declare(String scope, String name) {
        return given().contentType(ContentType.JSON).body(Map.of("name", name))
            .post("/api/" + scope + "/item:type_declare");
    }

    /** {@code define} over REST, answered as it came. */
    public static Response define(String scope, String type, Map<String, Object> version) {
        return given().contentType(ContentType.JSON)
            .body(Map.of("type", type, "fields", version))
            .post("/api/" + scope + "/item:define");
    }

    /** {@code activate} over REST, answered as it came. */
    public static Response activate(String scope, String type, int version) {
        return given().contentType(ContentType.JSON)
            .body(Map.of("type", type, "version", version))
            .post("/api/" + scope + "/item:activate");
    }

    /**
     * Declares the type, defines its first version with the schema given and
     * puts it into force, each call carried out.
     */
    public static void inForce(String scope, String type, Map<String, Object> version) {
        Response declared = declare(scope, type);
        assertThat(declared.statusCode()).as("type_declare: %s", declared.asString())
            .isEqualTo(200);
        Response defined = define(scope, type, version);
        assertThat(defined.statusCode()).as("define: %s", defined.asString()).isEqualTo(200);
        Response activated = activate(scope, type, 1);
        assertThat(activated.statusCode()).as("activate: %s", activated.asString())
            .isEqualTo(200);
    }

    /**
     * The schema of the defect: a required choice {@code severity} of the
     * enumeration {@code severity} (low, high), an optional text {@code note},
     * an optional list of texts {@code labels} and an optional date {@code due}.
     */
    public static Map<String, Object> defect() {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("schema", List.of(
            field("severity", "choice", false, true, "severity"),
            field("note", "text", false, false, null),
            field("labels", "text", true, false, null),
            field("due", "date", false, false, null)));
        version.put("enumerations", List.of(Map.of("name", "severity",
            "values", List.of("low", "high"))));
        return version;
    }

    /** One field of a schema as {@code define} takes it. */
    public static Map<String, Object> field(String name, String type, boolean many,
                                            boolean required, String enumeration) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("type", type);
        if (enumeration != null) {
            field.put("enumeration", enumeration);
        }
        field.put("many", many);
        field.put("required", required);
        return field;
    }
}

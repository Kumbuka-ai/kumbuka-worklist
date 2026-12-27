/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import ai.kumbuka.worklist.surface.Mcp;
import ai.kumbuka.worklist.tenancy.Db;
import ai.kumbuka.worklist.tenancy.SubstrateDatabaseResource;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the probes of a write of control fields in one scope, over
 * REST and MCP, and what they read of an item: its token, its change time and
 * its acts, the acts as the runtime role reads them with the tenant bound.
 * The item is created over REST, as the identity the test holds at the time.
 */
final class ControlFieldCalls {

    /** The two surfaces a call is made on. */
    enum Way { REST, MCP }

    /** What a write that changes nothing leaves as it was: the token, the change time, the acts. */
    record State(String token, String changedAt, long acts) {
    }

    private static final UUID TENANT = UUID.fromString(SubstrateDatabaseResource.TENANT_ID);

    private final String slug;

    ControlFieldCalls(String slug) {
        this.slug = slug;
    }

    /** An intake of the type given with the values given: an item in phase open. */
    Response intake(String type, Map<String, Object> values) {
        Response created = given().contentType(ContentType.JSON)
            .body(Map.of("title", "an intake", "type", type, "values", values))
            .post(collection() + "?submit=true");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    /** A draft of the type given with the values given; of no type where it is {@code null}. */
    Response draft(@Nullable String type, Map<String, Object> values) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "a draft");
        if (type != null) {
            body.put("type", type);
        }
        body.put("values", values);
        Response created = given().contentType(ContentType.JSON)
            .body(body)
            .post(collection());
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created;
    }

    /** The read of an item over REST, answered. */
    Response read(Response item) {
        Response read = given().get(path(item));
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read;
    }

    /** The values the read of an item answers now. */
    Map<String, Object> valuesOf(Response item) {
        return read(item).jsonPath().getMap("fields.values");
    }

    /** An update of the fields given under the token given, on the surface given. */
    Response write(Way way, Response item, String token, Map<String, Object> fields) {
        if (way == Way.REST) {
            return given().contentType(ContentType.JSON)
                .header("If-Match", "\"" + token + "\"")
                .body(fields)
                .patch(path(item));
        }
        return Mcp.call("worklist_update", Map.of("address", address(item),
            "conflict_token", token, "fields", fields));
    }

    /** The submit of a draft under its current token, on the surface given. */
    Response submit(Way way, Response draft) {
        String token = read(draft).jsonPath().getString("conflict_token");
        if (way == Way.REST) {
            return given().contentType(ContentType.JSON)
                .header("If-Match", "\"" + token + "\"")
                .post(path(draft) + ":submit");
        }
        return Mcp.call("worklist_submit", Map.of("address", address(draft),
            "conflict_token", token));
    }

    /** The type the read of an item answers now; {@code null} for an item of no type. */
    @Nullable String typeOf(Response item) {
        return read(item).jsonPath().getString("fields.type");
    }

    /** The token, change time and number of acts of an item, read now. */
    State state(Response item) throws SQLException {
        Response read = read(item);
        return new State(read.jsonPath().getString("conflict_token"),
            read.jsonPath().getString("fields.changed_at"),
            acts(item.jsonPath().getString("fields.id")));
    }

    /** The answer of a call that was taken: the item it answers. */
    static Map<String, Object> taken(Way way, Response response) {
        if (way == Way.REST) {
            assertThat(response.statusCode()).as("taken: %s", response.asString())
                .isEqualTo(200);
            return response.jsonPath().getMap("");
        }
        return Mcp.answer(response);
    }

    /** The envelope of a refused call: reason, message and data. */
    static Map<String, Object> refused(Way way, Response response) {
        if (way == Way.REST) {
            assertThat(response.statusCode()).as("refused: %s", response.asString())
                .isBetween(400, 499);
            return response.jsonPath().getMap("");
        }
        return Mcp.refusal(response);
    }

    /** The paths a refusal names under {@code data.offenders}. */
    @SuppressWarnings("unchecked")
    static List<String> offenders(Map<String, Object> refusal) {
        Map<String, Object> data = (Map<String, Object>) refusal.get("data");
        return data == null ? List.of() : (List<String>) data.get("offenders");
    }

    /** A refusal without the reference of the failure, which differs from call to call. */
    static Map<String, Object> withoutReference(Map<String, Object> refusal) {
        return withoutData(refusal, "reference");
    }

    /** A refusal without the address of the item it names. */
    static Map<String, Object> withoutAddress(Map<String, Object> refusal) {
        return withoutData(refusal, "address");
    }

    /**
     * The answer of a taken write about one item without what must differ
     * between two items because they are two, so that the answers about two
     * items can be compared. It removes exactly these, and nothing else:
     *
     * <ul>
     *   <li>{@code address}, the address of the item, which names it;</li>
     *   <li>{@code conflict_token} beside the field map and {@code
     *       fields.conflict_token} inside it, the token each item carries of
     *       its own;</li>
     *   <li>{@code fields.id}, the id of the item;</li>
     *   <li>{@code fields.number}, the number the item was given in the item
     *       space of the scope;</li>
     *   <li>{@code fields.created_at} and {@code fields.changed_at}, the times
     *       each item was created and last changed;</li>
     *   <li>in each text under {@code next}, the address of the item, which is
     *       put as {@code <address>}; the call and every other word of the
     *       text stay.</li>
     * </ul>
     *
     * <p>Every other member stays as answered, the values, the status, the
     * phase and the calls under {@code next} among them. An answer without
     * an address fails here rather than being compared.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> withoutIdentity(Map<String, Object> answer) {
        Map<String, Object> copy = new LinkedHashMap<>(answer);
        Object item = copy.remove("address");
        assertThat(item).as("the answer names its item: %s", answer).isInstanceOf(String.class);
        String address = (String) item;
        copy.remove("conflict_token");
        if (copy.get("fields") instanceof Map<?, ?> fields) {
            Map<String, Object> rest = new LinkedHashMap<>((Map<String, Object>) fields);
            for (String member : List.of("id", "number", "created_at", "changed_at",
                    "conflict_token")) {
                rest.remove(member);
            }
            copy.put("fields", rest);
        }
        if (copy.get("next") instanceof List<?> next) {
            copy.put("next", next.stream()
                .map(step -> step instanceof Map<?, ?> named ? withoutAddressIn(named, address)
                    : step)
                .toList());
        }
        return copy;
    }

    /** One step of {@code next} with the address given put as {@code <address>} in its texts. */
    private static Map<Object, Object> withoutAddressIn(Map<?, ?> step, String address) {
        Map<Object, Object> copy = new LinkedHashMap<>();
        step.forEach((key, text) -> copy.put(key, text instanceof String words
            ? words.replace(address, "<address>") : text));
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> withoutData(Map<String, Object> refusal, String member) {
        Map<String, Object> copy = new LinkedHashMap<>(refusal);
        if (copy.get("data") instanceof Map<?, ?> data) {
            Map<String, Object> rest = new LinkedHashMap<>((Map<String, Object>) data);
            rest.remove(member);
            copy.put("data", rest);
        }
        return copy;
    }

    /** A map of the pairs given, in their order. */
    static Map<String, Object> values(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    /** One entry of a schema as {@code define} takes it; {@code parent} by its place. */
    static Map<String, Object> entry(String name, String type, boolean many, boolean required,
                                     @Nullable Integer parent) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("type", type);
        entry.put("many", many);
        entry.put("required", required);
        if (parent != null) {
            entry.put("parent", parent);
        }
        return entry;
    }

    /** The number of acts of an item, as the runtime role reads them with the tenant bound. */
    private static long acts(String itemId) throws SQLException {
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, TENANT);
            try (PreparedStatement st = c.prepareStatement(
                    "SELECT count(*) FROM worklist.item_act WHERE item_id = ?::uuid")) {
                st.setString(1, itemId);
                try (ResultSet rs = st.executeQuery()) {
                    rs.next();
                    long counted = rs.getLong(1);
                    c.rollback();
                    return counted;
                }
            }
        }
    }

    private String collection() {
        return "/api/" + slug + "/" + Selector.ITEM;
    }

    private static String address(Response item) {
        return item.jsonPath().getString("address");
    }

    private String path(Response item) {
        String address = address(item);
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }
}

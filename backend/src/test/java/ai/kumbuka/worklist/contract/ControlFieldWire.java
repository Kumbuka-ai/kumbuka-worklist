/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.contract;

import ai.kumbuka.worklist.domain.Selector;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import io.restassured.response.Response;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the control field probes, written as raw JSON on both
 * surfaces, so that a number travels as the literal the probe wrote and a
 * text as the bytes it wrote, and read back as the raw text of the answer.
 *
 * <p>An act that writes control fields is, over REST, an intake (create and
 * submit in one call) or an update; over MCP, which carries no intake, the
 * submit of a draft created with the values, or an update. A refusal is read
 * from the answer of the act.
 */
final class ControlFieldWire {

    /** The two surfaces a call is made on. */
    enum Way { REST, MCP }

    /** JSON in UTF-8, the encoding every text of the probes is sent in. */
    static final String JSON_UTF8 = "application/json; charset=UTF-8";

    /** The reader of the answers: every number as the decimal of its literal, as written. */
    private static final ObjectMapper ANSWERS = new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .configure(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES, false);

    private final String scope;

    ControlFieldWire(String scope) {
        this.scope = scope;
    }

    // -----------------------------------------------------------------------
    // The acts
    // -----------------------------------------------------------------------

    /**
     * The first act of a new item of the type given with the values given as
     * raw JSON: an intake over REST; over MCP the submit of a draft created
     * with them. Answers the response of the act.
     */
    Response act(Way way, String type, String values) {
        String fields = "{\"title\":\"a conformance probe\",\"type\":\"" + type
            + "\",\"values\":" + values + "}";
        if (way == Way.REST) {
            return given().contentType(JSON_UTF8).body(fields)
                .post(collection() + "?submit=true");
        }
        JsonNode created = taken(Way.MCP, mcp("worklist_create", "{\"scope\":\"" + scope
            + "\",\"selector\":\"" + Selector.ITEM + "\",\"fields\":" + fields + "}"));
        return mcp("worklist_submit", "{\"address\":\"" + created.path("address").asText()
            + "\",\"conflict_token\":\"" + created.path("conflict_token").asText() + "\"}");
    }

    /**
     * A draft of the type given, created over MCP with the values given as raw
     * JSON and not submitted: its answer.
     */
    JsonNode draft(String type, String values) {
        return taken(Way.MCP, mcp("worklist_create", "{\"scope\":\"" + scope
            + "\",\"selector\":\"" + Selector.ITEM + "\",\"fields\":{\"title\":\"a draft\","
            + "\"type\":\"" + type + "\",\"values\":" + values + "}}"));
    }

    /** The submit over MCP of a draft as {@link #draft} answered it. */
    Response submit(JsonNode draft) {
        return mcp("worklist_submit", "{\"address\":\"" + draft.path("address").asText()
            + "\",\"conflict_token\":\"" + draft.path("conflict_token").asText() + "\"}");
    }

    /**
     * A later act on an item, the answer given of its last call: an update
     * that names the values given as raw JSON, on the surface given.
     */
    Response update(Way way, JsonNode item, String values) {
        String address = item.path("address").asText();
        String token = item.path("conflict_token").asText();
        if (way == Way.REST) {
            return given().contentType(JSON_UTF8).header("If-Match", "\"" + token + "\"")
                .body("{\"values\":" + values + "}")
                .patch(path(address));
        }
        return mcp("worklist_update", "{\"address\":\"" + address + "\",\"conflict_token\":\""
            + token + "\",\"fields\":{\"values\":" + values + "}}");
    }

    // -----------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------

    /** {@code read} of an item on the surface given, as the raw text of the answer. */
    String raw(Way way, String address) {
        Response read = way == Way.REST ? given().get(path(address))
            : mcp("worklist_read", "{\"address\":\"" + address + "\"}");
        assertThat(read.statusCode()).as(text(read)).isEqualTo(200);
        assertThat(read.asString()).as("the read is answered, not refused")
            .doesNotContain("\"isError\":true");
        return text(read);
    }

    /** {@code read} of an item on the surface given: the item it answers. */
    JsonNode read(Way way, String address) {
        JsonNode answer = tree(raw(way, address));
        return way == Way.REST ? answer : answer.path("result").path("structuredContent");
    }

    /** The value in force of a field in an answered item. */
    static JsonNode valueOf(JsonNode item, String field) {
        JsonNode value = item.path("fields").path("values").path(field);
        assertThat(value.isMissingNode()).as("a value in force of %s: %s", field, item).isFalse();
        return value;
    }

    /**
     * The literal a field's value stands as in the raw text of an answer:
     * the JSON after {@code "<field>":} up to the comma or brace that closes
     * it, an array whole. Absent where the answer names no such field.
     */
    static String literal(String raw, String field) {
        Matcher found = Pattern.compile("\"" + Pattern.quote(field)
            + "\":(\\[[^\\]]*\\]|[^,}\\]]*)").matcher(raw);
        return found.find() ? found.group(1) : null;
    }

    // -----------------------------------------------------------------------
    // Answers
    // -----------------------------------------------------------------------

    /** The answer of a call that was taken: the object of the item. */
    static JsonNode taken(Way way, Response response) {
        if (way == Way.REST) {
            assertThat(response.statusCode()).as("taken: %s", text(response))
                .isBetween(200, 201);
            return tree(text(response));
        }
        JsonNode result = tree(text(response)).path("result");
        assertThat(result.path("isError").asBoolean()).as("taken: %s", text(response))
            .isFalse();
        return result.path("structuredContent");
    }

    /** The refusal a call answered, its reason, message and data, on either surface. */
    static JsonNode refusal(Way way, Response response) {
        String body = text(response);
        if (way == Way.REST) {
            assertThat(response.statusCode()).as("refused over REST: %s", body)
                .isBetween(400, 499);
            return tree(body);
        }
        JsonNode result = tree(body).path("result");
        assertThat(result.path("isError").asBoolean()).as("refused over MCP: %s", body)
            .isTrue();
        return result.path("structuredContent");
    }

    /** A call over MCP with its arguments as raw JSON. */
    static Response mcp(String tool, String arguments) {
        return given().contentType(JSON_UTF8)
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}}")
            .post("/mcp");
    }

    /** The body of an answer, decoded as the UTF-8 it is written in. */
    static String text(Response response) {
        return new String(response.asByteArray(), StandardCharsets.UTF_8);
    }

    static JsonNode tree(String json) {
        try {
            return ANSWERS.readTree(json);
        } catch (IOException e) {
            throw new UncheckedIOException("an answer is JSON: " + json, e);
        }
    }

    String collection() {
        return "/api/" + scope + "/" + Selector.ITEM;
    }

    /** The REST path of an item by its address. */
    String path(String address) {
        return collection() + "/" + address.substring(address.lastIndexOf('/') + 1);
    }
}

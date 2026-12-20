/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Rows in every table of the control fields of an item, planted as the
 * runtime role under its tenant binding and through the grants it holds: a row
 * the role could not write is a row no probe may rest on.
 */
final class ControlFieldRows {

    private static final UUID SCOPE = UUID.fromString(SubstrateDatabaseResource.SCOPE_ID);

    private ControlFieldRows() {
    }

    /**
     * One row in every table of the control fields under the tenant the
     * connection is bound to: a type with a version in force, its fields and
     * enumeration, an item of it with an act that wrote a value and a list,
     * the projections of both, and a draft with its workspace. Answers the
     * identity of each row by its table.
     */
    static Map<String, Long> plantOneOfEach(Connection c, UUID tenant) throws SQLException {
        Map<String, Long> ids = new LinkedHashMap<>();
        long status = Db.declaredStatus(c, tenant);
        long workstream = Db.workstreamNumber(c, Db.ensureDefaultWorkstream(c, tenant, SCOPE));
        long type = id(c, "INSERT INTO worklist.item_type (tenant_id, scope_id, name, created_at) "
            + "VALUES (?::uuid, ?::uuid, 'probe type', now()) RETURNING id", tenant);
        ids.put("item_type", type);
        long version = id(c, "INSERT INTO worklist.type_schema_version (tenant_id, scope_id, "
            + "item_type_id, version, state, activated_at, created_at) "
            + "VALUES (?::uuid, ?::uuid, " + type + ", 1, 'active', now(), now()) RETURNING id",
            tenant);
        ids.put("type_schema_version", version);
        long enumeration = id(c, "INSERT INTO worklist.enumeration (tenant_id, scope_id, "
            + "definition_version_id, name) VALUES (?::uuid, ?::uuid, " + version
            + ", 'level') RETURNING id", tenant);
        ids.put("enumeration", enumeration);
        ids.put("enumeration_value", id(c, "INSERT INTO worklist.enumeration_value (tenant_id, "
            + "scope_id, enumeration_id, value, ordinal) VALUES (?::uuid, ?::uuid, " + enumeration
            + ", 'high', 1) RETURNING id", tenant));
        long note = id(c, "INSERT INTO worklist.control_field (tenant_id, scope_id, "
            + "definition_version_id, name, type, many, required) VALUES (?::uuid, ?::uuid, "
            + version + ", 'note', 'text', false, true) RETURNING id", tenant);
        ids.put("control_field", note);
        long labels = id(c, "INSERT INTO worklist.control_field (tenant_id, scope_id, "
            + "definition_version_id, name, type, many, required) VALUES (?::uuid, ?::uuid, "
            + version + ", 'labels', 'text', true, false) RETURNING id", tenant);

        String item = item(c, tenant, status, workstream, type, version, "open");
        long act = id(c, "INSERT INTO worklist.item_act (tenant_id, scope_id, item_id, kind, "
            + "actor_subject, path, at) VALUES (?::uuid, ?::uuid, '" + item
            + "', 'submit', 'probe-subject', 'interface', now()) RETURNING id", tenant);
        ids.put("item_act", act);
        long value = id(c, "INSERT INTO worklist.field_value (tenant_id, scope_id, act_id, "
            + "control_field_id, value_type, text_value) VALUES (?::uuid, ?::uuid, " + act + ", "
            + note + ", 'text', 'a written value') RETURNING id", tenant);
        ids.put("field_value", value);
        long list = id(c, "INSERT INTO worklist.item_field_list (tenant_id, scope_id, act_id, "
            + "control_field_id, value_type) VALUES (?::uuid, ?::uuid, " + act + ", " + labels
            + ", 'text') RETURNING id", tenant);
        ids.put("item_field_list", list);
        ids.put("item_field_list_element", id(c, "INSERT INTO worklist.item_field_list_element "
            + "(tenant_id, scope_id, field_list_id, control_field_id, ordinal, value_type, "
            + "text_value) VALUES (?::uuid, ?::uuid, " + list + ", " + labels
            + ", 0, 'text', 'a label') RETURNING id", tenant));
        ids.put("item_field_value", id(c, "INSERT INTO worklist.item_field_value (tenant_id, "
            + "scope_id, item_id, control_field_id, field_value_id, act_id, text_value, "
            + "item_type_id, item_number, field_name) VALUES (?::uuid, ?::uuid, '" + item + "', "
            + note + ", " + value + ", " + act + ", 'a written value', " + type
            + ", (SELECT number FROM worklist.item WHERE id = '" + item + "'), 'note') "
            + "RETURNING id", tenant));
        ids.put("item_field_member", id(c, "INSERT INTO worklist.item_field_member (tenant_id, "
            + "scope_id, item_id, control_field_id, field_list_id, ordinal, value_type, "
            + "text_value, item_type_id, item_number, field_name) VALUES (?::uuid, ?::uuid, '"
            + item + "', " + labels + ", " + list + ", 0, 'text', 'a label', " + type
            + ", (SELECT number FROM worklist.item WHERE id = '" + item + "'), 'labels') "
            + "RETURNING id", tenant));

        String draft = item(c, tenant, status, workstream, type, null, "draft");
        ids.put("item_draft_fields", id(c, "INSERT INTO worklist.item_draft_fields (tenant_id, "
            + "scope_id, item_id, document) VALUES (?::uuid, ?::uuid, '" + draft
            + "', '{\"note\": \"a draft note\"}'::jsonb) RETURNING id", tenant));
        return ids;
    }

    /** An item of the type and version given, at the next number of the scope. */
    private static String item(Connection c, UUID tenant, long status, long workstream, long type,
                               Long version, String phase) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO worklist.item (tenant_id, scope_id, title, status_pk, number,
                    workstream_number, changed_at, phase, item_type_id, type_schema_version_id)
                VALUES (?::uuid, ?::uuid, 'a probe item', ?,
                    (SELECT coalesce(max(number), 0) + 1 FROM worklist.item
                      WHERE tenant_id = ?::uuid AND scope_id = ?::uuid),
                    ?, now(), ?, ?, ?)
                RETURNING id
                """)) {
            st.setString(1, tenant.toString());
            st.setString(2, SCOPE.toString());
            st.setLong(3, status);
            st.setString(4, tenant.toString());
            st.setString(5, SCOPE.toString());
            st.setLong(6, workstream);
            st.setString(7, phase);
            st.setLong(8, type);
            if (version == null) {
                st.setNull(9, java.sql.Types.BIGINT);
            } else {
                st.setLong(9, version);
            }
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    /** The identity an insert answers; its first two parameters are the tenant and the scope. */
    private static long id(Connection c, String insert, UUID tenant) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(insert)) {
            st.setString(1, tenant.toString());
            st.setString(2, SCOPE.toString());
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}

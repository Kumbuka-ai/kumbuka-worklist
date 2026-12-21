/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A control field value, once written, is never changed (DEC-0056): the
 * database refuses an UPDATE of a stored value under the runtime role
 * {@code kumbuka_worklist}, whatever the service would do.
 *
 * <h2>The red probe</h2>
 *
 * Against the schema before the store line, the planting fails at its first
 * statement: {@code relation "worklist.item_type" does not exist}. With the
 * store line in place, a grant of UPDATE on {@code field_value} turns the case
 * red where the refusal is expected and the update is carried out.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class StoredValueImmutabilityIT {

    /**
     * An UPDATE of a stored value is refused by the database under the runtime
     * role, not by the service: the role holds no UPDATE on the value, the
     * list, the element or the act, and on the projection only of the projected
     * columns. Refused with {@code 42501}, and the value reads back unchanged.
     */
    @Test
    void an_update_of_a_stored_value_is_refused_by_the_database() throws SQLException {
        Map<String, Long> planted;
        UUID tenantA = UUID.randomUUID();
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            planted = ControlFieldRows.plantOneOfEach(c, tenantA);
            c.commit();
        }
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("field_value", "UPDATE worklist.field_value SET text_value = 'changed' WHERE id = "
            + planted.get("field_value"));
        updates.put("item_field_list_element", "UPDATE worklist.item_field_list_element "
            + "SET text_value = 'changed' WHERE id = " + planted.get("item_field_list_element"));
        updates.put("item_field_list", "UPDATE worklist.item_field_list SET act_id = act_id WHERE id = "
            + planted.get("item_field_list"));
        updates.put("item_act", "UPDATE worklist.item_act SET actor_subject = 'someone else' "
            + "WHERE id = " + planted.get("item_act"));
        updates.put("control_field", "UPDATE worklist.control_field SET required = true WHERE id = "
            + planted.get("control_field"));
        updates.put("enumeration_value", "UPDATE worklist.enumeration_value SET value = 'changed' "
            + "WHERE id = " + planted.get("enumeration_value"));
        updates.put("item_field_value (its item)", "UPDATE worklist.item_field_value "
            + "SET item_number = item_number + 1 WHERE id = " + planted.get("item_field_value"));
        for (Map.Entry<String, String> update : updates.entrySet()) {
            try (Connection c = Db.asService()) {
                Db.bindTenant(c, tenantA);
                assertThatThrownBy(() -> Db.exec(c, update.getValue()))
                    .as("an UPDATE of %s under the runtime role", update.getKey())
                    .isInstanceOf(SQLException.class)
                    .satisfies(refused -> assertThat(((SQLException) refused).getSQLState())
                        .as("refused for want of the privilege").isEqualTo("42501"));
                c.rollback();
            }
        }
        try (Connection c = Db.asService()) {
            Db.bindTenant(c, tenantA);
            assertThat(text(c, "SELECT text_value FROM worklist.field_value WHERE id = "
                + planted.get("field_value"))).as("the value reads back as written")
                .isEqualTo("a written value");
            assertThat(Db.update(c, "UPDATE worklist.item_field_value SET text_value = 'moved' "
                + "WHERE id = " + planted.get("item_field_value")))
                .as("the projected value is the one column set a later act moves").isEqualTo(1);
            c.rollback();
        }
    }

    private static String text(Connection c, String query) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(query)) {
            rs.next();
            return rs.getString(1);
        }
    }
}

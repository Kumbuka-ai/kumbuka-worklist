/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

/**
 * The draft workspace of the control fields of an item in phase draft: its
 * values as the caller wrote them, unchecked (REA-0026 D11, D12), the one
 * changeable place of the control fields.
 *
 * <p>Held as the JSON text of an object, so that a number keeps the literal
 * it arrived with until {@code submit} checks it as an exact decimal; the
 * mapping reads and writes the text and no binary floating point value
 * stands between the wire and the check. {@code submit} and {@code discard}
 * delete the workspace. The document is the one column the runtime role may
 * update.
 */
@Entity
@DynamicUpdate
@Table(name = "item_draft_fields", schema = "worklist")
public class ItemDraftFields extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The draft the workspace belongs to. */
    @Column(name = "item_id", nullable = false, updatable = false)
    public UUID itemId;

    /** The values, as the JSON text of an object from field name to value. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "document", nullable = false, columnDefinition = "jsonb")
    public String document;
}

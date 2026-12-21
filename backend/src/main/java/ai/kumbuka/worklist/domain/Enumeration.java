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
import org.hibernate.annotations.Immutable;

/**
 * A named enumeration a schema version declares, from which its choice fields
 * take their values; several fields of the version may share one. Written by
 * {@code define} and never changed.
 */
@Entity
@Immutable
@Table(name = "enumeration", schema = "worklist")
public class Enumeration extends TenantScoped {

    /** The row's identity inside this service, allocated by the store. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    public Long id;

    /** The version that declares the enumeration. */
    @Column(name = "definition_version_id", nullable = false, updatable = false)
    public Long definitionVersionId;

    /** The name a choice field names the enumeration by. */
    @Column(name = "name", nullable = false, updatable = false)
    public String name;
}

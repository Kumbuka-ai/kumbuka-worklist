/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.Optional;

/**
 * The read filter of the community build: every value is answered as it
 * stands, a value of a draft no field in force declares included. The community build knows no protection class (ADR-0018/C12).
 */
@ApplicationScoped
public class CommunityControlFieldReadFilter implements ControlFieldReadFilter {

    @Override
    public Object answered(ControlField field, String caller, Object value) {
        return value;
    }

    @Override
    public Optional<Object> answeredUndeclared(String caller, String name, Object value) {
        return Optional.of(value);
    }
}

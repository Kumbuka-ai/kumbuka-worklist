/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A type check that carries fields with members, for the build test of the
 * tree in the core (REA-0027 D7, D24, D25): it admits every version at {@code
 * define}, checks a field without members as the community default does, and
 * hands over each value as the tree its declaration gives it -- members by
 * their declared names for a field or member with members, a list for one
 * marked many, a value otherwise. A tree armed for a field is handed over in
 * place of that, as it is, so that a test can hand the core a tree that does
 * not fit.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority (REA-0026 D26). It checks nothing an
 * enterprise check would; a value its declaration cannot type fails the test
 * loudly.
 */
@Alternative
@ApplicationScoped
public class RecordTypeCheck implements ControlFieldTypeCheck {

    private final ControlFieldTypeCheck community = new CommunityControlFieldTypeCheck();
    private final Map<String, CheckedNode> armed = new ConcurrentHashMap<>();

    @Override
    public List<FieldRefusal> refusals(DeclaredVersion version, List<FieldContract> contract,
                                       Map<String, Object> values) {
        return community.refusals(version, contract.stream()
            .filter(row -> membersOf(version, row.field()).isEmpty())
            .toList(), values);
    }

    @Override
    public CheckedField checked(DeclaredVersion version, ControlField field, Object value) {
        CheckedNode tree = armed.get(field.name);
        return new CheckedField(field, tree != null ? tree : node(version, field, value));
    }

    @Override
    public List<DefinitionRefusal> definitionRefusals(SchemaDraft version) {
        return List.of();
    }

    /** Hands over the tree given for the field of that name at every later act. */
    void arm(String field, CheckedNode tree) {
        armed.put(field, tree);
    }

    /** Hands over every value as its declaration gives it again. */
    void reset() {
        armed.clear();
    }

    /** A value as the declaration of its field or member gives it. */
    private CheckedNode node(DeclaredVersion version, ControlField declaration, Object value) {
        if (membersOf(version, declaration).isEmpty()) {
            return community.checked(version, declaration, value).tree();
        }
        if (declaration.many) {
            return new CheckedNode.Items(((List<?>) value).stream()
                .map(item -> recordOf(version, declaration, item))
                .toList());
        }
        return recordOf(version, declaration, value);
    }

    private CheckedNode recordOf(DeclaredVersion version, ControlField declaration, Object value) {
        Map<?, ?> sent = (Map<?, ?>) value;
        Map<String, CheckedNode> members = new LinkedHashMap<>();
        for (ControlField member : membersOf(version, declaration)) {
            Object memberValue = sent.get(member.name);
            if (memberValue != null) {
                members.put(member.name, node(version, member, memberValue));
            }
        }
        return new CheckedNode.Members(members);
    }

    /** The members the version declares under a field, read from the declaration as written. */
    private static List<ControlField> membersOf(DeclaredVersion version, ControlField field) {
        return version.fields().stream()
            .filter(member -> field.id.equals(member.parentFieldId))
            .toList();
    }
}

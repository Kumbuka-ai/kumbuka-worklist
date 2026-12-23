/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.domain;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The trees of the values of the fields of one version, written as the
 * elements of a list and read back (REA-0027 D2, D5, D22, D24, D25).
 *
 * <p>The structure is read from the declaration alone, never from the name
 * of a type: a field or member has members where another field of the
 * version names it as its parent ({@link DeclaredVersion#membersOf}). Such a
 * field takes one element of the kind record per record, under the list of
 * its act and field, also where it is not marked many; a member marked many
 * takes one element of the kind list with its values or records as children;
 * every other member, and every value of a list, takes one element of the kind
 * value. The members of a record are written in the order of their
 * declaration, a member not sent has no element, and every element is written
 * after its parent, so a parent's identity is lower than its child's.
 *
 * <p>A tree that does not fit the declaration -- a member name not declared
 * under its record, a value where members or a list are declared, or the
 * reverse -- stops the act with an {@link IllegalStateException} that names
 * no value and no name sent: the type check that admitted it is wrong, and
 * the transaction of the act is rolled back (D24). Nothing is repaired and
 * nothing is left out.
 *
 * <p>A stored tree is read back against the same declaration (REA-0019 D17):
 * an element at the top holds no member, a child of a record holds a member
 * declared under the field or member of that record, a child of a list holds
 * the member of the list itself, all of the version, each of the kind the
 * writer gives its declaration, and every element of the list is reached
 * from the top, a member once under its record. An element that breaks any of
 * these -- written by a path other than this writer -- stops the read with an
 * {@link IllegalStateException} that names no value and no name; it is never
 * skipped, repaired or filled with a default. Bounding the depth of a
 * declaration is the type check's, at {@code define}; writing and reading
 * recurse over it.
 *
 * <p>A plain object of the domain; it writes through the inserter it is given
 * and reads nothing itself.
 */
final class FieldTree {

    /** The parent of an element at the top of its list, for grouping; no identity takes it. */
    private static final long TOP = 0L;

    private final DeclaredVersion version;
    private final Map<Long, ControlField> byId = new HashMap<>();

    /** The structure of the fields the version declares. */
    FieldTree(DeclaredVersion version) {
        this.version = version;
        version.fields().forEach(field -> byId.put(field.id, field));
    }

    /**
     * Writes the tree of a field held as a list under its list, each element
     * through the inserter, which answers it written.
     *
     * @throws IllegalStateException where the tree does not fit the declaration
     */
    void write(ItemFieldList list, ControlField field, CheckedNode tree,
               UnaryOperator<ItemFieldListElement> insert) {
        Writer writer = new Writer(list, insert);
        if (field.many) {
            List<CheckedNode> items = items(tree);
            for (int ordinal = 0; ordinal < items.size(); ordinal++) {
                writer.element(field, null, ordinal, items.get(ordinal));
            }
        } else {
            writer.element(field, null, 0, tree);
        }
    }

    /**
     * The tree of a field held as a list, read back from the elements of its
     * list against the declaration of the version: the list of its top
     * elements for a field marked many, the one record for a field with
     * members not marked many.
     *
     * @param elements every element of the list, in any order
     * @throws IllegalStateException where an element does not fit the
     *         declaration, or no read reaches it
     */
    CheckedNode read(ControlField field, List<ItemFieldListElement> elements) {
        Map<Long, List<ItemFieldListElement>> children = new HashMap<>();
        for (ItemFieldListElement element : elements) {
            children.computeIfAbsent(element.parentElementId == null ? TOP
                : element.parentElementId, key -> new ArrayList<>()).add(element);
        }
        children.values().forEach(siblings ->
            siblings.sort(Comparator.comparingInt(element -> element.ordinal)));
        Reader reader = new Reader(children);
        List<ItemFieldListElement> top = children.getOrDefault(TOP, List.of());
        CheckedNode tree;
        if (field.many) {
            tree = new CheckedNode.Items(top.stream().map(element -> reader.top(field, element))
                .toList());
        } else if (top.size() == 1) {
            tree = reader.top(field, top.get(0));
        } else {
            throw new IllegalStateException("the list of a field with members not marked many "
                + "holds one record");
        }
        if (reader.reached != elements.size()) {
            throw new IllegalStateException("a stored tree does not fit its declaration: an "
                + "element hangs under no element of its list");
        }
        return tree;
    }

    /** Writes the elements of one tree, each after its parent. */
    private final class Writer {

        private final ItemFieldList list;
        private final UnaryOperator<ItemFieldListElement> insert;

        Writer(ItemFieldList list, UnaryOperator<ItemFieldListElement> insert) {
            this.list = list;
            this.insert = insert;
        }

        /**
         * One element of the declaration given: a record with its members
         * where members are declared under it, a value otherwise.
         */
        void element(ControlField declaration, @Nullable ItemFieldListElement parent,
                     int ordinal, CheckedNode node) {
            List<ControlField> declared = version.membersOf(declaration);
            if (declared.isEmpty()) {
                if (!(node instanceof CheckedNode.Value value)) {
                    throw new IllegalStateException("the type check admitted a tree that does "
                        + "not fit the declaration: a value is declared where it holds members "
                        + "or a list");
                }
                insert.apply(ItemFieldListElement.of(list.scopeId, list, declaration, parent,
                    ordinal, ElementKind.VALUE, value.value()));
                return;
            }
            if (!(node instanceof CheckedNode.Members sent)) {
                throw new IllegalStateException("the type check admitted a tree that does not "
                    + "fit the declaration: members are declared where it holds a value or a "
                    + "list");
            }
            if (!declared.stream().map(member -> member.name).toList()
                    .containsAll(sent.members().keySet())) {
                throw new IllegalStateException("the type check admitted a tree that does not "
                    + "fit the declaration: it holds a member its record does not declare");
            }
            ItemFieldListElement written = insert.apply(ItemFieldListElement.of(list.scopeId,
                list, declaration, parent, ordinal, ElementKind.RECORD, null));
            int place = 0;
            for (ControlField member : declared) {
                CheckedNode memberSent = sent.members().get(member.name);
                if (memberSent != null) {
                    member(member, written, place++, memberSent);
                }
            }
        }

        /** One member of a record: a list of its items where it is marked many. */
        private void member(ControlField member, ItemFieldListElement parent, int ordinal,
                            CheckedNode node) {
            if (!member.many) {
                element(member, parent, ordinal, node);
                return;
            }
            List<CheckedNode> items = items(node);
            ItemFieldListElement written = insert.apply(ItemFieldListElement.of(list.scopeId,
                list, member, parent, ordinal, ElementKind.LIST, null));
            for (int place = 0; place < items.size(); place++) {
                element(member, written, place, items.get(place));
            }
        }
    }

    /**
     * Reads the elements of one list back as a tree, each against the
     * declaration it is read under: an element at the top holds no member and
     * is read under the field of the list; a child of a record holds a member
     * declared under the field or member of that record; a child of a list
     * holds the member of the list itself; and each is of the kind the
     * writer gives its declaration. Any other element stops the read.
     */
    private final class Reader {

        private final Map<Long, List<ItemFieldListElement>> children;

        /** How many elements the read has taken, to find one it never reaches. */
        private int reached;

        Reader(Map<Long, List<ItemFieldListElement>> children) {
            this.children = children;
        }

        /** An element at the top of the list of the field. */
        CheckedNode top(ControlField field, ItemFieldListElement element) {
            if (element.memberFieldId != null) {
                throw new IllegalStateException("a stored tree does not fit its declaration: "
                    + "an element at the top of its list holds a member");
            }
            return element(field, element);
        }

        /**
         * One element of the declaration given: a record with its members
         * where members are declared under it, a value otherwise.
         */
        private CheckedNode element(ControlField declaration, ItemFieldListElement element) {
            reached++;
            List<ControlField> declared = version.membersOf(declaration);
            if (declared.isEmpty()) {
                if (element.kind != ElementKind.VALUE) {
                    throw new IllegalStateException("a stored tree does not fit its declaration: "
                        + "a value is declared where it holds a record or a list");
                }
                return new CheckedNode.Value(element.typed());
            }
            if (element.kind != ElementKind.RECORD) {
                throw new IllegalStateException("a stored tree does not fit its declaration: "
                    + "members are declared where it holds a value or a list");
            }
            Map<String, CheckedNode> members = new LinkedHashMap<>();
            for (ItemFieldListElement child : under(element)) {
                ControlField member = held(child);
                if (!declaration.id.equals(member.parentFieldId)) {
                    throw new IllegalStateException("a stored tree does not fit its declaration: "
                        + "a child of a record holds a member not declared under it");
                }
                if (members.put(member.name, member(member, child)) != null) {
                    throw new IllegalStateException("a stored tree does not fit its declaration: "
                        + "a record holds one member twice");
                }
            }
            return new CheckedNode.Members(members);
        }

        /** One member of a record: a list of its items where it is marked many. */
        private CheckedNode member(ControlField member, ItemFieldListElement element) {
            if (!member.many) {
                return element(member, element);
            }
            reached++;
            if (element.kind != ElementKind.LIST) {
                throw new IllegalStateException("a stored tree does not fit its declaration: "
                    + "a list is declared where it holds a value or a record");
            }
            List<CheckedNode> items = new ArrayList<>();
            for (ItemFieldListElement child : under(element)) {
                if (!member.id.equals(held(child).id)) {
                    throw new IllegalStateException("a stored tree does not fit its declaration: "
                        + "a child of a list holds another member than the list");
                }
                items.add(element(member, child));
            }
            return new CheckedNode.Items(items);
        }

        private List<ItemFieldListElement> under(ItemFieldListElement element) {
            return children.getOrDefault(element.id, List.of());
        }

        /** The member a nested element holds, one the version declares. */
        private ControlField held(ItemFieldListElement child) {
            if (child.memberFieldId == null) {
                throw new IllegalStateException("a stored tree does not fit its declaration: "
                    + "a nested element holds no member");
            }
            ControlField member = byId.get(child.memberFieldId);
            if (member == null) {
                throw new IllegalStateException("a stored tree does not fit its declaration: "
                    + "a member belongs to another version than its list");
            }
            return member;
        }
    }

    /** The items of a list node; any other node where a list is declared does not fit. */
    private static List<CheckedNode> items(CheckedNode node) {
        if (!(node instanceof CheckedNode.Items items)) {
            throw new IllegalStateException("the type check admitted a tree that does not fit "
                + "the declaration: a list is declared where it holds a value or members");
        }
        return items.items();
    }
}

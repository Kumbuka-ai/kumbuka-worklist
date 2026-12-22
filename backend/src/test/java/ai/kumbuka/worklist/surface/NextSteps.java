/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.surface;

import ai.kumbuka.worklist.surface.AnswerChecks.Step;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The steps of {@code next} as an answer is due to carry them (C6.2): the
 * call by the name of the caller's surface alone -- the tool name over MCP
 * and under {@code Kumbuka-Surface: assistant}, the verb over REST -- and the
 * text of what it does. A call made at the answer's own address says so in
 * its text ("this address", "this item"); a call made at another address --
 * {@code plan} of an item at its membership under an open iteration,
 * {@code advance} at the iteration collection -- names that address at the
 * end of its text, and a call with several such addresses is one step naming
 * all of them, ascending.
 *
 * <p>Every text is written here as a literal, transcribed from the contract's
 * wording of each call and never read from the service's message bundle: a
 * text that changes in the service turns the gates that compare against
 * these red.
 */
final class NextSteps {

    /** The names of the assistant surface: MCP, and REST under the header. */
    static final NextSteps TOOLS = new NextSteps("worklist_");

    /** The names of the REST surface without the header: the verbs. */
    static final NextSteps VERBS = new NextSteps("");

    static final String READ = "Reads the object at this address as it stands now.";
    static final String HISTORY = "Reads the acts that wrote one control field of this item, "
        + "oldest first: name the field under field.";
    static final String UPDATE = "Changes fields of the object at this address; send the "
        + "conflict_token of your last read.";
    static final String CLOSE = "Closes the object at this address for good; an iteration "
        + "closes once each membership is done or dropped, and with what it produced named.";
    static final String CLOSE_ITEM = "Closes this item for good, into a status of the phase "
        + "closed, with the item's conflict_token; an item in progress closes with a reason.";
    static final String ADVANCE = "Promotes the first open iteration of the scope other than "
        + "the current one to current, with the conflict_token of the scope's settings.";
    static final String PLAN_ITEM = "Adds this item to an open iteration, at the end of its "
        + "order, with the iteration's conflict_token.";
    static final String PLAN_ITERATION = "Adds an item to this iteration, at the end of its "
        + "order: call it at this address followed by /<item number>, with the iteration's "
        + "conflict_token.";
    static final String UNPLAN = "Takes the item of this membership out of its iteration, with "
        + "the iteration's conflict_token.";
    static final String RELATE = "Asserts a typed edge from this item to another item of the "
        + "scope, with the item's conflict_token.";
    static final String UNRELATE = "Cancels an active edge from this item to another, with a "
        + "reason and the item's conflict_token.";
    static final String TAG_ATTACH = "Attaches a tag of the scope's vocabulary to this item.";
    static final String TAG_DETACH = "Detaches a tag from this item.";
    static final String BOOK = "Books what an instance reported against the acceptance "
        + "criteria of this item in its fulfilment ledger.";
    static final String ADDENDUM = "Writes an addendum on this item, an append-only text that "
        + "corrects or comments its frozen content.";
    static final String SUBMIT = "Submits this draft, which becomes open, with the item's "
        + "conflict_token.";
    static final String DISCARD = "Deletes this draft for good, with the item's conflict_token.";
    static final String START = "Starts the work on this item, which moves to in_progress, "
        + "with the item's conflict_token.";
    static final String RETURN = "Returns this item to the phase open, with a reason and the "
        + "item's conflict_token.";

    private final String prefix;

    private NextSteps(String prefix) {
        this.prefix = prefix;
    }

    /** The name of a verb on this surface. */
    String name(String verb) {
        return prefix + verb;
    }

    /** A call made at the answer's own address. */
    Step here(String verb, String does) {
        return new Step(name(verb), does);
    }

    /**
     * A call made at other addresses than the answer's: its text, then where
     * it is called, one address or one of several in the order given.
     */
    Step elsewhere(String verb, String does, List<String> addresses) {
        return new Step(name(verb), does + (addresses.size() == 1
            ? " Call it at " + addresses.get(0) + "."
            : " Call it at one of these addresses: " + String.join(", ", addresses) + "."));
    }

    Step read() {
        return here("read", READ);
    }

    Step update() {
        return here("update", UPDATE);
    }

    /** {@code plan} of an item, at its membership under each open iteration given. */
    Step planInto(List<String> memberships) {
        return elsewhere("plan", PLAN_ITEM, memberships);
    }

    /** {@code advance}, at the iteration collection. */
    Step advanceAt(String collection) {
        return elsewhere("advance", ADVANCE, List.of(collection));
    }

    /**
     * The steps of {@code next} for open calls written as
     * {@code <call> <address>}, the way the gates write what an object has
     * open (C6.2): one step per call name, in the order of first naming; a
     * call made at {@code here} alone is named by its text, one made at other
     * addresses names them at the end of its text, in the order they are
     * written. The surface is read off the names: {@code worklist_} for the
     * tool names, the bare verb for REST.
     *
     * @param here the address the answer is about: the object an answer
     *             stands at, or the address a refused call named
     */
    static List<Step> of(String here, List<String> calls) {
        Map<String, List<String>> byCall = new LinkedHashMap<>();
        calls.forEach(call -> byCall.computeIfAbsent(call.substring(0, call.indexOf(' ')),
            name -> new ArrayList<>()).add(call.substring(call.indexOf(' ') + 1)));
        List<Step> steps = new ArrayList<>();
        byCall.forEach((name, addresses) -> {
            NextSteps surface = name.startsWith(TOOLS.prefix) ? TOOLS : VERBS;
            String verb = name.substring(surface.prefix.length());
            String does = textOf(verb, addresses.get(0));
            steps.add(addresses.equals(List.of(here)) ? surface.here(verb, does)
                : surface.elsewhere(verb, does, addresses));
        });
        return steps;
    }

    /** The text of what a call does, by its verb and the kind of address it is made at. */
    private static String textOf(String verb, String address) {
        return switch (verb) {
            case "read" -> READ;
            case "history" -> HISTORY;
            case "update" -> UPDATE;
            case "close" -> address.contains("/item/") ? CLOSE_ITEM : CLOSE;
            case "advance" -> ADVANCE;
            case "plan" -> isMembership(address) ? PLAN_ITEM : PLAN_ITERATION;
            case "unplan" -> UNPLAN;
            case "relate" -> RELATE;
            case "unrelate" -> UNRELATE;
            case "tag_attach" -> TAG_ATTACH;
            case "tag_detach" -> TAG_DETACH;
            case "book" -> BOOK;
            case "addendum" -> ADDENDUM;
            case "submit" -> SUBMIT;
            case "discard" -> DISCARD;
            case "start" -> START;
            case "return" -> RETURN;
            default -> throw new AssertionError("a call no gate words: " + verb);
        };
    }

    /** Whether a complete address names a membership: scope, view, iteration, item. */
    private static boolean isMembership(String address) {
        return address.substring("worklist://".length()).split("/").length == 4;
    }
}

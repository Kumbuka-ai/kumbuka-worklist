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
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A read filter that records every question it is asked with the facts of the
 * call it was told, for the build test of the facts and of the listing
 * question ({@link ReadFilterFactsIT}; REA-0019 D15, D16). It answers every
 * value unchanged, and lets every field be listed by except those it is told
 * to refuse. Armed with an action, it carries it out once, during the next
 * listing question and before it answers, in a thread and a transaction of
 * its own: the action is committed when the question answers, so that what
 * the listing reads after the question is decided and hangs on no wait.
 *
 * <p>Test code only, and enabled by a test profile alone: an {@link
 * Alternative} without a priority (REA-0026 D26).
 */
@Alternative
@ApplicationScoped
public class ListingReadFilter implements ControlFieldReadFilter {

    /** One question about a value: the name of its field, and the facts told. */
    record Asked(String name, CallerFacts caller) {
    }

    /**
     * One listing question: the name, each declaration by its type in the
     * order handed over, and the facts told.
     */
    record Listing(String name, List<String> types, CallerFacts caller) {
    }

    private final List<Asked> answered = new CopyOnWriteArrayList<>();
    private final List<Asked> undeclared = new CopyOnWriteArrayList<>();
    private final List<Listing> listings = new CopyOnWriteArrayList<>();
    private final Set<String> refused = new CopyOnWriteArraySet<>();
    private final AtomicReference<Runnable> during = new AtomicReference<>();
    private final AtomicReference<String> acted = new AtomicReference<>();

    @Override
    public Object answered(ControlField field, CallerFacts caller, Object value) {
        answered.add(new Asked(field.name, caller));
        return value;
    }

    @Override
    public Optional<Object> answeredUndeclared(CallerFacts caller, String name, Object value) {
        undeclared.add(new Asked(name, caller));
        return Optional.of(value);
    }

    @Override
    public boolean listable(List<ControlField> declarations, CallerFacts caller) {
        String name = declarations.get(0).name;
        listings.add(new Listing(name, declarations.stream().map(field -> field.type).toList(),
            caller));
        Runnable action = during.getAndSet(null);
        if (action != null) {
            carryOut(action);
        }
        return !refused.contains(name);
    }

    /**
     * Carries out the action in a thread of its own and waits for its end,
     * keeping how it ended for {@link #acted}.
     */
    private void carryOut(Runnable action) {
        Thread thread = new Thread(() -> {
            try {
                action.run();
                acted.set("committed");
            } catch (Throwable failed) {
                acted.set("failed: " + failed);
            }
        }, "listing-question-action");
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            acted.set("interrupted");
        }
    }

    /**
     * Arms an action the next listing question carries out once, before it
     * answers, in a thread of its own; each call of the action commits its own
     * transaction.
     */
    void during(Runnable action) {
        acted.set("armed, not carried out");
        during.set(action);
    }

    /**
     * How the action armed last ended: {@code committed}, or why not; absent
     * where none was armed since the last reset.
     */
    @Nullable String acted() {
        return acted.get();
    }

    /** Refuses a listing by each of these names from now on, and admits every other. */
    void refuse(String... names) {
        refused.clear();
        refused.addAll(List.of(names));
    }

    /** Every value of a declared field asked about since the last reset, in order. */
    List<Asked> answeredCalls() {
        return List.copyOf(answered);
    }

    /** Every draft value no field in force declares asked about since the last reset. */
    List<Asked> undeclaredCalls() {
        return List.copyOf(undeclared);
    }

    /** Every listing question since the last reset, in order. */
    List<Listing> listingCalls() {
        return List.copyOf(listings);
    }

    /** Forgets every question, and admits every field again. */
    void reset() {
        answered.clear();
        undeclared.clear();
        listings.clear();
        refused.clear();
        during.set(null);
        acted.set(null);
    }
}

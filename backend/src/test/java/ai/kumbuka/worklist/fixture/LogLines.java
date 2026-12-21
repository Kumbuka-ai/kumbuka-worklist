/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.fixture;

import org.jboss.logmanager.ExtLogRecord;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** The log records one class writes while an action runs, as the log handler receives them. */
public final class LogLines {

    private LogLines() {
    }

    /** Runs the action, ignoring what it throws, and answers what the class logged meanwhile. */
    public static List<LogRecord> of(Class<?> writer, Runnable action) {
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord logged) {
                records.add(logged);
            }

            @Override
            public void flush() {
                // nothing buffered
            }

            @Override
            public void close() {
                // nothing held
            }
        };
        Logger logger = Logger.getLogger(writer.getName());
        logger.addHandler(capture);
        try {
            action.run();
        } catch (RuntimeException refused) {
            // the refusal is the action's; the records are the answer
        } finally {
            logger.removeHandler(capture);
        }
        return List.copyOf(records);
    }

    /** A record's text as the line prints it: its format with the arguments filled in. */
    public static String text(LogRecord line) {
        return line instanceof ExtLogRecord ext ? ext.getFormattedMessage() : line.getMessage();
    }

    /**
     * Every line any logger writes while the action runs, as the line prints
     * it: the service's own category at DEBUG and above, where the line of a
     * refusal stands, and every other at the level its category is configured
     * at, so that the persistence provider and the driver, which write values
     * at DEBUG, stay at the level the application holds them at.
     *
     * @param serviceCategory the category of the service's own loggers
     */
    public static List<String> everyLine(String serviceCategory, Runnable action) {
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord logged) {
                lines.add(text(logged));
                if (logged.getThrown() != null) {
                    lines.add(String.valueOf(logged.getThrown()));
                }
            }

            @Override
            public void flush() {
                // nothing buffered
            }

            @Override
            public void close() {
                // nothing held
            }
        };
        Logger root = Logger.getLogger("");
        Logger service = Logger.getLogger(serviceCategory);
        Level rootBefore = root.getLevel();
        Level serviceBefore = service.getLevel();
        capture.setLevel(Level.ALL);
        root.addHandler(capture);
        root.setLevel(Level.ALL);
        service.setLevel(Level.FINE);
        try {
            action.run();
        } finally {
            service.setLevel(serviceBefore);
            root.setLevel(rootBefore);
            root.removeHandler(capture);
        }
        return List.copyOf(lines);
    }
}

/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * A thread-local stack of bound tenants. The bottom of the stack resolves to
 * {@link TenantResolver}; an explicit {@link #bind(UUID)} pushes on top and
 * the returned handle pops it.
 *
 * <p>The bean is application-scoped and the state is thread-local, so one
 * instance serves every worker thread. The close-returning idiom is what
 * keeps that correct across thread reuse: a pooled worker must not inherit
 * the tenant of whatever ran on it last, and a caller that unbinds in a
 * {@code finally} is the only thing standing between it and that. Where a
 * frame that owns the thread ends, a request above all, {@link #clearThread()}
 * empties the stack whatever is left on it, so a binding its code left open
 * ends with the frame and not with the next one.
 *
 * <p>This class is the only place that reads {@link TenantResolver}.
 */
@ApplicationScoped
public class ThreadLocalTenantContext implements TenantContext {

    @Inject TenantResolver resolver;

    private final ThreadLocal<Deque<Unbind>> stack = ThreadLocal.withInitial(ArrayDeque::new);

    @Override
    public UUID current() {
        Unbind bound = stack.get().peek();
        if (bound != null) {
            return bound.tenant;
        }
        UUID resolved = resolver.currentTenant();
        if (resolved == null) {
            throw new IllegalStateException(
                "TenantResolver returned null — every request must resolve a tenant");
        }
        return resolved;
    }

    @Override
    public AutoCloseable bind(UUID tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId must not be null");
        }
        Unbind handle = new Unbind(tenantId);
        stack.get().push(handle);
        return handle;
    }

    @Override
    public void clearThread() {
        stack.remove();
    }

    /**
     * The handle of one binding, and the entry it pushed. The stack holds the
     * handles themselves, so a close is matched by identity and never by the
     * tenant: two bindings of the same tenant are two entries, and a handle
     * whose entry is gone, cleared with its thread, finds no entry of its own
     * to pop.
     */
    private final class Unbind implements AutoCloseable {
        private final UUID tenant;
        private boolean closed;

        Unbind(UUID tenant) {
            this.tenant = tenant;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            Deque<Unbind> dq = stack.get();
            Unbind top = dq.peek();
            if (top != this) {
                // Out-of-order unbind. Re-pushing would corrupt the stack and
                // leave a foreign tenant bound on a pooled thread, so this
                // fails loudly instead of repairing itself into a leak.
                //
                // The handle is NOT marked closed here, and the order of these
                // two statements is the whole point. Marking first would spend
                // the handle on the attempt that failed: the caller unwinds in
                // the right order afterwards, this close is then a no-op, and
                // the binding stays on the thread for every later request to
                // inherit. The failure would have caused the leak it exists to
                // prevent.
                throw new IllegalStateException(
                    "tenant bind/unbind out of order: expected=" + tenant + " top="
                        + (top == null ? null : top.tenant));
            }
            closed = true;
            dq.pop();
            if (dq.isEmpty()) {
                stack.remove();
            }
        }
    }
}

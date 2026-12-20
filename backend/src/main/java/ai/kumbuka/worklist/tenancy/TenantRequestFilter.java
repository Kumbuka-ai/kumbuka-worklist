/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.tenancy;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;

import java.util.UUID;

/**
 * Pins the tenant for the duration of a request and unbinds it after the
 * response, including on the exception path. After the response the thread
 * carries no binding at all ({@link TenantContext#clearThread()}), also where
 * the unbind failed because a binding of the request was left open, and where
 * no handle is stored to close. A binding whose handle could not be stored
 * does not outlive the request filter.
 *
 * <p>The resolver fails in one of two ways, and the filter tells them apart.
 * A {@link WebApplicationException} -- {@code NotAuthorizedException},
 * {@code ForbiddenException} and their kin -- is a refusal of a request that
 * is not entitled to a tenant or cannot be assigned one: the filter throws it
 * unchanged, and the request is refused at the HTTP boundary. A resolver that
 * means to refuse a request throws one. Any other {@link RuntimeException} is
 * a technical failure, such as the tenant directory's database being out of
 * reach: the filter binds nothing, stores no handle and lets the request run
 * on. An {@link Error} is not caught. Without a binding there is no stand-in
 * tenant: the next access to the tenant, {@link TenantContext#current()},
 * asks the resolver again. Where the resolver fails again, that failure
 * reaches the adapter, which answers it as an unexpected failure (C8.3),
 * {@code UNEXPECTED_FAILURE} with its reference and the verb, on MCP as a tool
 * error, instead of the transport failing; where it answers a tenant, the call
 * runs under that tenant. A call that needs no tenant runs through.
 *
 * <p>Runs after authentication ({@code AUTHENTICATION + 100}) so the security
 * identity is established before the tenant is resolved against it.
 *
 * <p>The database GUC is not set here. It belongs inside the transaction,
 * which opens later, per transactional method — see
 * {@link TenantBindingInterceptor}.
 */
@Provider
@Priority(Priorities.AUTHENTICATION + 100)
public class TenantRequestFilter implements ContainerRequestFilter, ContainerResponseFilter {

    /**
     * The request property that holds the handle until the response. Derived
     * from this class, so that no second place spells the service's name.
     */
    static final String CONTEXT_HANDLE = TenantRequestFilter.class.getName() + ".bound-handle";

    @Inject TenantContext context;
    @Inject TenantResolver resolver;

    @Override
    public void filter(ContainerRequestContext requestContext) {
        UUID tenant;
        try {
            tenant = resolver.currentTenant();
        } catch (RuntimeException failure) {
            if (failure instanceof WebApplicationException) {
                throw failure;
            }
            // A technical failure binds nothing. The next access to the
            // tenant asks the resolver again; a failure there reaches the
            // adapter's path, which answers it as an unexpected failure.
            return;
        }
        AutoCloseable handle = context.bind(tenant);
        try {
            requestContext.setProperty(CONTEXT_HANDLE, handle);
        } catch (RuntimeException | Error e) {
            // Without the stored handle no response filter would close the
            // binding, so it must not outlive the failure that lost it.
            context.clearThread();
            throw e;
        }
    }

    @Override
    public void filter(ContainerRequestContext requestContext,
                       ContainerResponseContext responseContext) {
        try {
            AutoCloseable handle = (AutoCloseable) requestContext.getProperty(CONTEXT_HANDLE);
            if (handle != null) {
                handle.close();
            }
        } catch (Exception e) {
            // A failed unbind means a binding of this request was left open
            // above the request's own. There is no quiet recovery from that,
            // so it becomes a 500.
            throw new IllegalStateException("tenant unbind failed", e);
        } finally {
            // The request owns the thread for its duration, so its end leaves
            // the thread without any binding, on every path: on the failed
            // unbind, which left every entry where it was, and where no handle
            // is stored, because the request's code removed it. A pooled
            // thread must not carry them into the next request.
            context.clearThread();
            requestContext.removeProperty(CONTEXT_HANDLE);
        }
    }
}

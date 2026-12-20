/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.adapter.rest;

import ai.kumbuka.security.quarkus.CurrentCallFacts;
import ai.kumbuka.worklist.adapter.payload.Payloads;
import ai.kumbuka.worklist.adapter.payload.RefusalPayload;
import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.surface.AddressParser;
import ai.kumbuka.worklist.surface.CallerActor;
import ai.kumbuka.worklist.surface.PermissionRefusal;
import ai.kumbuka.worklist.surface.PlatformLog;
import ai.kumbuka.worklist.surface.RefusalCode;
import ai.kumbuka.worklist.surface.SurfaceException;
import ai.kumbuka.worklist.surface.UnexpectedFailures;
import ai.kumbuka.worklist.surface.VerbSurface;
import io.quarkus.security.ForbiddenException;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * Turns the two families of typed refusal into HTTP, and keeps them apart.
 *
 * <h2>The status is not a judgement made here</h2>
 *
 * For a surface refusal the status travels on the reason itself. For a domain
 * refusal it is decided by the table below — one entry per reason, no default
 * branch that swallows a new one. A {@code switch} over an enum with no default
 * is what makes an added reason a compile error rather than a silent 500, and
 * this is exactly the place where a silent 500 would be indefensible: the reasons
 * are the published contract of the surface.
 *
 * <h2>The status is decided here; the reason code is not</h2>
 *
 * What goes in the body — the reason code, the message, the {@code data} — is
 * {@link RefusalPayload}'s, because DEC-0042 fixes one envelope for this
 * surface and the protocol surface alike and the two must not each build their
 * own. What is decided here is the HTTP status, which the protocol surface has
 * no equivalent of.
 *
 * <p>That split is why the not-found group below still names seven reasons
 * while the wire carries one code for all of them: the status table is the
 * service's own reading of its refusals, and the envelope is the platform's.
 *
 * <h2>Three statuses that look wrong and are not</h2>
 *
 * {@code SCOPE_UNRESOLVED} answers <strong>404</strong> rather than 403. The
 * directory answers for the bound subject only, and its answer is the set of
 * scopes a call may address, so a 403 would confirm that a scope exists to a
 * caller who may not see it — turning the error path into a scope enumerator.
 * This is the standing rule "404 and never 403", applied where it was always
 * meant to apply. A 403 is said only about a scope the caller may address:
 * {@code SCOPE_READ_ONLY} and {@code ROLE_INSUFFICIENT}, the permission its
 * door declares and the call does not hold ({@link Denied}).
 *
 * <p>{@code CONFLICT_TOKEN_STALE} answers <strong>412</strong> and not 409. The token
 * travels as {@code If-Match}, and 412 is the answer HTTP defines for a
 * precondition that did not hold — a client library retries or refreshes on it
 * without being taught anything about this scheme. 409 is kept for the states
 * that are conflicts of the object rather than of the caller's copy of it.
 *
 * <p>{@code VERB_UNBUILT} answers <strong>501</strong>. The call is
 * well-formed and correct; what is missing is on our side. A 4xx would tell
 * the caller to change something, and there is nothing they could change.
 */
@Provider
public class RefusalMapper implements ExceptionMapper<SurfaceException> {

    /*
     * The one place every refusal that reaches a REST caller passes through,
     * logged through PlatformLog by its code; the MCP adapter logs the
     * refusals it answers in the same words at the same level, and a defect
     * is logged by UnexpectedFailures on both.
     *
     * Logging here rather than at the throw sites is not tidiness: every site
     * is a chance to do it differently, and the one that gets forgotten is the
     * one somebody needed.
     *
     * DEBUG and not WARN, deliberately. A malformed address arrives on every
     * client typo, and a refusal log at WARN would make this service's
     * operational log writable by whoever calls it — flood the surface with
     * broken addresses and you fill the log. What belongs at WARN is a
     * statement about the deployment: a scope that did not resolve with the
     * session bound, and a session the read contract could not be bound for.
     * The directory that finds them logs nothing (DEC-0051, C4), so they are
     * written here, where their refusal arrives, by the code alone.
     *
     * The subject is absent, as everywhere in this service. Correlation runs
     * through a request id; a second aggregatable record of who was refused
     * what is how not-collecting-behavioural-data gets circumvented without
     * anybody deciding to.
     */

    @Inject CallContext context;

    /**
     * Mapped per exception type rather than over {@code RuntimeException}.
     *
     * <p>A mapper registered for the supertype is chosen for every runtime
     * exception the framework raises too — the 405 a wrong method produces, the
     * 415 a missing content type produces — and re-throwing them from inside a
     * mapper turns each into a 500. The framework's own refusals are part of this
     * surface's contract, so they must reach the caller as themselves.
     */
    @Override
    public Response toResponse(SurfaceException e) {
        return answer(e, context.attempted().orElse(null));
    }

    /**
     * A surface refusal as the REST surface answers it.
     *
     * @param attempted the call as the caller's surface names it; absent where
     *                  the request had not become a call
     */
    static Response answer(SurfaceException e, @Nullable String attempted) {
        PlatformLog.surfaceRefused(PlatformLog.Reason.of(e.reason()),
            PlatformLog.Status.of(e.reason()));

        Response.ResponseBuilder response = Response.status(e.reason().status())
            .type(MediaType.APPLICATION_JSON)
            .entity(RefusalPayload.of(e, attempted));

        // A 405 without Allow refuses without saying what would have worked,
        // which is the one thing the status is required to carry.
        e.allow().ifPresent(allow -> response.header(HttpHeaders.ALLOW, allow));
        return response.build();
    }

    /**
     * The WARN line of a refusal that is a statement about the deployment
     * rather than about the call (C13.3): a scope that did not resolve with
     * the session bound, and a session the read contract could not be bound
     * for. Written where the refusal arrives at the surface, for REST here and
     * for MCP in the same words by {@code McpAdapter}, by the code alone.
     */
    static void warnOnTheDeployment(WorklistException.Reason reason,
                                           PlatformLog.Reason code) {
        switch (reason) {
            case SCOPE_UNRESOLVED -> PlatformLog.scopeUnresolved(code);
            case SESSION_NOT_BOUND -> PlatformLog.sessionNotBound(code);
            default -> {
                // A refusal about the call: its DEBUG line is the whole of it.
            }
        }
    }

    /** The domain's refusals, on the same shape and the same discipline. */
    @Provider
    public static class Domain implements ExceptionMapper<WorklistException> {

        @Inject CallContext context;
        @Inject VerbSurface verbs;
        @Inject CallerActor caller;

        @Override
        public Response toResponse(WorklistException e) {
            // Every refusal at DEBUG, by its code (C13.3), a 5xx among them;
            // the two anomalies of the deployment beside it at WARN, and ERROR
            // belongs to the unexpected failure alone.
            warnOnTheDeployment(e.reason(), PlatformLog.Reason.of(e.reason()));
            return refusal(e, context, verbs, caller);
        }

        /** A refusal of the domain, or one the permission check made, as its envelope. */
        static Response refusal(WorklistException e, CallContext context, VerbSurface verbs,
                                CallerActor caller) {
            RefusalCode wire = RefusalCode.of(e.reason());
            PlatformLog.domainRefused(PlatformLog.Reason.of(e.reason()),
                PlatformLog.Status.of(wire));
            return Response.status(wire.status())
                .type(MediaType.APPLICATION_JSON)
                .entity(payload(e, context, verbs, caller))
                .build();
        }

        /**
         * The envelope of a domain refusal. A stale token carries the object
         * as it stands (DEC-0041), a refusal by state the object's state and
         * the calls open on it (C8.7), and a refusal of the caller's role the
         * calls open to it on the object (C8.7), each read again at the
         * address the path named, now that the refused write has rolled back.
         * A call at a collection -- the settings token of {@code advance}, a
         * create -- or an object the read cannot reach is answered with the
         * code alone.
         */
        private static RefusalPayload payload(WorklistException e, CallContext context,
                                              VerbSurface verbs, CallerActor caller) {
            @Nullable String attempted = context.attempted().orElse(null);
            Optional<CallContext.Target> named = context.target();
            boolean stale = e.reason() == WorklistException.Reason.CONFLICT_TOKEN_STALE;
            boolean insufficient = e.reason() == WorklistException.Reason.ROLE_INSUFFICIENT;
            if (named.isEmpty() || !(stale || insufficient || RefusalPayload.isByState(e))) {
                return RefusalPayload.of(e, attempted);
            }
            CallContext.Target at = named.get();
            Optional<VerbSurface.Result> now = readAgain(at, verbs, caller);
            if (now.isEmpty()) {
                return RefusalPayload.of(e, attempted);
            }
            if (stale) {
                return RefusalPayload.stale(e, attempted,
                    Payloads.of(at.scope(), now.get(), context.toolNames()));
            }
            String here = AddressParser.render(at.scope(), at.view(), at.id(), at.member());
            return insufficient
                ? RefusalPayload.withNext(e, attempted, at.scope(), here, now.get(),
                    context.toolNames())
                : RefusalPayload.byState(e, attempted, at.scope(), here, now.get(),
                    context.toolNames());
        }

        /**
         * The object the path named, as it stands now: the membership, or,
         * where none stands at that address -- a plan the state refused --
         * the iteration it would have stood in; empty where neither reads.
         */
        private static Optional<VerbSurface.Result> readAgain(CallContext.Target at,
                                                              VerbSurface verbs,
                                                              CallerActor caller) {
            String member = at.member();
            if (member != null) {
                try {
                    return Optional.of(verbs.readMembership(caller.subject(), at.scope(),
                        at.view(), at.id(), member));
                } catch (WorklistException | SurfaceException absent) {
                    // No membership at this address: the iteration answers for it.
                } catch (ForbiddenException | NotFoundException unreadable) {
                    // The permission check refused the read: the caller does
                    // not hold the permission to read, or may not address the
                    // scope.
                    return Optional.empty();
                }
            }
            try {
                return Optional.of(verbs.read(caller.subject(), at.scope(), at.view(), at.id()));
            } catch (WorklistException | SurfaceException unreadable) {
                return Optional.empty();
            } catch (ForbiddenException | NotFoundException unreadable) {
                // The permission check refused the read, as above.
                return Optional.empty();
            }
        }

    }

    /**
     * A call the permission check refused: the door declares a permission the
     * call does not hold, or the call may address no scope. The check has
     * decided; the answer is the service's own code for it, chosen once for
     * both surfaces by {@link PermissionRefusal} from the facts the check read,
     * in the envelope and with the status every domain refusal has. It is not
     * the security layer's bare 403: that would be no envelope, and this call
     * was authenticated and refused. A refusal about the caller, not the
     * deployment: no WARN line.
     *
     * <p>A scope outside the call's set is not answered here. The check answers
     * it with the framework's not-found, which {@link Unexpected} turns into
     * the one {@code NOT_FOUND} every absent or invisible object has.
     */
    @Provider
    public static class Denied implements ExceptionMapper<ForbiddenException> {

        @Inject CallContext context;
        @Inject VerbSurface verbs;
        @Inject CallerActor caller;
        @Inject CurrentCallFacts facts;

        @Override
        public Response toResponse(ForbiddenException refused) {
            return Domain.refusal(PermissionRefusal.of(facts.find()), context, verbs, caller);
        }
    }

    /**
     * Every failure nobody anticipated, in the same envelope (DEC-0043 R13),
     * and the framework's own 404 and 405 (C8.3).
     *
     * <p>Registered for {@link Exception} and therefore chosen only where no
     * more specific mapper applies: the two typed refusals above keep theirs.
     * The framework's answers travel as {@link WebApplicationException}. A
     * route that does not exist is {@code NOT_FOUND}, byte for byte the one of
     * an absent object (C8.4); a method the route does not take is {@code
     * VERB_NOT_CARRIED} with {@code Allow} and the verbs carried at the
     * address (C3.3). Every other status of the framework -- a 415 for a body
     * of the wrong type, the security layer's 401 with its challenge -- is
     * handed back as it came: the authentication exception of DEC-0042.
     *
     * <p>The exception's own message never reaches the caller: whatever threw
     * it wrote it, and it can carry a value the call sent. The log line and
     * the answer share a reference instead, and the line names the exception
     * type only (DEC-0051).
     */
    @Provider
    public static class Unexpected implements ExceptionMapper<Exception> {

        @Context UriInfo uri;
        @Inject CallContext context;

        @Override
        public Response toResponse(Exception e) {
            if (e instanceof WebApplicationException framework) {
                Response given = framework.getResponse();
                return switch (given.getStatus()) {
                    case 404 -> refusal(new SurfaceException(RefusalCode.NOT_FOUND));
                    case 405 -> methodNotCarried(given, depthOf(uri.getPath()));
                    default -> given;
                };
            }
            return Response.status(RefusalCode.UNEXPECTED_FAILURE.status())
                .type(MediaType.APPLICATION_JSON)
                .entity(RefusalPayload.unexpected(UnexpectedFailures.logged(null, e),
                    context.attempted().orElse(null)))
                .build();
        }

        /**
         * The framework's 405 in the envelope: the verbs carried at the
         * address where it is one, and the route's methods in {@code Allow}.
         * The framework's own {@code Allow} is taken where it sends one.
         */
        private static Response methodNotCarried(Response given,
                                                 Optional<CustomMethod.Depth> depth) {
            String allow = given.getHeaderString(HttpHeaders.ALLOW);
            if (allow == null) {
                allow = depth.map(CustomMethod::allow).orElse(null);
            }
            return refusal(new SurfaceException(RefusalCode.VERB_NOT_CARRIED, allow, List.of(),
                depth.map(CustomMethod::accepts).orElse(List.of()), null));
        }

        /**
         * The depth of a REST path: a collection, an object, a membership, or
         * none. A path of the administration surface has no depth of the verb
         * surface, so its 405 names no verbs and keeps the framework's
         * {@code Allow}.
         */
        private static Optional<CustomMethod.Depth> depthOf(String path) {
            String[] segments = (path.startsWith("/") ? path.substring(1) : path).split("/", -1);
            if (segments.length < 3 || !"api".equals(segments[0])
                    || AddressParser.ADMINISTRATION.equals(segments[2])) {
                return Optional.empty();
            }
            return switch (segments.length) {
                case 3 -> Optional.of(CustomMethod.Depth.COLLECTION);
                case 4 -> Optional.of(CustomMethod.Depth.ITEM);
                case 5 -> Optional.of(CustomMethod.Depth.MEMBERSHIP);
                default -> Optional.empty();
            };
        }

        /**
         * A surface refusal as the REST surface answers it, through the one
         * mapping above. The framework refused before any route named a verb,
         * so it carries no {@code attempted}.
         */
        private static Response refusal(SurfaceException refused) {
            return answer(refused, null);
        }
    }
}

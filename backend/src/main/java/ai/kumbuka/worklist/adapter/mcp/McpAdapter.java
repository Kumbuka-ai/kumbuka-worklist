/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.worklist.adapter.mcp;

import ai.kumbuka.security.quarkus.CurrentCallFacts;
import ai.kumbuka.worklist.adapter.payload.CapabilitiesPayload;
import ai.kumbuka.worklist.adapter.payload.EmptyPayload;
import ai.kumbuka.worklist.adapter.payload.InitializePayload;
import ai.kumbuka.worklist.adapter.payload.ObjectPayload;
import ai.kumbuka.worklist.adapter.payload.Payloads;
import ai.kumbuka.worklist.adapter.payload.RefusalPayload;
import ai.kumbuka.worklist.adapter.payload.RpcErrorBodyPayload;
import ai.kumbuka.worklist.adapter.payload.RpcErrorDataPayload;
import ai.kumbuka.worklist.adapter.payload.RpcErrorPayload;
import ai.kumbuka.worklist.adapter.payload.RpcResultPayload;
import ai.kumbuka.worklist.adapter.payload.ServerInfoPayload;
import ai.kumbuka.worklist.adapter.payload.TextContentPayload;
import ai.kumbuka.worklist.adapter.payload.ToolListPayload;
import ai.kumbuka.worklist.adapter.payload.ToolResultPayload;
import ai.kumbuka.worklist.domain.ControlFieldService;
import ai.kumbuka.worklist.domain.QueryFilter;
import ai.kumbuka.worklist.domain.QuerySpec;
import ai.kumbuka.worklist.domain.Selector;
import ai.kumbuka.worklist.domain.WorklistException;
import ai.kumbuka.worklist.surface.AddressParser;
import ai.kumbuka.worklist.surface.CallerActor;
import ai.kumbuka.worklist.surface.PermissionRefusal;
import ai.kumbuka.worklist.surface.PlatformLog;
import ai.kumbuka.worklist.surface.ProtocolMessages;
import ai.kumbuka.worklist.surface.SchemaAdditions;
import ai.kumbuka.worklist.surface.SurfaceDeclaration;
import ai.kumbuka.worklist.surface.SurfaceException;
import ai.kumbuka.worklist.surface.UnexpectedFailures;
import ai.kumbuka.worklist.surface.VerbInput;
import ai.kumbuka.worklist.surface.VerbName;
import ai.kumbuka.worklist.surface.VerbSurface;
import ai.kumbuka.worklist.tenancy.TenantBound;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.properties.IfBuildProperty;
import io.quarkus.qute.i18n.MessageBundles;
import io.quarkus.security.Authenticated;
import io.quarkus.security.ForbiddenException;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The MCP exposition of the verb surface: a projection that omits and adds
 * nothing.
 *
 * <p>It calls {@link VerbSurface} and reimplements no verb, so the two
 * expositions cannot drift on what an act does or in which order it checks. What
 * differs is only expression — JSON-RPC over one endpoint here, method and path
 * there.
 *
 * <h2>Why the address arrives complete, and the REST path does not</h2>
 *
 * MCP is JSON-RPC over a single endpoint: tool name and arguments necessarily
 * travel in the body, and there is no request line an address could travel in. So
 * the address arrives whole, scheme included, and this adapter validates it. The
 * REST adapter constructs the address from the path instead. The two are
 * asymmetric by nature rather than by accident, and neither is a round trip of
 * the other.
 *
 * <h2>The verbs of other services are not simply missing</h2>
 *
 * They are absent from {@code tools/list}, which is what "MCP omits" means. But a
 * call naming one of them answers the same typed refusal the REST surface
 * answers, rather than "unknown tool" — and the two classes are answered apart:
 * a verb the scheme does not carry is a category error, and one it carries
 * unbuilt says so. The difference matters: unknown tool says the caller mistyped,
 * a category error says the act does not exist in this scheme, and neither of
 * those is "not yet".
 *
 * <h2>The protocol</h2>
 *
 * JSON-RPC 2.0 at {@code POST /mcp}, protocol {@code 2025-06-18}, the methods
 * {@code initialize}, {@code ping}, {@code tools/list} and {@code tools/call}
 * (C4.1). A tool is named {@code worklist_<verb>}; the bare verb is still taken
 * on {@code tools/call} until the breaking step (C4.2). A tool name that calls
 * no verb is a fault of the protocol, -32602 with the declared tool names under
 * {@code error.data.accepts}; an unknown method is -32601 (C4.3).
 *
 * <p>Present only where the build says so: {@code kumbuka.local-mcp.enabled},
 * on unless set to {@code false} (C4.6).
 */
@IfBuildProperty(name = "kumbuka.local-mcp.enabled", stringValue = "true", enableIfMissing = true)
@Path("/mcp")
@Authenticated
@TenantBound
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class McpAdapter {

    /** The revision of the MCP protocol this adapter speaks. */
    private static final String PROTOCOL_VERSION = "2025-06-18";

    private static final String JSONRPC = "2.0";

    /** The envelope's version field, by name. */
    private static final String KEY_JSONRPC = "jsonrpc";
    private static final String KEY_ID = "id";
    private static final String KEY_NAME = "name";

    /** The arguments a verb takes when it acts on no existing object. */
    private static final String ARG_SCOPE = "scope";
    private static final String ARG_SELECTOR = "selector";
    private static final String ARG_ADDRESS = "address";
    private static final String ARG_TOKEN = "conflict_token";
    private static final String ARG_FIELDS = "fields";

    /** The idempotency key of a create (C10.4). */
    private static final String ARG_KEY = "idempotency_key";

    /** The graph verbs' target and type arguments. */
    private static final String ARG_TO_ITEM = "to_item";
    private static final String ARG_TYPE = "type";
    private static final String ARG_NAME = "name";
    private static final String ARG_VERSION = "version";

    /** The token a tag verb attaches or detaches. */
    private static final String ARG_TAG = "tag";

    /** The reporting instance and the entries of a booking. */
    private static final String ARG_INSTANCE = SurfaceDeclaration.BOOK_INSTANCE;
    private static final String ARG_ENTRIES = SurfaceDeclaration.BOOK_ENTRIES;

    /** The text of an addendum. */
    private static final String ARG_TEXT = SurfaceDeclaration.ADDENDUM_TEXT;

    /** How much of an item's fulfilment ledger a read answers. */
    private static final String ARG_FULFILMENT = SurfaceDeclaration.FULFILMENT_ARGUMENT;

    /** How much of an item's cancelled references and relations a read answers. */
    private static final String ARG_CANCELLED = SurfaceDeclaration.CANCELLED_ARGUMENT;

    /** The status and the reason of a transition of an item. */
    private static final String ARG_STATUS = SurfaceDeclaration.STATUS_ARGUMENT;
    private static final String ARG_REASON = SurfaceDeclaration.REASON_ARGUMENT;

    /** The query's filter and paging, as arguments rather than address parts. */
    private static final String ARG_FILTER = QueryFilter.FILTER_ARGUMENT;
    private static final String ARG_PAGE_SIZE = QuerySpec.PAGE_SIZE_ARGUMENT;
    private static final String ARG_FIELD = ControlFieldService.HISTORY_FIELD;
    private static final String ARG_AFTER = QuerySpec.AFTER_ARGUMENT;
    private static final String ARG_SORT = QuerySpec.SORT_ARGUMENT;
    private static final String ARG_DIRECTION = QuerySpec.DIRECTION_ARGUMENT;

    /** JSON-RPC's own codes. Protocol faults only — a refused verb is not one. */
    private static final int PARSE_ERROR = -32700;

    /** The shape a request is read into. */
    private static final TypeReference<Map<String, Object>> REQUEST = new TypeReference<>() { };

    private static final int METHOD_NOT_FOUND = -32601;

    private static final int INVALID_PARAMS = -32602;

    @Inject VerbSurface verbs;
    @Inject CallerActor caller;
    @Inject ObjectMapper json;
    @Inject CurrentCallFacts facts;

    /** What the build adds to the declaration of {@code define}, which the tool list carries. */
    @Inject SchemaAdditions added;

    /** The service's version, from the build: the POM's version, never a literal (C4.5). */
    @Inject
    @ConfigProperty(name = "quarkus.application.version")
    String version;

    /**
     * One JSON-RPC request.
     *
     * <p>The body arrives as text and is read here, so that a body that is no
     * JSON is answered as JSON-RPC asks -- the parse error, under an {@code id}
     * that stands as {@code null} -- and not by the framework's bare 400.
     */
    @POST
    public Response rpc(@Nullable String body) {
        Map<String, Object> request;
        try {
            request = body == null || body.isBlank() ? null
                : json.readValue(body, REQUEST);
        } catch (JsonProcessingException unreadable) {
            // The parser's message quotes the body back, so it stays in here
            // (DEC-0043 R18).
            return error(null, PARSE_ERROR, protocol().envelopeRequired(), null);
        }
        if (request == null || !JSONRPC.equals(request.get(KEY_JSONRPC))) {
            return error(null, INVALID_PARAMS, protocol().envelopeRequired(),
                null);
        }

        Object id = request.get(KEY_ID);
        String method = string(request, "method").orElse("");

        // A notification carries no id and takes no answer. Answering one is a
        // protocol error on our side, not a courtesy.
        if (id == null) {
            return Response.accepted().build();
        }

        return switch (method) {
            case "initialize" -> result(id, initialize());
            case "ping" -> result(id, new EmptyPayload());
            case "tools/list" -> result(id, new ToolListPayload(McpTools.declared(added)));
            case "tools/call" -> call(id, arguments(request, "params"));
            // The method that arrived is the caller's and never comes back
            // (DEC-0043 R19); the answer names the methods this server speaks.
            default -> error(id, METHOD_NOT_FOUND, protocol().methodUnknown(),
                null);
        };
    }

    // ======================================================================
    // The four methods
    // ======================================================================

    private InitializePayload initialize() {
        return new InitializePayload(PROTOCOL_VERSION,
            new CapabilitiesPayload(new EmptyPayload()),
            new ServerInfoPayload("kumbuka-worklist", version));
    }

    /**
     * One tool call. A name that calls no verb is a fault of the protocol and
     * answers as one (C4.3); every other outcome is the call's, made and
     * answered, refused or not.
     */
    private Response call(Object id, Map<String, Object> params) {
        Optional<String> verb = string(params, KEY_NAME).flatMap(McpTools::verbOf);
        if (verb.isEmpty()) {
            // The tool name that arrived is the caller's and never comes back
            // (DEC-0043 R19); the answer names the tools this server declares.
            return error(id, INVALID_PARAMS, protocol().toolUnknown(),
                new RpcErrorDataPayload(McpTools.names()));
        }
        return result(id, call(verb.get(), present(arguments(params, "arguments"))));
    }

    /**
     * Runs one tool call.
     *
     * <p>A refused verb comes back as {@code isError} on a successful JSON-RPC
     * response, never as a JSON-RPC error. The distinction is the protocol's and
     * it is worth keeping: a JSON-RPC error says the call could not be made, and
     * every refusal in this service is a call that was made and answered.
     *
     * <p>The route stands once the tool name has named a verb, so every
     * refusal from here on carries {@code attempted}, the tool name (C6.2,
     * C8.7) -- whichever spelling of it the call arrived under, since the
     * declared one is what this surface names.
     */
    private ToolResultPayload call(String verb, Map<String, Object> arguments) {
        VerbName called = VerbSurface.declaredVerb(verb);
        String attempted = SurfaceDeclaration.toolName(called);
        try {
            return content(invoke(verb, arguments), false);
        } catch (SurfaceException e) {
            PlatformLog.assistantSurfaceRefused(PlatformLog.Reason.of(e.reason()));
            return content(RefusalPayload.of(e, attempted), true);
        } catch (WorklistException e) {
            // The same envelope the REST path answers with, built by the same
            // method — which is what makes "one envelope, whichever hop" a
            // property of the construction and not a claim about it.
            PlatformLog.Reason code = PlatformLog.Reason.of(e.reason());
            PlatformLog.assistantDomainRefused(code);
            warnOnTheDeployment(e.reason(), code);
            return content(domainRefusal(e, attempted, arguments), true);
        } catch (ForbiddenException e) {
            // The permission check refused the call before its door opened;
            // its code is chosen once, for both surfaces, from the facts. A
            // refusal about this caller, not the deployment: no WARN line.
            WorklistException refused = PermissionRefusal.of(facts.find());
            PlatformLog.assistantDomainRefused(PlatformLog.Reason.of(refused.reason()));
            return content(domainRefusal(refused, attempted, arguments), true);
        } catch (NotFoundException e) {
            // The permission check answered a scope outside the call's set as
            // a scope that does not exist, and logged the reason; the caller
            // reads the one not-found.
            WorklistException absent =
                new WorklistException(WorklistException.Reason.SCOPE_UNRESOLVED);
            PlatformLog.assistantDomainRefused(PlatformLog.Reason.of(absent.reason()));
            return content(RefusalPayload.of(absent, attempted), true);
        } catch (RuntimeException e) {
            // DEC-0043 R13: a defect answers as one, with a reference the log
            // line shares, and nothing the exception said.
            return content(RefusalPayload.unexpected(UnexpectedFailures.logged(called, e),
                attempted), true);
        }
    }

    /**
     * The WARN line of a refusal that is a statement about the deployment
     * rather than about the call (C13.3), in the words the REST surface writes
     * it in: the directory that finds the anomaly logs nothing (DEC-0051, C4),
     * so it is written where its refusal arrives, by the code alone.
     */
    private static void warnOnTheDeployment(WorklistException.Reason reason,
                                            PlatformLog.Reason code) {
        switch (reason) {
            case SCOPE_UNRESOLVED -> PlatformLog.scopeUnresolved(code);
            case SESSION_NOT_BOUND -> PlatformLog.sessionNotBound(code);
            default -> {
                // A refusal about the call: its DEBUG line is the whole of it.
            }
        }
    }

    /**
     * A domain refusal in the envelope. A stale token carries the object as it
     * stands (DEC-0041), a refusal by state the object's state and the calls
     * open on it (C8.7), and a refusal of the caller's role the calls open to
     * it on the object (C8.7), each read again at the address the call named,
     * now that the refused write has rolled back. A call that names no address
     * -- the settings token of {@code advance}, a create -- or an object the
     * read cannot reach is answered with the code alone.
     */
    private RefusalPayload domainRefusal(WorklistException e, String attempted,
                                         Map<String, Object> in) {
        boolean stale = e.reason() == WorklistException.Reason.CONFLICT_TOKEN_STALE;
        boolean insufficient = e.reason() == WorklistException.Reason.ROLE_INSUFFICIENT;
        if (!(stale || insufficient || RefusalPayload.isByState(e))
                || !(in.get(ARG_ADDRESS) instanceof String address)) {
            return RefusalPayload.of(e, attempted);
        }
        Optional<Address> at = readable(address);
        Optional<VerbSurface.Result> now = at.flatMap(this::readAgain);
        if (now.isEmpty()) {
            return RefusalPayload.of(e, attempted);
        }
        if (stale) {
            return RefusalPayload.stale(e, attempted, Payloads.of(at.get().scope(), now.get(), true));
        }
        String here = AddressParser.render(at.get().scope(), at.get().view(), at.get().head(),
            at.get().member());
        return insufficient
            ? RefusalPayload.withNext(e, attempted, at.get().scope(), here, now.get(), true)
            : RefusalPayload.byState(e, attempted, at.get().scope(), here, now.get(), true);
    }

    /** The address a refused call named, where it parses; empty where it does not. */
    private Optional<Address> readable(String address) {
        try {
            return Optional.of(address(Map.of(ARG_ADDRESS, address)));
        } catch (SurfaceException unparsed) {
            return Optional.empty();
        }
    }

    /**
     * The object the call named, as it stands now: the membership, or, where
     * none stands at that address -- a plan the state refused -- the iteration
     * it would have stood in; empty where neither reads.
     */
    private Optional<VerbSurface.Result> readAgain(Address at) {
        String member = at.member();
        if (member != null) {
            try {
                return Optional.of(verbs.readMembership(caller.subject(), at.scope(), at.view(),
                    at.head(), member));
            } catch (WorklistException | SurfaceException absent) {
                // No membership at this address: the iteration answers for it.
            } catch (ForbiddenException | NotFoundException unreadable) {
                // The permission check refused the read: the caller does not
                // hold the permission to read, or may not address the scope.
                return Optional.empty();
            }
        }
        try {
            return Optional.of(verbs.read(caller.subject(), at.scope(), at.view(), at.head()));
        } catch (WorklistException | SurfaceException unreadable) {
            return Optional.empty();
        } catch (ForbiddenException | NotFoundException unreadable) {
            // The permission check refused the read, as above.
            return Optional.empty();
        }
    }

    /**
     * The arguments that arrived with a value.
     *
     * <p>DEC-0043 R17: JSON {@code null} on an argument means the argument is
     * absent. Dropping the null-valued names here, once, before any verb reads
     * them, makes "null and absent answer alike" a property of the
     * construction: an optional argument then takes its default and a
     * mandatory one is refused as {@code ARGUMENT_MISSING}, on every tool.
     */
    private static Map<String, Object> present(Map<String, Object> arguments) {
        Map<String, Object> present = new LinkedHashMap<>();
        arguments.forEach((name, value) -> {
            if (value != null) {
                present.put(name, value);
            }
        });
        return present;
    }

    /**
     * Refuses a name the tool does not declare, at the top level of its
     * arguments (DEC-0043 R4). The answer names the arguments the tool
     * declares and never the name that arrived (R19); nothing is accepted and
     * discarded. A form fault, decided before any scope is resolved (C1.3).
     */
    private static void requireDeclared(List<String> declared, Map<String, Object> in) {
        if (!declared.containsAll(in.keySet())) {
            throw SurfaceException.unknown(declared);
        }
    }

    // ======================================================================
    // The verbs
    // ======================================================================

    /** @param verb a verb this service carries or refuses by name ({@link McpTools#verbOf}) */
    private Object invoke(String verb, Map<String, Object> in) {
        McpTools.argumentsOf(verb).ifPresent(declared -> requireDeclared(declared, in));
        return switch (verb) {
            case "create" -> create(in);
            case "read" -> read(in);
            case "history" -> history(in);
            case "update" -> update(in);
            case "query" -> query(in);
            case "close" -> close(in);

            // The transitions of an item.
            case "submit" -> submit(in);
            case "discard" -> discard(in);
            case "start" -> start(in);
            case "return" -> returnItem(in);

            case "advance" -> advance(in);
            case "plan" -> plan(in);
            case "unplan" -> unplan(in);

            // Built by SPRINT_171.2, addressed at the item view.
            case "relate" -> relate(in);
            case "unrelate" -> unrelate(in);
            case "validate" -> validate(in);

            // The item types and the versions of their schemas, at the item view.
            case "type_declare" -> typeDeclare(in);
            case "define" -> define(in);
            case "activate" -> activate(in);

            // The tags, addressed at an item.
            case "tag_attach" -> tagAttach(in);
            case "tag_detach" -> tagDetach(in);

            // The fulfilment ledger, addressed at an item.
            case "book" -> book(in);

            // The addenda, addressed at an item.
            case "addendum" -> addendum(in);

            // Not in tools/list, and still answered by name.
            case "send", "append", "digest", "abandon", "block", "resume", "consume" ->
                refused(in, verb, false);

            default -> throw new IllegalStateException(
                "a verb McpTools names has no arm here");
        };
    }

    /**
     * A create, always of a draft where it creates an item: the assistant
     * surface creates and submits in two acts (TAR-0002 B12), so the tool
     * declares no {@code submit} and an argument of that name is refused as
     * one the tool does not declare.
     */
    private Object create(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.create(caller.subject(), scope,
            required(in, ARG_SELECTOR), fields(in).orElse(null), text(in, ARG_KEY).orElse(null)));
    }

    private ObjectPayload read(Map<String, Object> in) {
        Optional<String> fulfilment = text(in, ARG_FULFILMENT);
        Optional<String> cancelled = text(in, ARG_CANCELLED);
        Address at = address(in);
        String member = at.member();
        if (member != null && fulfilment.isPresent()
                && !SurfaceDeclaration.FULFILMENT_LATEST.equals(fulfilment.get())) {
            // A membership carries no ledger: a form fault, decided before the scope.
            throw SurfaceException.invalid(ARG_FULFILMENT);
        }
        if (member != null && cancelled.isPresent()
                && !SurfaceDeclaration.CANCELLED_COUNT.equals(cancelled.get())) {
            // A membership carries no edges: a form fault, decided before the scope.
            throw SurfaceException.invalid(ARG_CANCELLED);
        }
        return dressed(at.scope(), member != null
            ? verbs.readMembership(caller.subject(), at.scope(), at.view(), at.head(),
                member)
            : verbs.read(caller.subject(), at.scope(), at.view(), at.head(),
                fulfilment.orElse(null), cancelled.orElse(null)));
    }

    /**
     * The history of a control field of an item: the field by its name, and
     * the paging handed on raw, read by the verb surface as the REST query
     * parameters are.
     */
    private Object history(Map<String, Object> in) {
        Optional<String> field = text(in, ARG_FIELD);
        Address at = address(in);
        return Payloads.of(verbs.history(caller.subject(), at.scope(), at.view(), at.head(),
            field.orElse(null), in.get(ARG_PAGE_SIZE), in.get(ARG_AFTER)));
    }

    private Object update(Map<String, Object> in) {
        Address at = address(in);
        String token = token(in);
        String member = at.member();

        return dressed(at.scope(), member != null
            ? verbs.updateMembership(caller.subject(), at.scope(), at.view(), at.head(),
                member, token, fields(in).orElse(null))
            : verbs.update(caller.subject(), at.scope(), at.view(), at.head(), token,
                fields(in).orElse(null)));
    }

    private Object query(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        String selector = required(in, ARG_SELECTOR);

        // The filter and the paging arrive as arguments, not as address
        // parts: an address without an id part is reserved. They are handed on
        // raw and read by the verb surface, the same reading the REST query
        // string gets — an instanceof here that fell through to "no filter" is
        // exactly how a filter sent as a JSON string used to answer the whole
        // set. An argument that is none of them is handed on too and refused by
        // name. Every sort the view declares is offered here as on REST (C4.7).
        QuerySpec spec = new QuerySpec(in.get(ARG_FILTER), in.get(ARG_PAGE_SIZE),
            in.get(ARG_AFTER), in.get(ARG_SORT), in.get(ARG_DIRECTION), List.of());
        return Payloads.of(scope,
            verbs.query(caller.subject(), scope, selector, spec), true);
    }

    private Object close(Map<String, Object> in) {
        Optional<String> reason = text(in, ARG_REASON);
        Optional<String> status = text(in, ARG_STATUS);
        Address at = address(in);
        Object produced = in.get("produced");
        return dressed(at.scope(), verbs.close(caller.subject(), at.scope(), at.view(),
            at.head(), token(in), new VerbInput.Closing(
                produced == null ? null : String.valueOf(produced),
                reason.orElse(null), status.orElse(null))));
    }

    private Object submit(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.submit(caller.subject(), at.scope(), at.view(),
            at.head(), token(in)));
    }

    private Object discard(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.discard(caller.subject(), at.scope(), at.view(),
            at.head(), token(in)));
    }

    private Object start(Map<String, Object> in) {
        Optional<String> status = text(in, ARG_STATUS);
        Address at = address(in);
        return dressed(at.scope(), verbs.start(caller.subject(), at.scope(), at.view(),
            at.head(), token(in), status.orElse(null)));
    }

    /** {@code return}; the reason is refused by the surface where it is missing. */
    private Object returnItem(Map<String, Object> in) {
        Optional<String> reason = text(in, ARG_REASON);
        Optional<String> status = text(in, ARG_STATUS);
        Address at = address(in);
        return dressed(at.scope(), verbs.return_(caller.subject(), at.scope(), at.view(),
            at.head(), token(in), reason.orElse(null), status.orElse(null)));
    }

    private Object advance(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.advance(caller.subject(), scope,
            required(in, ARG_SELECTOR), token(in)));
    }

    private Object plan(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.plan(caller.subject(), at.scope(), at.view(),
            at.head(), at.member(), token(in)));
    }

    private Object unplan(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.unplan(caller.subject(), at.scope(), at.view(),
            at.head(), at.member(), token(in)));
    }

    private Object relate(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.relate(caller.subject(), at.scope(), at.view(),
            at.head(), token(in),
            new VerbInput.Edge(required(in, ARG_TO_ITEM), required(in, ARG_TYPE))));
    }

    /**
     * {@code unrelate}; the reason is checked here for its JSON type alone, a
     * form fault decided before the scope (C1.3), and refused by the surface
     * where it is missing or empty.
     */
    private Object unrelate(Map<String, Object> in) {
        Optional<String> reason = text(in, ARG_REASON);
        Address at = address(in);
        return dressed(at.scope(), verbs.unrelate(caller.subject(), at.scope(), at.view(),
            at.head(), token(in),
            new VerbInput.Edge(required(in, ARG_TO_ITEM), required(in, ARG_TYPE)),
            reason.orElse(null)));
    }

    private Object validate(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.validate(caller.subject(), scope,
            required(in, ARG_SELECTOR)));
    }

    /** {@code type_declare}, at the item view of the scope. */
    private Object typeDeclare(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.typeDeclare(caller.subject(), scope, Selector.ITEM,
            text(in, ARG_NAME).orElse(null)));
    }

    /**
     * {@code define}, at the item view of the scope. The version is checked
     * here for its JSON type alone, a form fault decided before the scope
     * (C1.3); its form is read by the domain against the version's own rules.
     */
    private Object define(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.define(caller.subject(), scope, Selector.ITEM,
            text(in, ARG_TYPE).orElse(null), fields(in).orElse(null)));
    }

    /** {@code activate}, at the item view of the scope, by a person alone. */
    private Object activate(Map<String, Object> in) {
        String scope = required(in, ARG_SCOPE);
        return dressed(scope, verbs.activate(caller.subject(), scope, Selector.ITEM,
            text(in, ARG_TYPE).orElse(null), version(in).orElse(null), caller.person()));
    }

    /**
     * The number of a version, where it arrived: a whole number from 1, and a
     * form fault decided before the scope (C1.3) for any other value.
     */
    private static Optional<Integer> version(Map<String, Object> in) {
        Object value = in.get(ARG_VERSION);
        if (value == null) {
            return Optional.empty();
        }
        if ((value instanceof Integer || value instanceof Long)
                && ((Number) value).longValue() >= 1
                && ((Number) value).longValue() <= Integer.MAX_VALUE) {
            return Optional.of(((Number) value).intValue());
        }
        throw SurfaceException.invalid(ARG_VERSION);
    }

    private Object tagAttach(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.tagAttach(caller.subject(), at.scope(), at.view(),
            at.head(), required(in, ARG_TAG)));
    }

    private Object tagDetach(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.tagDetach(caller.subject(), at.scope(), at.view(),
            at.head(), required(in, ARG_TAG)));
    }

    /**
     * A booking. The instance and the entries are checked here for their
     * JSON type alone, a form fault decided before the scope (C1.3); an empty
     * instance or list is handed on and refused by the domain with the field
     * it concerns. A missing one is refused by the surface after the scope.
     */
    private Object book(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.book(caller.subject(), at.scope(), at.view(),
            at.head(), new VerbInput.Booking(text(in, ARG_INSTANCE).orElse(null),
                list(in, ARG_ENTRIES).orElse(null))));
    }

    /**
     * An addendum. The text is checked here for its JSON type alone, a form
     * fault decided before the scope (C1.3); a missing or empty one is
     * refused by the surface.
     */
    private Object addendum(Map<String, Object> in) {
        Address at = address(in);
        return dressed(at.scope(), verbs.addendum(caller.subject(), at.scope(), at.view(),
            at.head(), text(in, ARG_TEXT).orElse(null)));
    }

    /**
     * The seven verbs of other services, which do not act here.
     *
     * <p>The address is optional here, and that is deliberate: a caller reaching
     * for a verb this scheme does not have has often not worked out what it would
     * be addressed at either, and demanding an address first would answer a
     * question about the address when the answer they need is about the verb.
     * What is not optional is the scope, because the refusal sits behind scope
     * visibility.
     */
    private Object refused(Map<String, Object> in, String verb, boolean unbuilt) {
        Optional<AddressParser.Parts> at = optional(in, ARG_ADDRESS).map(AddressParser::uri);

        String scope = at.map(AddressParser.Parts::scope).orElseGet(() -> required(in, ARG_SCOPE));
        String view = at.map(AddressParser.Parts::view).orElseGet(() -> required(in, ARG_SELECTOR));
        String id = at.map(AddressParser.Parts::id).orElse(null);

        if (unbuilt) {
            verbs.unbuilt(caller.subject(), scope, view, id, verb);
        } else {
            verbs.uncarried(caller.subject(), scope, view, id, verb);
        }
        throw new IllegalStateException("a verb that does not act returned instead of refusing");
    }

    // ======================================================================
    // Arguments
    // ======================================================================

    /**
     * An address taken apart, with the membership's second segment separated.
     *
     * <p>The split happens here rather than in the surface because the surface
     * receives the parts the REST path already carries separately. Doing it the
     * other way — a surface that took one string — would make the REST adapter
     * join what it had, which is a round trip through a form neither side needs.
     *
     * @param member the membership's item segment; absent where the address
     *               names an object rather than a membership
     */
    private record Address(String scope, String view, String head, @Nullable String member) {
    }

    private Address address(Map<String, Object> in) {
        AddressParser.Parts parts = AddressParser.uri(required(in, ARG_ADDRESS));
        int at = parts.id().indexOf('/');
        return at < 0
            ? new Address(parts.scope(), parts.view(), parts.id(), null)
            : new Address(parts.scope(), parts.view(), parts.id().substring(0, at),
                parts.id().substring(at + 1));
    }

    /**
     * The field map of a write.
     *
     * <p>Absent and not an empty map, so that the surface can tell "no
     * arguments arrived" from "an empty object arrived" — the first is a call
     * that forgot something and the second is a caller asking for nothing to
     * change, which the domain answers by writing nothing at all.
     */
    @SuppressWarnings("unchecked")
    private Optional<VerbInput.Fields> fields(Map<String, Object> in) {
        Object raw = in.get(ARG_FIELDS);
        if (raw == null) {
            return Optional.empty();
        }
        if (!(raw instanceof Map)) {
            // A form fault: decided before the scope (C1.3).
            throw SurfaceException.invalid(ARG_FIELDS);
        }
        return Optional.of(new VerbInput.Fields((Map<String, Object>) raw));
    }

    /** An answer, with the calls open on it named by their tool names (C6.2). */
    private static ObjectPayload dressed(String scope, VerbSurface.Result result) {
        return Payloads.of(scope, result, true);
    }

    private String required(Map<String, Object> in, String name) {
        String value = optional(in, name).orElse(null);
        if (value == null) {
            visibleFirst(in, name);
            throw SurfaceException.missing(name);
        }
        if (value.isBlank()) {
            // A form fault: decided before the scope (C1.3).
            throw SurfaceException.invalid(name);
        }
        return value;
    }

    /**
     * The conflict token a write presents; absent where the call left it out.
     *
     * <p>Not refused here where it is absent: a write without its token is
     * {@code CONFLICT_TOKEN_MISSING}, decided by the verb surface after the
     * scope and the arguments the call does not declare, as on REST, where the
     * token travels as {@code If-Match} (C10.3). A value that is no text, or
     * a blank one, is a form fault, decided before the scope (C1.3).
     */
    private static @Nullable String token(Map<String, Object> in) {
        Optional<String> token = text(in, ARG_TOKEN);
        if (token.isPresent() && token.get().isBlank()) {
            throw SurfaceException.invalid(ARG_TOKEN);
        }
        return token.orElse(null);
    }

    /**
     * Resolves the scope the call names, before a missing argument of the
     * call is refused: a stranger is answered NOT_FOUND for a call that left
     * an argument out, as the verb surface answers it where the REST body
     * leaves one out. A fault of form is decided before the scope (C1.3) and
     * does not come here. Where the call names no scope -- the missing
     * argument is the address or the scope itself -- there is nothing to
     * resolve and the argument's own refusal stands.
     */
    private void visibleFirst(Map<String, Object> in, @Nullable String refused) {
        Object address = ARG_ADDRESS.equals(refused) ? null : in.get(ARG_ADDRESS);
        Object scope = ARG_SCOPE.equals(refused) ? null : in.get(ARG_SCOPE);
        if (address instanceof String text && !text.isBlank()) {
            scope = AddressParser.uri(text).scope();
        }
        if (scope instanceof String named && !named.isBlank()) {
            verbs.requireVisible(caller.subject(), named);
        }
    }

    /**
     * An optional text argument; absent where the call left it out. A value of
     * another JSON type is a form fault, decided before the scope (C1.3).
     */
    private static Optional<String> text(Map<String, Object> in, String name) {
        Object value = in.get(name);
        if (value == null) {
            return Optional.empty();
        }
        if (!(value instanceof CharSequence text)) {
            throw SurfaceException.invalid(name);
        }
        return Optional.of(text.toString());
    }

    /**
     * An optional list argument; absent where the call left it out. A value
     * of another JSON type is a form fault, decided before the scope (C1.3).
     */
    private static Optional<List<?>> list(Map<String, Object> in, String name) {
        Object value = in.get(name);
        if (value == null) {
            return Optional.empty();
        }
        if (!(value instanceof List<?> elements)) {
            throw SurfaceException.invalid(name);
        }
        return Optional.of(elements);
    }

    private static Optional<String> optional(Map<String, Object> in, String name) {
        return Optional.ofNullable(in.get(name)).map(Object::toString);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> arguments(@Nullable Map<String, Object> envelope, String key) {
        Object value = envelope == null ? null : envelope.get(key);
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    private static Optional<String> string(@Nullable Map<String, Object> envelope, String key) {
        return Optional.ofNullable(envelope == null ? null : envelope.get(key)).map(Object::toString);
    }

    // ======================================================================
    // The JSON-RPC envelope
    // ======================================================================

    /**
     * A tool result.
     *
     * <p>Both {@code content} and {@code structuredContent} carry the same answer,
     * because clients read one or the other and a surface that offered only the
     * structured half would be unreadable to half of them. The text is that
     * answer as JSON, written by the mapper that writes {@code structuredContent}
     * — not the payload's {@code toString()}, which no client can parse.
     */
    private ToolResultPayload content(Object payload, boolean isError) {
        return new ToolResultPayload(List.of(TextContentPayload.text(asJson(payload))), payload,
            isError);
    }

    /**
     * The payload as JSON. Every payload is a record this service built,
     * so a failure here is ours and not the caller's: it surfaces as a 500
     * rather than as a text that silently says something else.
     */
    private String asJson(Object payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException unwritable) {
            throw new IllegalStateException("an MCP answer could not be written as JSON",
                unwritable);
        }
    }

    private static Response result(Object id, Object payload) {
        return Response.ok(new RpcResultPayload(JSONRPC, id, payload)).build();
    }

    /** The texts of the protocol's own errors. */
    private static ProtocolMessages protocol() {
        return MessageBundles.get(ProtocolMessages.class);
    }

    /** @param id the request's id; absent where the request carried none to answer under */
    private static Response error(@Nullable Object id, int code, String message,
                                  @Nullable RpcErrorDataPayload data) {
        return Response.ok(new RpcErrorPayload(JSONRPC, id,
            new RpcErrorBodyPayload(code, message, data))).build();
    }
}

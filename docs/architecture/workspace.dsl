# Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.
#
# The model of kumbuka-worklist and its views: the single source of every
# diagram under diagrams/. Neighbours are external elements with the name they
# use for themselves. The elements are explained, with their sources in this
# repository, in README.md beside this file; the relations between the
# components are the imports between the packages.
workspace "kumbuka-worklist" "Architecture of kumbuka-worklist" {

    !identifiers hierarchical

    model {
        person = person "Person" "Keeps, plans and works the items of a scope and models the scope, through a console or a program."
        operator = person "Operator" "Runs the installation: configures and starts the image, opens a scope with the bootstrap script and moves a stock with the cut-over scripts."
        agent = softwareSystem "Assistant or agent" "Reads, files and works items through the tools worklist_<verb>." {
            tags "External"
        }
        issuer = softwareSystem "OIDC issuer" "The tenant realm that issues the bearer tokens the service accepts." {
            tags "External"
        }
        server = softwareSystem "kumbuka-server" "The core management service: scopes, members, settings and the tenancy directory." {
            tags "External"
            views = container "platform views" "platform.scope_access and platform.tag_access, published in the database the service shares." "PostgreSQL views" {
                tags "Database" "External"
            }
        }

        worklist = softwareSystem "kumbuka-worklist" "The governed, auditable inventory of what a scope intends to do: items with a lifecycle, planning and a trail that is never rewritten." {
            app = container "kumbuka-worklist" "Serves the 23 verbs on REST and MCP and the administration surface on REST, checks them and writes their acts." "Java 21, Quarkus 3.33, container image" {
                properties {
                    "modules" "worklist"
                }

                rest = component "adapter.rest" "REST resources under /api: the verbs, the administration surface, the declaration and whoami, the request id, the surface header and the mapping of refusals to HTTP." "JAX-RS"
                mcp = component "adapter.mcp" "The MCP endpoint POST /mcp, JSON-RPC 2.0, hand-written, and the tool list." "JAX-RS"
                payload = component "adapter.payload" "Records of every answer and refusal body and of the JSON-RPC envelope." "Jackson"
                surface = component "surface" "VerbSurface and AdministrationSurface, the entries of both adapters; the declaration, the doors with their permissions, refusals and texts." "Java"
                domain = component "domain" "The services of items, planning, vocabulary, item types and control fields, the entities and the replaceable parts." "Java, JPA entities"
                repository = component "repository" "The statements of the services against the store and the reads of the platform views." "JPA, native SQL"
                platform = component "platform" "The scope directory, the system roles and the facts of a call." "Java"
                tenancy = component "tenancy" "Binds the configured tenant to every transaction and every migration with a statement of its own (set_config), and refuses a start without one." "Hibernate, CDI, native SQL"
            }
            store = container "worklist schema" "The store line V1 to V9: 32 tables, row-level security forced on each." "PostgreSQL 16 schema" {
                tags "Database" "External"
            }
        }

        person -> worklist.app.rest "Keeps items and models a scope" "REST, JSON over HTTPS"
        agent -> worklist.app.mcp "Calls the tools worklist_<verb>" "MCP, JSON-RPC 2.0 over HTTPS"
        agent -> worklist.app.rest "Calls the verbs, header Kumbuka-Surface: assistant" "REST, JSON over HTTPS"
        operator -> worklist.store "Opens scopes and runs the cut-over" "psql"

        worklist.app.rest -> worklist.app.surface "Calls"
        worklist.app.rest -> worklist.app.payload "Answers with"
        worklist.app.mcp -> worklist.app.surface "Calls"
        worklist.app.mcp -> worklist.app.payload "Answers with"
        worklist.app.payload -> worklist.app.surface "Reads the declaration and refusals from"
        worklist.app.payload -> worklist.app.domain "Uses the exception type of"
        worklist.app.rest -> worklist.app.domain "Uses the query, selector and exception types of"
        worklist.app.mcp -> worklist.app.domain "Uses the query, selector and exception types of"
        worklist.app.surface -> worklist.app.domain "Calls the services of"
        worklist.app.surface -> worklist.app.platform "Resolves the scope through"
        worklist.app.platform -> worklist.app.repository "Reads the scope view through"
        worklist.app.platform -> worklist.app.domain "Uses the permission and exception types of"
        worklist.app.domain -> worklist.app.repository "Reads and writes through"
        worklist.app.repository -> worklist.app.domain "Maps the entities of"
        worklist.app.rest -> worklist.app.tenancy "Is marked tenant-bound by, reads the tenant from"
        worklist.app.mcp -> worklist.app.tenancy "Is marked tenant-bound by"
        worklist.app.surface -> worklist.app.tenancy "Is marked tenant-bound by"
        worklist.app.platform -> worklist.app.tenancy "Is marked tenant-bound by, reads the tenant from"
        worklist.app.domain -> worklist.app.tenancy "Is bound to the tenant by"
        worklist.app.repository -> worklist.app.tenancy "Is bound to the tenant by"

        worklist.app.repository -> worklist.store "Reads and writes as role kumbuka_worklist" "JDBC"
        worklist.app.repository -> server.views "Reads, SELECT only" "JDBC"
        worklist.app.tenancy -> worklist.store "Sets app.tenant_id per transaction and migration" "JDBC"
        worklist.app -> issuer "Validates bearer tokens against" "OIDC over HTTPS"
    }

    views {
        systemContext worklist "context" {
            include *
            autoLayout lr
        }
        container worklist "container" {
            include *
            autoLayout lr
        }
        component worklist.app "components" {
            include *
            autoLayout lr
        }
        # Colours and strokes come from kumbuka-c4.puml at render time. The one
        # style here is the shape of a store: without it the C4-PlantUML export
        # writes a store as a plain container, and the theme's store styles
        # (container_db, system_db) never apply.
        styles {
            element "Database" {
                shape cylinder
            }
        }
    }
}

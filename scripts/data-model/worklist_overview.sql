-- Read-only overview of the open Worklist items of the scope kumbuka.
-- One row per item whose status is not closed (done and dropped are hidden).
-- Internal keys and UUIDs are resolved to the public address and to names.
-- The item description is deliberately not selected.

CREATE SCHEMA IF NOT EXISTS reporting;

CREATE OR REPLACE VIEW reporting.worklist_overview AS
WITH params AS (
    SELECT 'a7b072e4-89dd-473e-acc0-91a98a8bae7a'::uuid AS tenant_id,
           '0845a29c-9b55-4405-a445-7849416731b8'::uuid AS scope_id,
           'worklist://kumbuka/'::text                  AS address_prefix
)
SELECT p.address_prefix || 'item/' || it.number                    AS address,
       it.number,
       it.title,
       st.name                                                     AS status,
       st.rank                                                     AS status_rank,
       it.phase,
       ws.token                                                    AS workstream,
       it.milestone_number                                         AS milestone_no,
       ms.title                                                    AS milestone,
       ms.status                                                   AS milestone_status,
       it.attributes ->> 'type'                                    AS type,
       NULLIF(it.priority, 'unassigned')                           AS priority,
       NULLIF(it.severity, 'unassigned')                           AS severity,
       CASE WHEN it.parent_number IS NOT NULL
            THEN p.address_prefix || 'item/' || it.parent_number
       END                                                         AS parent,
       (SELECT string_agg(r.target, ', ' ORDER BY r.ordinal)
          FROM worklist.item_reference r
         WHERE r.tenant_id = it.tenant_id
           AND r.scope_id = it.scope_id
           AND r.item_number = it.number
           AND r.label = 'bracket'
           AND r.status = 'asserted'
           AND r.ended_at IS NULL)                                 AS brackets,
       (SELECT count(*)
          FROM worklist.item ch
          JOIN worklist.item_status cs
            ON cs.tenant_id = ch.tenant_id
           AND cs.pk = ch.status_pk
         WHERE ch.tenant_id = it.tenant_id
           AND ch.scope_id = it.scope_id
           AND ch.parent_number = it.number
           AND NOT cs.closed)                                      AS open_children,
       it.creator,
       it.created_at,
       it.changed_at
  FROM worklist.item it
  JOIN params p
    ON p.tenant_id = it.tenant_id
   AND p.scope_id = it.scope_id
  JOIN worklist.item_status st
    ON st.tenant_id = it.tenant_id
   AND st.pk = it.status_pk
  JOIN worklist.workstream ws
    ON ws.tenant_id = it.tenant_id
   AND ws.scope_id = it.scope_id
   AND ws.number = it.workstream_number
  LEFT JOIN worklist.milestone ms
    ON ms.tenant_id = it.tenant_id
   AND ms.scope_id = it.scope_id
   AND ms.number = it.milestone_number
 WHERE NOT st.closed;

COMMENT ON VIEW reporting.worklist_overview IS
    'Open items of the scope kumbuka by public address, with workstream and milestone by name, without the item description.';

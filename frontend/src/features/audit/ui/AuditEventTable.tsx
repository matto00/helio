// Read-only audit history table (HEL-488). Presentational only — no
// mutation affordance anywhere in this component (spec requirement). Built
// on the shared list-table shell (`SortableTable`, DESIGN.md HEL-1022) as a
// CONTROLLED table (HEL-2047): it shows ONE server page of events, and the
// SERVER sorts them across all pages. `sortState` is the requested sort, a
// header click calls `onSort`, and the rows render in exactly the order given
// (no `useSortedRows`). The server orders Action and Actor by the label shown
// here (`actionLabel`, `actorLabel`), Source by the raw source value, Resource
// by type then id (design.md D2), so a sorted column always reads as sorted.

import { actionLabel } from "./actionLabels";
import { actorLabel } from "./actorLabel";
import { SortableTable, type SortableTableColumn } from "../../../shared/ui/SortableTable";
import { useScrollEdges } from "../../../shared/ui/useScrollEdges";
import type { AuditEvent } from "../types/auditEvent";
import type { AuditSort, AuditSortKey } from "../types/auditSort";
import "./AuditEventTable.css";

interface AuditEventTableProps {
  events: AuditEvent[];
  /** The sort the shown rows were requested with; drives each header's aria-sort and arrow. */
  sortState: AuditSort;
  /** A header was clicked; the owner re-fetches page 1 sorted by the server. */
  onSort: (key: AuditSortKey) => void;
}

function formatTimestamp(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString();
}

// An id on its own line, one line high: ellipsised when wider than its column, the full value kept as the text
// content (screen readers), `title` (pointer) and a tab stop that un-clips it on focus (keyboard). Widths come from
// the stylesheet alone (HEL-2075), never from this text.
function IdText({ id, className }: { id: string; className: string }) {
  return (
    <span
      className={className}
      title={id}
      tabIndex={0}
      // HEL-2125: Chromium's own focus scroll leaves a partly visible target where it is, and an `overflow: auto`
      // scroll box clips the ring that sits outside the id's box, so the id scrolls itself fully into view (with its
      // `scroll-margin`, see the stylesheet). `nearest` moves nothing for an id that is already wholly visible.
      onFocus={(event) =>
        event.currentTarget.scrollIntoView?.({ block: "nearest", inline: "nearest" })
      }
    >
      {id}
    </span>
  );
}

function th(modifier: string): string {
  return `audit-event-table__th audit-event-table__th--${modifier}`;
}

const HEADER_COLUMNS: readonly SortableTableColumn<AuditSortKey>[] = [
  { key: "action", header: "Action", className: th("action") },
  { key: "resource", header: "Resource", className: th("resource") },
  { key: "actor", header: "Actor", className: th("actor") },
  { key: "source", header: "Source", className: th("source") },
  { key: "createdAt", header: "When", className: th("when") },
];

export function AuditEventTable({ events, sortState, onSort }: AuditEventTableProps) {
  // The table scrolls inside a bounded box (both axes) under a sticky header, so a long page of events never pushes
  // the rest of Settings down. A keyboard user can Tab into it and scroll with the arrow keys, but only while there
  // is something to scroll (an always-on tab stop on a box that fits would be an inert trap, HEL-1022 finding 5).
  const { ref: scrollRef, edges } = useScrollEdges<HTMLDivElement>();
  const scrollable = edges.overflowing || edges.overflowingY;

  return (
    <div
      ref={scrollRef}
      className="audit-event-table__scroll"
      {...(scrollable ? { role: "region", tabIndex: 0, "aria-label": "Audit events" } : {})}
    >
      <SortableTable
        tableClassName="audit-event-table"
        columns={HEADER_COLUMNS}
        sortState={sortState}
        onSort={onSort}
      >
        <tbody>
          {events.map((event) => (
            <tr key={event.id} className="audit-event-table__row">
              <td className="audit-event-table__td">{actionLabel(event.action)}</td>
              <td className="audit-event-table__td">
                {event.resourceType}
                {event.resourceId && (
                  <IdText id={event.resourceId} className="audit-event-table__id" />
                )}
              </td>
              <td className="audit-event-table__td">
                {actorLabel(event.source)}
                {event.actorTokenId && (
                  <IdText id={event.actorTokenId} className="audit-event-table__id" />
                )}
              </td>
              <td className="audit-event-table__td">{event.source}</td>
              <td className="audit-event-table__td audit-event-table__td--when">
                {formatTimestamp(event.createdAt)}
              </td>
            </tr>
          ))}
        </tbody>
      </SortableTable>
    </div>
  );
}

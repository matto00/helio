// Settings-page "Audit history" section (HEL-488) — read-only, no mutation
// controls anywhere. Owns its own fetch/loading/error state (F-047
// per-section-gate pattern, mirrors `MfaSecuritySection`), fetched on mount.
//
// Paged server-side: `GET /api/audit-events` takes `offset`/`limit` and
// returns `total`, so the table shows one page of AUDIT_PAGE_SIZE events
// (newest first) and Prev/Next step through the rest. The pager only appears
// when there is more than one page.

import { useEffect, useRef } from "react";
import { RotateCcwClock } from "lucide-react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { EmptyState } from "../../../shared/ui/index";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { fetchAuditEvents } from "../state/auditEventsSlice";
import { AuditEventTable } from "./AuditEventTable";
import type { AuditSort, AuditSortKey } from "../types/auditSort";
import "./AuditHistorySection.css";

const AUDIT_PAGE_SIZE = 50;

export function AuditHistorySection() {
  const dispatch = useAppDispatch();
  const { items, total, offset, sort, requested, status, error } = useAppSelector(
    (state) => state.auditEvents,
  );

  // The header follows the REQUESTED sort from the moment of a click, while the old rows stay on screen (busy) until the
  // sorted page arrives (design.md D7 (iii)).
  const shownSort = requested?.sort ?? sort;

  // The sort lives in Redux and survives leaving Settings: a mount asks for page 1 under it, so the header arrow and
  // the rows agree on return (D7 (i)). Read once, at mount.
  const mountSort = useRef(shownSort);
  useEffect(() => {
    void dispatch(fetchAuditEvents({ offset: 0, limit: AUDIT_PAGE_SIZE, sort: mountSort.current }));
  }, [dispatch]);

  const loading = status === "idle" || status === "loading";
  const hasPage = items.length > 0;

  function request(nextOffset: number, nextSort: AuditSort) {
    void dispatch(fetchAuditEvents({ offset: nextOffset, limit: AUDIT_PAGE_SIZE, sort: nextSort }));
  }

  function goTo(nextOffset: number) {
    request(nextOffset, shownSort);
  }

  // A new column starts ascending, the same column flips (the `useSortedRows` toggle rule); the server sorts across all
  // pages, so the first page is re-fetched.
  function onSort(key: AuditSortKey) {
    const direction = shownSort.key === key && shownSort.direction === "asc" ? "desc" : "asc";
    request(0, { key, direction });
  }

  // First load: nothing to keep on screen yet. A page change keeps the current
  // rows visible (marked busy) until the next page arrives.
  if (loading && !hasPage) {
    return <PageStatus status="loading" size="section" loadingLabel="Loading audit history" />;
  }

  if (status === "failed") {
    return (
      <PageStatus
        status="failed"
        size="section"
        message={error ?? "Failed to load audit history."}
        onRetry={() => (requested ? request(requested.offset, requested.sort) : goTo(offset))}
      />
    );
  }

  if (!hasPage) {
    return (
      <EmptyState
        variant="main"
        icon={<RotateCcwClock />}
        title="No audit events yet"
        description="Actions you and your tokens take will show up here."
      />
    );
  }

  const first = offset + 1;
  const last = offset + items.length;
  const hasPrev = offset > 0;
  const hasNext = last < total;
  const pageCount = Math.max(1, Math.ceil(total / AUDIT_PAGE_SIZE));
  const page = Math.floor(offset / AUDIT_PAGE_SIZE) + 1;

  return (
    <div className="audit-history-section" aria-busy={loading}>
      <AuditEventTable events={items} sortState={shownSort} onSort={onSort} />
      <div className="audit-history-section__footer">
        <p className="audit-history-section__range" aria-live="polite">
          {first}–{last} of {total} {total === 1 ? "event" : "events"}
        </p>
        {pageCount > 1 && (
          <nav className="audit-history-section__pager" aria-label="Audit history pages">
            <button
              type="button"
              className="audit-history-section__page-btn"
              onClick={() => goTo(Math.max(0, offset - AUDIT_PAGE_SIZE))}
              disabled={!hasPrev || loading}
            >
              Previous
            </button>
            <span className="audit-history-section__page">
              Page {page} of {pageCount}
            </span>
            <button
              type="button"
              className="audit-history-section__page-btn"
              onClick={() => goTo(offset + AUDIT_PAGE_SIZE)}
              disabled={!hasNext || loading}
            >
              Next
            </button>
          </nav>
        )}
      </div>
    </div>
  );
}

// Settings-page "Audit history" section (HEL-488) — read-only, no mutation
// controls anywhere. Owns its own fetch/loading/error state (F-047
// per-section-gate pattern, mirrors `MfaSecuritySection`), fetched on mount.
//
// Paged server-side: `GET /api/audit-events` takes `offset`/`limit` and
// returns `total`, so the table shows one page of AUDIT_PAGE_SIZE events
// (newest first) and Prev/Next step through the rest. The pager only appears
// when there is more than one page.

import { useEffect } from "react";
import { RotateCcwClock } from "lucide-react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { EmptyState } from "../../../shared/ui/index";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { fetchAuditEvents } from "../state/auditEventsSlice";
import { AuditEventTable } from "./AuditEventTable";
import "./AuditHistorySection.css";

const AUDIT_PAGE_SIZE = 50;

export function AuditHistorySection() {
  const dispatch = useAppDispatch();
  const { items, total, offset, status, error } = useAppSelector((state) => state.auditEvents);

  useEffect(() => {
    void dispatch(fetchAuditEvents({ offset: 0, limit: AUDIT_PAGE_SIZE }));
  }, [dispatch]);

  const loading = status === "idle" || status === "loading";
  const hasPage = items.length > 0;

  function goTo(nextOffset: number) {
    void dispatch(fetchAuditEvents({ offset: nextOffset, limit: AUDIT_PAGE_SIZE }));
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
        onRetry={() => goTo(offset)}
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
      <AuditEventTable events={items} morePages={total > items.length} />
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

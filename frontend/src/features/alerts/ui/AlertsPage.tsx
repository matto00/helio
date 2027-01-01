import { Bell } from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageContentSkeleton } from "../../../shared/ui/PageContentSkeleton";
import { PageHeader } from "../../../shared/ui/PageHeader";
import { PageShell } from "../../../shared/ui/PageShell";
import { useToast } from "../../toasts/hooks/useToast";
import {
  dismiss,
  loadAlerts,
  loadOlderAlerts,
  markAllRead,
  markRead,
} from "../state/alertInboxSlice";
import type { AlertInboxItem } from "../types/alert";
import { AlertRow } from "./AlertRow";
import "./AlertsPage.css";

/** HEL-517: `/alerts`, the signed-in user's alert inbox, newest first. */
export function AlertsPage() {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const { items, status, nextCursor, loadingOlder, unread, revision } = useAppSelector(
    (state) => state.alertInbox,
  );
  const region = useRef<HTMLElement>(null);
  /** Set when an answer removes the button just pressed: the row whose Dismiss takes the focus ("" for the region). A
   *  new object each time, so nothing is left waiting for a later, unrelated change. */
  const [refocus, setRefocus] = useState<{ rowId: string } | null>(null);

  // On opening, and again when the background check sees a count this page did not cause, or claims a new alert.
  useEffect(() => {
    void dispatch(loadAlerts());
  }, [dispatch, revision]);

  /** The Dismiss control of that row, else the page's region. */
  function focusRow(rowId: string) {
    const button = Array.from(
      region.current?.querySelectorAll<HTMLButtonElement>("[data-alert-dismiss]") ?? [],
    ).find((candidate) => candidate.dataset.alertDismiss === rowId);
    (button ?? region.current)?.focus();
  }

  // Runs after the render that removed the button. Focus the user has since put elsewhere stays there.
  useLayoutEffect(() => {
    if (refocus !== null && document.activeElement === document.body) focusRow(refocus.rowId);
  }, [refocus]);

  function failed(message: string) {
    pushToast({ variant: "error", message });
  }

  async function handleRead(item: AlertInboxItem) {
    const result = await dispatch(markRead(item.eventId));
    if (markRead.rejected.match(result)) failed("Failed to mark the alert as read.");
  }

  async function handleDismiss(item: AlertInboxItem) {
    const at = items.findIndex((other) => other.eventId === item.eventId);
    // Moved before the row goes: the neighbour stays on the page.
    focusRow((items[at + 1] ?? items[at - 1])?.eventId ?? "");
    const result = await dispatch(dismiss(item));
    if (dismiss.rejected.match(result)) failed("Failed to dismiss the alert.");
  }

  async function handleReadAll() {
    const newest = items[0];
    if (newest === undefined) return;
    const ids = items.filter((item) => !item.read).map((item) => item.eventId);
    const result = await dispatch(markAllRead({ upTo: newest.deliveredAt, ids }));
    if (markAllRead.rejected.match(result)) failed("Failed to mark alerts as read.");
    // Nothing unread is left, so the button just pressed goes.
    else if (result.payload?.unread === 0) setRefocus({ rowId: "" });
  }

  async function handleOlder() {
    const shown = items.length;
    const result = await dispatch(loadOlderAlerts());
    if (loadOlderAlerts.rejected.match(result)) {
      // `condition` is a second press while loading: skipped, not failed.
      if (!result.meta.condition) failed("Failed to load older alerts.");
    } else if (result.payload && result.payload.nextCursor === undefined) {
      setRefocus({ rowId: result.payload.items[0]?.eventId ?? items[shown - 1]?.eventId ?? "" });
    }
  }

  const empty = items.length === 0;

  return (
    <PageShell className="alerts-page">
      <PageHeader title="Alerts" />
      <section className="alerts-page__region" aria-label="Alerts" tabIndex={-1} ref={region}>
        <InlineError
          error={status === "failed" ? "Failed to load alerts." : null}
          variant="banner"
          onRetry={() => void dispatch(loadAlerts())}
        />
        {empty && (status === "idle" || status === "loading") && <PageContentSkeleton />}
        {empty && status === "succeeded" && (
          <EmptyState
            icon={<Bell />}
            title="No alerts"
            description="When an alert fires, it appears here."
          />
        )}
        {!empty && unread > 0 && (
          <div className="alerts-page__toolbar">
            <button
              type="button"
              className="alerts-page__button"
              onClick={() => void handleReadAll()}
            >
              Mark all as read
            </button>
          </div>
        )}
        {!empty && (
          <ul className="alerts-page__list">
            {items.map((item) => (
              <AlertRow
                key={item.eventId}
                item={item}
                onRead={(row) => void handleRead(row)}
                onDismiss={(row) => void handleDismiss(row)}
              />
            ))}
          </ul>
        )}
        {nextCursor !== null && !empty && (
          <div className="alerts-page__more">
            <button
              type="button"
              className="alerts-page__button"
              aria-disabled={loadingOlder}
              onClick={() => void handleOlder()}
            >
              {loadingOlder ? "Loading…" : "Show older"}
            </button>
          </div>
        )}
      </section>
    </PageShell>
  );
}

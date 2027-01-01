import { useEffect, useRef } from "react";
import { useNavigate } from "react-router-dom";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { onRunFinished } from "../../../services/runFinished";
import { alertsPath } from "../../../shared/chrome/navDestinations";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { registerSessionReset } from "../../../shared/session/sessionReset";
import type { ToastVariant } from "../../toasts/state/toastsSlice";
import { pushToast } from "../../toasts/state/toastsSlice";
import { announceAlerts, fetchAlertStatus } from "../services/alertsService";
import { alertsClaimed, unreadReported } from "../state/alertInboxSlice";
import { readLastAlertStatus, writeLastAlertStatus } from "../state/lastAlertStatus";
import type { AlertClaim, AlertSeverity } from "../types/alert";

export const ALERT_POLL_MS = 30_000;
/** At most one extra read in this long, per cause (a run ending; the tab becoming visible). */
export const ALERT_EXTRA_READ_GAP_MS = 15_000;
export const ALERT_NUDGE_MS = 1_000;
const RELOAD_LOOK_BACK_MS = 60_000;
const ALERT_TOAST_MS = 10_000;

const TOAST_VARIANTS: Record<AlertSeverity, ToastVariant> = {
  info: "info",
  warning: "warning",
  critical: "error",
};

// HEL-517 D6: the time this document asks "what is new" from. In memory only.
let documentSince: string | null = null;
// A reloaded document looks one minute back once; a sign-in (every sign-out or new session) does not.
let reloadAllowed = true;

function forgetSession(): void {
  documentSince = null;
  reloadAllowed = false;
}

registerSessionReset("alertInboxMonitor", {
  covers: [
    "features/alerts/hooks/useAlertInboxMonitor.ts#documentSince",
    "features/alerts/hooks/useAlertInboxMonitor.ts#reloadAllowed",
  ],
  reset: forgetSession,
});

/** Test seam: a new document. */
export function resetAlertInboxDocumentForTests(): void {
  documentSince = null;
  reloadAllowed = true;
}

function navigationEntry(): PerformanceNavigationTiming | undefined {
  const [entry] = performance.getEntriesByType?.("navigation") ?? [];
  return entry as PerformanceNavigationTiming | undefined;
}

/** Whether this document was loaded on the inbox, wherever it has moved since. */
function loadedOnAlerts(): boolean {
  const url = navigationEntry()?.name;
  return url !== undefined && new URL(url, window.location.origin).pathname === alertsPath;
}

/** Sets `documentSince` from the document's first known read. True when it looks back past that read. */
function startSince(asOf: string): boolean {
  const lookBack = reloadAllowed && navigationEntry()?.type === "reload";
  reloadAllowed = false;
  documentSince = lookBack ? new Date(Date.parse(asOf) - RELOAD_LOOK_BACK_MS).toISOString() : asOf;
  return lookBack;
}

function toastMessage(claim: AlertClaim): string {
  return claim.count === 1 ? `Alert: ${claim.ruleName ?? "unnamed"}` : `${claim.count} new alerts`;
}

const isHidden = () => document.visibilityState === "hidden";

/**
 * Keeps the unread count current and shows one message for newly fired alerts (HEL-517 D6, D7). A visible tab reads the
 * status every 30 s, when it becomes visible, and shortly after an open run stream reports a finished run. A hidden tab
 * sends nothing. A failed read keeps the last count and waits for the next one. A page opened less than 30 s after a
 * read shows that read's count and waits out the rest of the 30 s (HEL-2348).
 */
export function useAlertInboxMonitor(): void {
  const dispatch = useAppDispatch();
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const navigate = useNavigate();
  const navigateRef = useRef(navigate);
  useEffect(() => {
    navigateRef.current = navigate;
  });

  useEffect(() => {
    let stopped = false;
    let reading = false;
    let readAgain = false;
    let nudge: ReturnType<typeof setTimeout> | undefined;
    let nudgedAt = Number.NEGATIVE_INFINITY;
    let shownAt = Number.NEGATIVE_INFINITY;

    async function announce(since: string, epoch: number) {
      const claim = await announceAlerts(since);
      if (stopped || epoch !== getSessionEpoch() || !(claim?.count > 0)) return;
      dispatch(alertsClaimed());
      dispatch(
        pushToast({
          variant: TOAST_VARIANTS[claim.severity ?? "info"],
          message: toastMessage(claim),
          duration: ALERT_TOAST_MS,
          action: { label: "View", onClick: () => void navigateRef.current("/alerts") },
        }),
      );
    }

    async function read() {
      if (stopped || isHidden()) return;
      if (reading) {
        readAgain = true;
        return;
      }
      reading = true;
      const epoch = getSessionEpoch();
      try {
        const since = documentSince;
        const status = await fetchAlertStatus(since);
        if (stopped || epoch !== getSessionEpoch() || typeof status?.unread !== "number") return;
        dispatch(unreadReported(status.unread));
        if (userId !== null && typeof status.asOf === "string") {
          const { unread, asOf } = status;
          writeLastAlertStatus({ userId, unread, asOf, readAt: Date.now() });
        }
        if (since !== null) {
          if (status.unannounced > 0) await announce(since, epoch);
        } else if (typeof status.asOf === "string") {
          readAgain = startSince(status.asOf) || readAgain;
        }
      } catch {
        // Keep the last count; the next tick tries again. A 401 is handled by the shared interceptor.
      } finally {
        reading = false;
        if (readAgain) {
          readAgain = false;
          void read();
        }
      }
    }

    function onRunEnd() {
      if (nudge !== undefined) return;
      const wait = Math.max(ALERT_NUDGE_MS, nudgedAt + ALERT_EXTRA_READ_GAP_MS - Date.now());
      nudge = setTimeout(() => {
        nudge = undefined;
        nudgedAt = Date.now();
        void read();
      }, wait);
    }

    function onVisibility() {
      if (isHidden() || Date.now() - shownAt < ALERT_EXTRA_READ_GAP_MS) return;
      shownAt = Date.now();
      void read();
    }

    // A hidden tab and a document loaded on the inbox read at once. The wait comes from the kept entry alone, so a
    // second start in the same document (StrictMode, a remount of the shell) waits too.
    const kept =
      userId !== null && !isHidden() && !loadedOnAlerts()
        ? readLastAlertStatus(userId, ALERT_POLL_MS)
        : null;
    if (kept !== null) {
      dispatch(unreadReported(kept.unread));
      if (documentSince === null) startSince(kept.asOf);
    }
    // The first read is a timer even with nothing to wait for, so StrictMode's cleanup cancels it.
    let poll: ReturnType<typeof setInterval> | undefined;
    const first = setTimeout(
      () => {
        poll = setInterval(() => void read(), ALERT_POLL_MS);
        void read();
      },
      kept === null ? 0 : kept.readAt + ALERT_POLL_MS - Date.now(),
    );
    const stopListening = onRunFinished(onRunEnd);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      stopped = true;
      clearTimeout(first);
      clearInterval(poll);
      clearTimeout(nudge);
      stopListening();
      document.removeEventListener("visibilitychange", onVisibility);
    };
  }, [dispatch, userId]);
}

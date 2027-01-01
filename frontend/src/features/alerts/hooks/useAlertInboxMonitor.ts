import { useEffect, useRef } from "react";
import { useNavigate } from "react-router-dom";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { onRunFinished } from "../../../services/runFinished";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { registerSessionReset } from "../../../shared/session/sessionReset";
import type { ToastVariant } from "../../toasts/state/toastsSlice";
import { pushToast } from "../../toasts/state/toastsSlice";
import { announceAlerts, fetchAlertStatus } from "../services/alertsService";
import { alertsClaimed, unreadReported } from "../state/alertInboxSlice";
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

function openedByReload(): boolean {
  const [entry] = performance.getEntriesByType?.("navigation") ?? [];
  return (entry as PerformanceNavigationTiming | undefined)?.type === "reload";
}

function toastMessage(claim: AlertClaim): string {
  return claim.count === 1 ? `Alert: ${claim.ruleName ?? "unnamed"}` : `${claim.count} new alerts`;
}

const isHidden = () => document.visibilityState === "hidden";

/**
 * Keeps the unread count current and shows one message for newly fired alerts (HEL-517 D6, D7). A visible tab reads the
 * status every 30 s, when it becomes visible, and shortly after an open run stream reports a finished run. A hidden tab
 * sends nothing. A failed read keeps the last count and waits for the next one.
 */
export function useAlertInboxMonitor(): void {
  const dispatch = useAppDispatch();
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
        if (since !== null) {
          if (status.unannounced > 0) await announce(since, epoch);
        } else if (typeof status.asOf === "string") {
          const lookBack = reloadAllowed && openedByReload();
          reloadAllowed = false;
          documentSince = lookBack
            ? new Date(Date.parse(status.asOf) - RELOAD_LOOK_BACK_MS).toISOString()
            : status.asOf;
          readAgain = readAgain || lookBack;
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

    void read();
    const poll = setInterval(() => void read(), ALERT_POLL_MS);
    const stopListening = onRunFinished(onRunEnd);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      stopped = true;
      clearInterval(poll);
      clearTimeout(nudge);
      stopListening();
      document.removeEventListener("visibilitychange", onVisibility);
    };
  }, [dispatch]);
}

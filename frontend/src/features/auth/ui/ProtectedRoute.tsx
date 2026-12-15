import { useEffect, useRef, useState } from "react";
import { Navigate, Outlet, useLocation } from "react-router-dom";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { Spinner } from "../../../shared/ui/Spinner";
import { rehydrateAuth } from "../state/authSlice";

/** HEL-1577 D2: how long an unresolved session check runs before the spinner is joined by an explanation. */
export const SLOW_CHECK_NOTICE_MS = 4000;

/** True once `active` has been true for `SLOW_CHECK_NOTICE_MS`; false again as soon as it stops. */
function useDelayedFlag(active: boolean): boolean {
  const [elapsed, setElapsed] = useState(false);
  useEffect(() => {
    if (!active) return undefined;
    const timer = setTimeout(() => setElapsed(true), SLOW_CHECK_NOTICE_MS);
    return () => {
      clearTimeout(timer);
      setElapsed(false);
    };
  }, [active]);
  return active && elapsed;
}

export function ProtectedRoute() {
  const status = useAppSelector((state) => state.auth.status);
  const dispatch = useAppDispatch();
  const location = useLocation();
  // The Retry button's own check: while it runs `status` is `loading`, but the error state stays on screen (D2).
  const [retrying, setRetrying] = useState(false);
  const retryingRef = useRef(false);
  const checking = status === "idle" || status === "loading";
  const slow = useDelayedFlag(checking && !retrying);

  function retry() {
    if (retryingRef.current) return;
    retryingRef.current = true;
    setRetrying(true);
    void dispatch(rehydrateAuth()).finally(() => {
      retryingRef.current = false;
      setRetrying(false);
    });
  }

  // `retrying && checking`: once the check settles on a 401 the error state must not show for even a frame.
  if (status === "unavailable" || (retrying && checking)) {
    return (
      <div className="auth-unavailable">
        <PageStatus
          status="failed"
          title="Can't reach Helio"
          message="We couldn't check your session. This is usually temporary. Check your connection and try again."
          onRetry={retry}
          retrying={retrying}
        />
      </div>
    );
  }

  if (checking) {
    return (
      <div className="auth-loading" aria-label="Loading">
        <Spinner size="2xl" />
        <p className="auth-loading__notice" role="status" aria-live="polite">
          {slow ? "Still checking your session…" : ""}
        </p>
      </div>
    );
  }

  if (status === "unauthenticated") {
    // F-081: carries the deep link the visitor was on so LoginPage can send
    // them back to it after a successful sign-in, instead of always landing
    // on the dashboards home.
    return <Navigate to="/login" state={{ from: location }} replace />;
  }

  return <Outlet />;
}

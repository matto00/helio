import { useCallback, useEffect, useRef, useState } from "react";

import { API_BASE_URL } from "../../../config/env";
import { startGoogleSignIn } from "../services/authService";
import { navigateTo } from "../utils/navigateTo";
import { rememberReturnTo } from "../utils/postLoginReturnTo";

/** The legacy top-level kickoff: today's flow, and what a failed start falls back to. */
const LEGACY_KICKOFF = `${API_BASE_URL}/api/auth/google`;

/**
 * HEL-1857: the Google button's behavior, shared by `LoginPage` and `RegisterPage`.
 *
 * The flow starts with a credentialed request (`POST /api/auth/google/start`), so the server's binding cookie is created
 * in the SPA's context, then navigates to the consent URL it returns. Any failure of that request (an older backend
 * answers 401 for the unknown path, a 5xx, a network error, a malformed body) falls back to the legacy top-level redirect,
 * which is never weaker than before; a failed start therefore shows no new error. The button is pending from the click (no
 * second request) and is not reset on failure because every path navigates away; a page restored from the back-forward
 * cache (`pageshow` with `persisted`) clears it.
 */
export function useGoogleSignIn(returnPath: string | null): {
  pending: boolean;
  start: () => void;
} {
  const [pending, setPending] = useState(false);
  const inFlight = useRef(false);

  useEffect(() => {
    function onPageShow(event: Event) {
      if ((event as PageTransitionEvent).persisted) {
        inFlight.current = false;
        setPending(false);
      }
    }
    window.addEventListener("pageshow", onPageShow);
    return () => window.removeEventListener("pageshow", onPageShow);
  }, []);

  const start = useCallback(() => {
    if (inFlight.current) return;
    inFlight.current = true;
    setPending(true);
    // The OAuth round trip leaves the SPA, so the in-memory `from` cannot survive it: stash it for OAuthCallbackPage (F-081).
    rememberReturnTo(returnPath);
    startGoogleSignIn().then(navigateTo, () => navigateTo(LEGACY_KICKOFF));
  }, [returnPath]);

  return { pending, start };
}

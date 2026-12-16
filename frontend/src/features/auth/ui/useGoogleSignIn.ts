import { isAxiosError } from "axios";
import { useCallback, useEffect, useRef, useState } from "react";

import { apiUrl } from "../../../services/apiUrl";
import { startGoogleSignIn } from "../services/authService";
import { navigateTo } from "../utils/navigateTo";
import { rememberReturnTo } from "../utils/postLoginReturnTo";

/** The legacy top-level kickoff: today's flow, and what a failed start falls back to. */
const LEGACY_KICKOFF = apiUrl("/api/auth/google");

/** The server's message when `failure` is a 429 answer, else null. */
function tooManyRequestsMessage(failure: unknown): string | null {
  if (!isAxiosError(failure) || failure.response?.status !== 429) return null;
  const message: unknown = failure.response.data?.message;
  return typeof message === "string" && message !== ""
    ? message
    : "Too many sign-in attempts from your network. Try again in a few minutes.";
}

/**
 * HEL-1857: the Google button's behavior, shared by `LoginPage` and `RegisterPage`.
 *
 * The flow starts with a credentialed request (`POST /api/auth/google/start`), so the server's binding cookie is created
 * in the SPA's context, then navigates to the consent URL it returns. Any failure of that request (an older backend
 * answers 401 for the unknown path, a 5xx, a network error, a malformed body) falls back to the legacy top-level redirect
 * (except a 429, which shows its message and re-enables the button, HEL-837),
 * which is never weaker than before; a failed start therefore shows no new error. The button is pending from the click (no
 * second request) and is not reset on failure because every path navigates away; a page restored from the back-forward
 * cache (`pageshow` with `persisted`) clears it.
 */
export function useGoogleSignIn(returnPath: string | null): {
  pending: boolean;
  start: () => void;
  error: string | null;
  clearError: () => void;
} {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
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
    setError(null);
    startGoogleSignIn().then(navigateTo, (failure: unknown) => {
      // HEL-837: a 429 means this network spent its sign-in budget; the legacy redirect would spend the same one, so show the
      // wait and re-enable the button. Every other failure keeps the fallback.
      const refusal = tooManyRequestsMessage(failure);
      if (refusal === null) {
        navigateTo(LEGACY_KICKOFF);
        return;
      }
      inFlight.current = false;
      setPending(false);
      setError(refusal);
    });
  }, [returnPath]);

  const clearError = useCallback(() => setError(null), []);

  return { pending, start, error, clearError };
}

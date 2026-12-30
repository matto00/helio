// HEL-2275: the landing the consent callback redirects the browser to, `/connectors?signIn=<status>`. The parameter is removed and a
// fixed text is said for it: no part of the address is ever shown.

import { useEffect, useRef } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { takeKeptName, type KeptName } from "../signInReturnState";

interface SignInNotice {
  tone: "success" | "error";
  message: string;
}

const failed = (message: string): SignInNotice => ({ tone: "error", message });

export const SIGN_IN_TEXT: Record<string, SignInNotice> = {
  signed_in: { tone: "success", message: "Signed in. The connector can be read now." },
  invalid_state: failed("That sign-in expired or was not recognised. Sign in again."),
  access_denied: failed("Access was declined at the provider, so nothing was saved."),
  client_refused: failed(
    "The token URL refused the client ID or secret. Check them, then sign in again.",
  ),
  exchange_failed: failed("The provider did not complete the sign-in. Try again."),
  storage_unavailable: failed("The sign-in could not be saved. Try again shortly."),
  unavailable: failed("Signing in is unavailable right now. Try again shortly."),
  signed_out: failed("Your Helio session had ended, so nothing was saved. Sign in again."),
};

const UNKNOWN = failed("The sign-in did not finish. Try again.");

/** `onKept` receives the unsaved name the sign-in left with, on the landing only. */
export function useSignInReturn(onKept?: (kept: KeptName) => void): void {
  const location = useLocation();
  const navigate = useNavigate();
  const { push } = useToast();
  // The record names its user, so the landing waits for that one.
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  // Once per landing: StrictMode runs the effect twice.
  const consumed = useRef(false);

  useEffect(() => {
    const params = new URLSearchParams(location.search);
    const status = params.get("signIn");
    if (status === null || userId === null || consumed.current) return;
    consumed.current = true;
    const kept = takeKeptName(userId);
    if (kept !== null) onKept?.(kept);
    params.delete("signIn");
    const rest = params.toString();
    const notice = Object.prototype.hasOwnProperty.call(SIGN_IN_TEXT, status)
      ? SIGN_IN_TEXT[status]
      : UNKNOWN;
    // A failure stays until it is dismissed.
    push({
      variant: notice.tone,
      message: notice.message,
      ...(notice.tone === "error" ? { duration: 0 } : {}),
    });
    navigate({ pathname: location.pathname, search: rest ? `?${rest}` : "" }, { replace: true });
  }, [location.pathname, location.search, userId, onKept, navigate, push]);
}

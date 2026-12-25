// HEL-1716: the page a reset link opens (`/reset-password#token=...`), OUTSIDE `ProtectedRoute` and `PublicOnlyRoute`: the
// person opening the link may be signed out, signed in, or on another device. Like `/verify-email` it sends nothing on
// load (a scanner or preview that fetches the URL must not use the single-use link), captures the fragment token into
// state and replaces the history entry with the bare path, and sets its own `no-referrer` policy (`firebase.json` and the
// dev/preview shell send the same header).
//
// A reset ends every session of the account on the server, so after success the session is re-checked: a browser that
// held one is shown "Sign in", and a different account that is still signed in is offered "Continue to Helio". Reset
// never signs anyone in.

import { isAxiosError } from "axios";
import { type FormEvent, useEffect, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useNoReferrer } from "../../../hosting/useNoReferrer";
import { OrbitMark } from "../../../shared/chrome/OrbitMark";
import { TextField } from "../../../shared/ui/index";
import { getMeRequest } from "../services/authService";
import { clearAuth, setAuth } from "../state/authSlice";
import { confirmPasswordReset } from "./passwordResetService";
import "../ui/auth.css";
import "../emailVerification/VerifyEmailPage.css";

const PAGE_PATH = "/reset-password";
const MAX_PASSWORD_BYTES = 71;

type Phase =
  | { kind: "ready" }
  | { kind: "saving" }
  | { kind: "done" }
  | { kind: "refused"; message: string }
  | { kind: "failed"; message: string }
  | { kind: "weak"; message: string };

function tokenFromHash(hash: string): string {
  return new URLSearchParams(hash.replace(/^#/, "")).get("token") ?? "";
}

function passwordProblem(password: string): string | null {
  if (password.trim() === "") return "Enter a password.";
  if (password.length < 8) return "Password must be at least 8 characters.";
  if (new TextEncoder().encode(password).length > MAX_PASSWORD_BYTES) {
    return `Password must be at most ${MAX_PASSWORD_BYTES} bytes (UTF-8); shorten it.`;
  }
  return null;
}

export function ResetPasswordPage() {
  useNoReferrer();
  const location = useLocation();
  const navigate = useNavigate();
  // Captured in state: the strip below empties the URL, and the submit must keep the token it read.
  const [token, setToken] = useState(() => tokenFromHash(location.hash));
  const incoming = tokenFromHash(location.hash);
  // A link opened in a tab already on this page is a same-document navigation (no remount): adopt the new token.
  if (incoming !== "" && incoming !== token) setToken(incoming);

  useEffect(() => {
    if (incoming !== "") navigate({ pathname: PAGE_PATH }, { replace: true });
  }, [incoming, navigate]);

  // Keyed by token so a different link starts from a clean state.
  return <ResetPasswordCard key={token} token={token} />;
}

function ResetPasswordCard({ token }: { token: string }) {
  const dispatch = useAppDispatch();
  const [password, setPassword] = useState("");
  const [localError, setLocalError] = useState<string | null>(null);
  const [phase, setPhase] = useState<Phase>({ kind: "ready" });
  const [stillSignedIn, setStillSignedIn] = useState(false);

  /** The reset ended this account's sessions; ask the server what this browser's session is now. */
  async function recheckSession(): Promise<boolean> {
    try {
      dispatch(setAuth({ user: await getMeRequest() }));
      return true;
    } catch (err: unknown) {
      if (isAxiosError(err) && err.response?.status === 401) dispatch(clearAuth());
      return false;
    }
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const problem = passwordProblem(password);
    setLocalError(problem);
    if (problem !== null) return;
    setPhase({ kind: "saving" });
    const outcome = await confirmPasswordReset(token, password);
    if (outcome.kind === "reset") {
      setStillSignedIn(await recheckSession());
      setPhase({ kind: "done" });
    } else if (outcome.kind === "failed") {
      setPhase({ kind: "failed", message: outcome.message });
    } else if (outcome.kind === "weakPassword") {
      setPhase({ kind: "weak", message: outcome.message });
    } else {
      setPhase({ kind: "refused", message: outcome.message });
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-card__brand">
          <OrbitMark size={18} />
          <span className="auth-card__brand-name">Helio</span>
        </div>
        <h1 className="auth-card__title">Choose a new password</h1>
        {token === "" && phase.kind === "ready" ? (
          <>
            <p role="alert" className="auth-error">
              This page needs the link from your password reset email. Open that link again, or
              request a new one.
            </p>
            <RequestNewLink />
          </>
        ) : phase.kind === "done" ? (
          <>
            <p className="auth-card__subtitle" role="status">
              Your password has been changed.
            </p>
            <p className="auth-card__subtitle">
              {stillSignedIn
                ? "Every browser signed in to that account was signed out. You are still signed in here with a different account."
                : "Every browser signed in to that account was signed out."}{" "}
              Every access token and connected app was disconnected: set them up again when you need
              them. Incoming webhook tokens were revoked too: create new ones for those sources.
              Share links keep working.
            </p>
            <Link className="auth-submit auth-link-button" to={stillSignedIn ? "/home" : "/login"}>
              {stillSignedIn ? "Continue to Helio" : "Sign in"}
            </Link>
          </>
        ) : phase.kind === "refused" ? (
          <>
            <p role="alert" className="auth-error">
              {phase.message}
            </p>
            <RequestNewLink />
          </>
        ) : (
          <>
            <p className="auth-card__subtitle">
              Pick a password of at least 8 characters. Signing in again is needed afterwards.
            </p>
            <p className="auth-card__subtitle">
              Resetting your password also disconnects every access token and connected app, such as
              an MCP connection, and revokes incoming webhook tokens, so those sources refuse
              deliveries. You will need to set them up again. Share links keep working.
            </p>
            <form onSubmit={(e) => void handleSubmit(e)} noValidate>
              <div className="auth-field">
                <label className="eyebrow" htmlFor="new-password">
                  New password
                </label>
                <TextField
                  id="new-password"
                  type="password"
                  autoComplete="new-password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  required
                  aria-invalid={localError !== null}
                  aria-describedby={localError ? "new-password-error" : undefined}
                />
                {localError && (
                  <span id="new-password-error" role="alert" className="auth-field__error">
                    {localError}
                  </span>
                )}
              </div>
              <button type="submit" className="auth-submit" disabled={phase.kind === "saving"}>
                {phase.kind === "saving"
                  ? "Saving…"
                  : phase.kind === "failed"
                    ? "Try again"
                    : "Set new password"}
              </button>
              {(phase.kind === "failed" || phase.kind === "weak") && (
                <p role="alert" className="auth-error">
                  {phase.message}
                </p>
              )}
            </form>
          </>
        )}
      </div>
    </div>
  );
}

function RequestNewLink() {
  return (
    <p className="auth-footer">
      <Link to="/forgot-password">Request a new link</Link>
    </p>
  );
}

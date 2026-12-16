// HEL-1715: the page a verification link opens (`/verify-email#token=...`), OUTSIDE `ProtectedRoute` like the connector
// completion page: the person opening the link may be signed out or on another device. Nothing is sent until the
// button is pressed (a mail scanner or link preview that fetches the URL must not consume the single-use link).
//
// The token rides the URL FRAGMENT, which no request carries. It is captured into state once and the history entry is
// replaced with the bare path, so it leaves the address bar and the back/forward entry. The page also sets its own
// `referrer` policy to `no-referrer` (firebase.json and the dev/preview shell send the same header), so no navigation
// from this page can leak the address.

import { useEffect, useState } from "react";
import { useStore } from "react-redux";
import { Link, useLocation, useNavigate } from "react-router-dom";

import { OrbitMark } from "../../../shared/chrome/OrbitMark";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import type { RootState } from "../../../store/store";
import { confirmEmailVerification } from "./emailVerificationService";
import { refreshCurrentUser } from "./refreshCurrentUser";
import { LINK_REQUESTED_MESSAGE, useSendVerificationLink } from "./useSendVerificationLink";
import "../ui/auth.css";
import "./VerifyEmailPage.css";

const PAGE_PATH = "/verify-email";

type Phase =
  | { kind: "ready" }
  | { kind: "verifying" }
  | { kind: "verified" }
  | { kind: "refused"; reason: "expired" | "used" | "invalid"; message: string }
  | { kind: "failed"; message: string };

function tokenFromHash(hash: string): string {
  return new URLSearchParams(hash.replace(/^#/, "")).get("token") ?? "";
}

/** Sets `<meta name="referrer" content="no-referrer">` while the page is mounted; restores the previous value after. */
function useNoReferrer(): void {
  useEffect(() => {
    let meta = document.head.querySelector<HTMLMetaElement>('meta[name="referrer"]');
    const created = meta === null;
    const previous = meta?.content ?? null;
    if (meta === null) {
      meta = document.createElement("meta");
      meta.name = "referrer";
      document.head.append(meta);
    }
    meta.content = "no-referrer";
    return () => {
      if (created) meta.remove();
      else if (previous !== null) meta.content = previous;
    };
  }, []);
}

export function VerifyEmailPage() {
  useNoReferrer();
  const location = useLocation();
  const navigate = useNavigate();
  // Captured in state: the strip below empties the URL, and the button must keep the token it read.
  const [token, setToken] = useState(() => tokenFromHash(location.hash));
  const incoming = tokenFromHash(location.hash);
  // A link opened in a tab already on this page is a same-document navigation (no remount): adopt the new token.
  if (incoming !== "" && incoming !== token) setToken(incoming);

  useEffect(() => {
    if (incoming !== "") navigate({ pathname: PAGE_PATH }, { replace: true });
  }, [incoming, navigate]);

  // Keyed by token so a different link starts from a clean state.
  return <VerifyEmailCard key={token} token={token} />;
}

function VerifyEmailCard({ token }: { token: string }) {
  const dispatch = useAppDispatch();
  const store = useStore<RootState>();
  const signedIn = useAppSelector((s) => s.auth.status === "authenticated");
  const [phase, setPhase] = useState<Phase>({ kind: "ready" });

  async function handleVerify() {
    setPhase({ kind: "verifying" });
    const outcome = await confirmEmailVerification(token);
    if (outcome.kind === "verified") {
      setPhase({ kind: "verified" });
      // Read when the confirm answers: the session check may have finished while it was in flight.
      if (store.getState().auth.status === "authenticated") void dispatch(refreshCurrentUser());
    } else if (outcome.kind === "failed") {
      setPhase({ kind: "failed", message: outcome.message });
    } else {
      setPhase({ kind: "refused", reason: outcome.kind, message: outcome.message });
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-card__brand">
          <OrbitMark size={18} />
          <span className="auth-card__brand-name">Helio</span>
        </div>
        <h1 className="auth-card__title">Verify your email</h1>
        {token === "" && phase.kind === "ready" ? (
          <MissingLink signedIn={signedIn} />
        ) : phase.kind === "verified" ? (
          <>
            <p className="auth-card__subtitle" role="status">
              Your email address is verified.
            </p>
            <Link className="auth-submit auth-link-button" to={signedIn ? "/home" : "/login"}>
              {signedIn ? "Continue to Helio" : "Sign in"}
            </Link>
          </>
        ) : phase.kind === "refused" ? (
          <>
            <p role="alert" className="auth-error">
              {phase.message}
            </p>
            <ResendAction signedIn={signedIn} />
          </>
        ) : (
          <>
            <p className="auth-card__subtitle">
              Press the button to confirm this address belongs to you.
            </p>
            {phase.kind === "failed" && (
              <p role="alert" className="auth-error">
                {phase.message}
              </p>
            )}
            <button
              type="button"
              className="auth-submit"
              onClick={() => void handleVerify()}
              disabled={phase.kind === "verifying"}
            >
              {phase.kind === "verifying"
                ? "Verifying…"
                : phase.kind === "failed"
                  ? "Try again"
                  : "Verify my email"}
            </button>
          </>
        )}
      </div>
    </div>
  );
}

function MissingLink({ signedIn }: { signedIn: boolean }) {
  const state = useAppSelector((s) => s.auth.currentUser?.emailVerification);
  if (signedIn && state === "verified") return <AlreadyVerified />;
  return (
    <>
      <p role="alert" className="auth-error">
        This page needs the link from your verification email. Open that link again
        {state === "unavailable" ? "." : ", or request a new one."}
      </p>
      <ResendAction signedIn={signedIn} />
    </>
  );
}

/** A verified account has nothing left to do here: no resend, just the way back into the app. */
function AlreadyVerified() {
  return (
    <>
      <p className="auth-card__subtitle" role="status">
        Your email address is already verified.
      </p>
      <Link className="auth-submit auth-link-button" to="/home">
        Open Helio
      </Link>
    </>
  );
}

/** A new link needs a session (it goes to the signed-in user's own address); signed out, the way there is sign-in.
 *  What a signed-in user is offered follows the account's own state: verified accounts go on to the app, and when the
 *  server cannot send email there is no button, only the honest reason. */
function ResendAction({ signedIn }: { signedIn: boolean }) {
  const { status, send } = useSendVerificationLink();
  const state = useAppSelector((s) => s.auth.currentUser?.emailVerification);
  if (!signedIn) {
    return (
      <p className="auth-footer">
        <Link to="/login">Sign in</Link> to request a new link.
      </p>
    );
  }
  if (state === "verified") return <AlreadyVerified />;
  if (state === "unavailable") {
    return (
      <p className="auth-card__subtitle">
        This server cannot send email right now, so a new link cannot be requested here.
      </p>
    );
  }
  return (
    <>
      <button
        type="button"
        className="auth-submit"
        onClick={send}
        disabled={status.phase === "sending"}
      >
        {status.phase === "sending" ? "Sending…" : "Send a new link"}
      </button>
      {status.phase === "requested" && (
        <p className="auth-card__subtitle" role="status">
          {LINK_REQUESTED_MESSAGE}
        </p>
      )}
      {(status.phase === "refused" || status.phase === "error") && (
        <p role="alert" className="auth-error">
          {status.message}
        </p>
      )}
    </>
  );
}

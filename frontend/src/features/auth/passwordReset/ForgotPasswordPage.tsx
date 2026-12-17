// HEL-1716: asks for a reset link. Outside `PublicOnlyRoute` (usable signed in or out). The confirmation says only that a
// request was made: it never claims an account exists or that mail was delivered, since the server answers every
// well-formed address alike.

import { type FormEvent, useState } from "react";
import { Link } from "react-router-dom";

import { OrbitMark } from "../../../shared/chrome/OrbitMark";
import { TextField } from "../../../shared/ui/index";
import { requestPasswordReset } from "./passwordResetService";
import {
  RESET_UNAVAILABLE_MESSAGE,
  usePasswordResetAvailability,
} from "./usePasswordResetAvailability";
import "../ui/auth.css";

const SENT_MESSAGE = "If that address has a Helio account, a message is on its way.";

type Phase =
  | { kind: "form" }
  | { kind: "sending" }
  | { kind: "sent" }
  | { kind: "error"; message: string };

export function ForgotPasswordPage() {
  const availability = usePasswordResetAvailability();
  const [email, setEmail] = useState("");
  const [phase, setPhase] = useState<Phase>({ kind: "form" });
  const [emptyError, setEmptyError] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setEmptyError(email.trim() === "");
    if (email.trim() === "") return;
    setPhase({ kind: "sending" });
    const outcome = await requestPasswordReset(email.trim());
    if (outcome.kind === "requested") setPhase({ kind: "sent" });
    else setPhase({ kind: "error", message: outcome.message });
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-card__brand">
          <OrbitMark size={18} />
          <span className="auth-card__brand-name">Helio</span>
        </div>
        <h1 className="auth-card__title">Reset your password</h1>
        {availability === "unavailable" ? (
          <>
            <p className="auth-card__subtitle" role="status">
              {RESET_UNAVAILABLE_MESSAGE} It cannot send email, so a link cannot be requested here.
            </p>
            <BackToSignIn />
          </>
        ) : phase.kind === "sent" ? (
          <>
            <p className="auth-card__subtitle" role="status">
              {SENT_MESSAGE}
            </p>
            <p className="auth-card__subtitle">
              Check your spam folder too. The link works once and expires. You can ask again after a
              minute, up to three times an hour. Only the newest link works.
            </p>
            <button
              type="button"
              className="auth-secondary-btn"
              onClick={() => {
                setEmail("");
                setPhase({ kind: "form" });
              }}
            >
              Try another address
            </button>
            <BackToSignIn />
          </>
        ) : (
          <>
            <p className="auth-card__subtitle">
              Enter your email address and we will send a link to choose a new password.
            </p>
            <form onSubmit={(e) => void handleSubmit(e)} noValidate>
              <div className="auth-field">
                <label className="eyebrow" htmlFor="email">
                  Email
                </label>
                <TextField
                  id="email"
                  type="email"
                  autoComplete="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required
                  aria-invalid={emptyError}
                  aria-describedby={emptyError ? "email-error" : undefined}
                />
                {emptyError && (
                  <span id="email-error" role="alert" className="auth-field__error">
                    Enter your email address.
                  </span>
                )}
              </div>
              <button type="submit" className="auth-submit" disabled={phase.kind === "sending"}>
                {phase.kind === "sending" ? "Sending…" : "Send reset link"}
              </button>
              {phase.kind === "error" && (
                <p role="alert" className="auth-error">
                  {phase.message}
                </p>
              )}
            </form>
            <BackToSignIn />
          </>
        )}
      </div>
    </div>
  );
}

function BackToSignIn() {
  return (
    <p className="auth-footer">
      <Link to="/login">Back to sign in</Link>
    </p>
  );
}

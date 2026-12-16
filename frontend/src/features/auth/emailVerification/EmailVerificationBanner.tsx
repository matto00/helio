// HEL-1715: the shell row under the command bar asking a signed-in, unverified user to prove their address. A row in
// the flow (never an overlay: the document never scrolls and nothing may cover chrome), dismissible until reload.
// The copy never claims an email was delivered; `unavailable` offers no button, because the server cannot send.

import { useState, type ReactNode } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import type { EmailVerificationState } from "../types/user";
import { LINK_REQUESTED_MESSAGE, useSendVerificationLink } from "./useSendVerificationLink";
import "./EmailVerificationBanner.css";

/** The copy names the address the link goes to: the user must be able to tell which inbox to open. */
const COPY: Record<
  Exclude<EmailVerificationState, "verified">,
  (address: ReactNode) => ReactNode
> = {
  link_pending: (address) => (
    <>
      Verify {address}. We requested a link to that address; open it to finish, or send a new one.
    </>
  ),
  no_link: (address) => <>Verify {address} to unlock Beta access and get Helio&apos;s emails.</>,
  unavailable: (address) => (
    <>
      {address} is not verified yet. This server cannot send email right now, so verification is not
      available here.
    </>
  ),
};

export function EmailVerificationBanner() {
  const state = useAppSelector((s) => s.auth.currentUser?.emailVerification);
  const email = useAppSelector((s) => s.auth.currentUser?.email);
  const [dismissed, setDismissed] = useState(false);
  const { status, send } = useSendVerificationLink();

  if (state === undefined || state === "verified" || dismissed) return null;

  const sending = status.phase === "sending";
  const note =
    status.phase === "requested"
      ? LINK_REQUESTED_MESSAGE
      : status.phase === "refused" || status.phase === "error"
        ? status.message
        : null;
  const noteIsError = status.phase === "error" || status.phase === "refused";

  return (
    <section className="email-verification-banner" aria-label="Email verification">
      <p className="email-verification-banner__text">
        {COPY[state](
          email ? (
            <strong className="email-verification-banner__address">{email}</strong>
          ) : (
            "your email address"
          ),
        )}
      </p>
      {note !== null && (
        <p
          className={
            noteIsError
              ? "email-verification-banner__note email-verification-banner__note--error"
              : "email-verification-banner__note"
          }
          role={noteIsError ? "alert" : "status"}
        >
          {note}
        </p>
      )}
      <div className="email-verification-banner__actions">
        {state !== "unavailable" && (
          <button
            type="button"
            className="email-verification-banner__send"
            onClick={send}
            disabled={sending}
          >
            {sending ? "Sending…" : state === "link_pending" ? "Send a new link" : "Send link"}
          </button>
        )}
        <button
          type="button"
          className="email-verification-banner__dismiss"
          onClick={() => setDismissed(true)}
        >
          Dismiss
        </button>
      </div>
    </section>
  );
}

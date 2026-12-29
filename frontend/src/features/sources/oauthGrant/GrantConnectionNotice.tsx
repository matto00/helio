// HEL-2283/2293: what a source's page says about the grant the source reads through, and the Reconnect or Connect that starts from here. Only
// the source's owner sees this page. There is no Disconnect here: it is in Settings. A provider brings its grant, its flag and its texts.

import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";

import "./GrantConnectionNotice.css";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { useFeature } from "../../featureFlags/useFeature";
import { onSourceRead } from "../hooks/sourceReadFailures";
import { useOAuthGrant, type OAuthGrantApi, type OAuthGrantStatus } from "./useOAuthGrant";

export interface GrantProblem {
  text: string;
  /** The button's label. */
  action: string;
}

export interface GrantNoticeProvider<S extends OAuthGrantStatus> {
  api: OAuthGrantApi<S>;
  flag: string;
  /** "Twitch", "Google Sheets". */
  product: string;
  /** Null while nothing needs doing. `readMessage`: what the last read on this page failed with; null without a failed read. */
  problemFor: (details: S, readMessage: string | null) => GrantProblem | null;
  /** What the flag-off text adds about a grant that still exists; null without one. */
  stillConnected: (details: S) => string | null;
  /** Keeps the way back to this page across the sign-in. */
  saveReturn: (userId: string, page: { id: string; name: string }) => void;
}

interface GrantConnectionNoticeProps<S extends OAuthGrantStatus> {
  source: { id: string; name: string };
  provider: GrantNoticeProvider<S>;
  /** What a read on this page had failed with before the notice appeared. */
  initialReadMessage?: string;
}

export function GrantConnectionNotice<S extends OAuthGrantStatus>({
  source,
  provider,
  initialReadMessage,
}: GrantConnectionNoticeProps<S>) {
  const { product } = provider;
  const on = useFeature(provider.flag);
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const grant = useOAuthGrant(provider.api);
  const { refresh, status, details, unavailable, busy, message } = grant;
  const ref = useRef<HTMLDivElement>(null);

  const [readMessage, setReadMessage] = useState<string | null>(initialReadMessage ?? null);
  const reads = useRef(0);
  useEffect(
    () =>
      onSourceRead(source.id, (failure) => {
        const read = ++reads.current;
        if (failure === null) {
          setReadMessage(null);
          return;
        }
        // Set once the status has been read again, so a grant already gone goes straight to Connect.
        void refresh().then(() => {
          if (reads.current === read) setReadMessage(failure.message ?? null);
        });
      }),
    [source.id, refresh],
  );

  // Retry and a 503 from Connect remove the button that had focus, which would otherwise fall to the page.
  const pressed = useRef(false);
  useEffect(() => {
    if (!pressed.current || busy) return;
    if (document.activeElement === null || document.activeElement === document.body) {
      pressed.current = false;
      ref.current?.focus();
    }
  }, [status, unavailable, busy]);

  function connect() {
    pressed.current = true;
    void grant.connect(() => {
      // The record names its user; without a signed-in user there is nothing safe to keep.
      if (userId === null) return;
      provider.saveReturn(userId, { id: source.id, name: source.name });
    });
  }

  const problem = details ? provider.problemFor(details, readMessage) : null;
  // A failed status read says nothing more while off.
  const still = status !== "error" && details ? provider.stillConnected(details) : null;

  return (
    <div ref={ref} tabIndex={-1} className="grant-connection" aria-live="polite">
      {!on ? (
        <>
          <p className="grant-connection__text">
            {product} is turned off for your account, so this source can&apos;t be read. The source
            and its saved data are kept.
          </p>
          {still && (
            <p className="grant-connection__text">
              {still} You can disconnect it in{" "}
              <Link to="/settings#connected-accounts">Settings</Link>.
            </p>
          )}
        </>
      ) : unavailable ? (
        <p className="grant-connection__text">{product} is not available yet.</p>
      ) : status === "error" ? (
        <>
          <p className="grant-connection__text">Could not check your {product} connection.</p>
          <button
            type="button"
            className="source-detail-panel__preview-btn tap-expand-44"
            onClick={() => {
              pressed.current = true;
              void refresh();
            }}
          >
            Retry
          </button>
        </>
      ) : problem ? (
        <>
          <p className="grant-connection__text">{problem.text}</p>
          <button
            type="button"
            className="source-detail-panel__preview-btn tap-expand-44"
            disabled={busy}
            onClick={connect}
          >
            {problem.action}
          </button>
        </>
      ) : null}
      <InlineError error={message} variant="banner" />
    </div>
  );
}

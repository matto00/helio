// HEL-514 D6, shared since HEL-2257: the grant step of a sign-in source form: Connect, Disconnect, the curated "not available yet" state
// for the 503, and a status-read failure. Presentational: the state lives in `useOAuthGrant`, and what Connect saves before the redirect
// is the caller's (`onConnect`).

import { useEffect, useRef } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import "../ui/AddSourceModal.css";
import type { OAuthGrant } from "./useOAuthGrant";

export interface OAuthGrantWording {
  /** "Google Sheets", "Twitch": used in the unavailable, Connect and Reconnect texts. */
  product: string;
  /** "Checking your <account> connection…". */
  account: string;
  connectedText: string;
  invitation: string;
  /** The button while not connected, when it is not "Connect <product>". */
  connectLabel?: string;
  /** HEL-2275: the Reconnect button, when it is not "Reconnect <product>". */
  reconnectLabel?: string;
  /** HEL-2275: keep `connectedText` beside Reconnect, for a text that is true either way. */
  keepConnectedText?: boolean;
  /** HEL-2275: the text when the flow is not configured, when it is not "<product> is not available yet." */
  unavailableText?: string;
  /** HEL-2275: keep Disconnect beside that text while connected, for a grant that outlives the setting. */
  disconnectWhenUnavailable?: boolean;
  /** HEL-2331: said beside Disconnect, wherever that button is. */
  disconnectNote?: string;
}

interface OAuthGrantPanelProps {
  grant: OAuthGrant;
  wording: OAuthGrantWording;
  /** The provider's block class; its stylesheet is imported by the provider's wrapper. */
  classBase: string;
  onConnect: () => void;
  /** Also offer Reconnect while connected: a revoked grant may still read `connected`, and its fetchError is the only sign. */
  showReconnect?: boolean;
}

const SECONDARY = "add-source-modal__btn add-source-modal__btn--secondary";

export function OAuthGrantPanel({
  grant,
  wording,
  classBase,
  onConnect,
  showReconnect,
}: OAuthGrantPanelProps) {
  const { status, unavailable, message, busy } = grant;
  const textClass = `${classBase}__text`;
  const panelRef = useRef<HTMLDivElement>(null);
  const previous = useRef({ status, unavailable });

  // The button the user pressed is removed by these two changes (Connect answered 503; Disconnect succeeded), so focus would fall to
  // <body>. Move it inside the panel, but only when it was lost: a user who has moved on keeps their place.
  useEffect(() => {
    const before = previous.current;
    previous.current = { status, unavailable };
    const lost = document.activeElement === null || document.activeElement === document.body;
    if (!lost) return;
    if (unavailable && !before.unavailable) {
      panelRef.current?.focus();
    } else if (before.status === "connected" && status === "disconnected") {
      // HEL-2275: with signing in not set up there is no button left, so the panel takes it.
      (panelRef.current?.querySelector<HTMLButtonElement>("button") ?? panelRef.current)?.focus();
    }
  }, [status, unavailable]);

  const disconnectButton = (
    <button
      type="button"
      className={SECONDARY}
      disabled={busy}
      onClick={() => void grant.disconnect()}
    >
      Disconnect
    </button>
  );

  const disconnectNote = wording.disconnectNote && (
    <p className={textClass}>{wording.disconnectNote}</p>
  );

  return (
    <div ref={panelRef} tabIndex={-1} className={classBase} aria-live="polite">
      {unavailable ? (
        <>
          <p className={textClass}>
            {wording.unavailableText ?? `${wording.product} is not available yet.`}
          </p>
          {wording.disconnectWhenUnavailable && status === "connected" && (
            <>
              <div className={`${classBase}__actions`}>{disconnectButton}</div>
              {disconnectNote}
            </>
          )}
        </>
      ) : status === "loading" ? (
        <p className={textClass}>Checking your {wording.account} connection…</p>
      ) : status === "error" ? (
        <>
          <p className={textClass}>Could not check your {wording.account} connection.</p>
          <button type="button" className={SECONDARY} onClick={() => void grant.refresh()}>
            Retry
          </button>
        </>
      ) : status === "connected" ? (
        <>
          {/* With Reconnect shown a read just failed: the server's own text above says why, and a revoked grant may still read
              connected, so this panel makes no claim of its own. */}
          {(!showReconnect || wording.keepConnectedText) && (
            <p className={textClass}>{wording.connectedText}</p>
          )}
          <div className={`${classBase}__actions`}>
            {showReconnect && (
              <button type="button" className={SECONDARY} disabled={busy} onClick={onConnect}>
                {wording.reconnectLabel ?? `Reconnect ${wording.product}`}
              </button>
            )}
            {disconnectButton}
          </div>
          {disconnectNote}
        </>
      ) : (
        <>
          <p className={textClass}>{wording.invitation}</p>
          <button type="button" className={SECONDARY} disabled={busy} onClick={onConnect}>
            {wording.connectLabel ?? `Connect ${wording.product}`}
          </button>
        </>
      )}
      {grant.notice && <p className={textClass}>{grant.notice}</p>}
      <InlineError error={message} variant="banner" />
    </div>
  );
}

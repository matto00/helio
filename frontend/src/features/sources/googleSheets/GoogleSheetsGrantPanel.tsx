// HEL-514 D6: the grant step of the Google Sheets form: Connect, Disconnect, the curated "not available yet" state for the 503, and a
// status-read failure. Presentational: the state lives in `useGoogleSheetsGrant`, and what Connect saves before the redirect is the
// caller's (`onConnect`).

import { useEffect, useRef } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import "../ui/AddSourceModal.css";
import "./GoogleSheetsGrantPanel.css";
import type { GoogleSheetsGrant } from "./useGoogleSheetsGrant";

interface GoogleSheetsGrantPanelProps {
  grant: GoogleSheetsGrant;
  onConnect: () => void;
  /** Also offer Reconnect while connected: a revoked grant still reads `connected`, and its fetchError is the only sign. */
  showReconnect?: boolean;
}

const SECONDARY = "add-source-modal__btn add-source-modal__btn--secondary";

export function GoogleSheetsGrantPanel({
  grant,
  onConnect,
  showReconnect,
}: GoogleSheetsGrantPanelProps) {
  const { status, unavailable, message, busy } = grant;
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
      panelRef.current?.querySelector<HTMLButtonElement>("button")?.focus();
    }
  }, [status, unavailable]);

  return (
    <div ref={panelRef} tabIndex={-1} className="google-sheets-grant" aria-live="polite">
      {unavailable ? (
        <p className="google-sheets-grant__text">Google Sheets is not available yet.</p>
      ) : status === "loading" ? (
        <p className="google-sheets-grant__text">Checking your Google connection…</p>
      ) : status === "error" ? (
        <>
          <p className="google-sheets-grant__text">Could not check your Google connection.</p>
          <button type="button" className={SECONDARY} onClick={() => void grant.refresh()}>
            Retry
          </button>
        </>
      ) : status === "connected" ? (
        <>
          {/* With Reconnect shown a read just failed: the server's own text above says why, and a revoked grant still reads
              connected, so this panel makes no claim of its own. */}
          {!showReconnect && (
            <p className="google-sheets-grant__text">Google Sheets is connected.</p>
          )}
          <div className="google-sheets-grant__actions">
            {showReconnect && (
              <button type="button" className={SECONDARY} disabled={busy} onClick={onConnect}>
                Reconnect Google Sheets
              </button>
            )}
            <button
              type="button"
              className={SECONDARY}
              disabled={busy}
              onClick={() => void grant.disconnect()}
            >
              Disconnect
            </button>
          </div>
        </>
      ) : (
        <>
          <p className="google-sheets-grant__text">
            Connect your Google account so Helio can read the sheet. Helio asks for read-only
            access.
          </p>
          <button type="button" className={SECONDARY} disabled={busy} onClick={onConnect}>
            Connect Google Sheets
          </button>
        </>
      )}
      <InlineError error={message} variant="banner" />
    </div>
  );
}

// HEL-514 D6: the user's Google Sheets grant as the UI sees it. State comes from the status route only (never from parsing a
// source's `fetchError` text). `connect(saveReturnState)` runs the caller's save step before the browser leaves for Google.

import { useCallback, useEffect, useState } from "react";

import {
  GoogleSheetsGrantStartError,
  disconnectGoogleSheetsGrant,
  getGoogleSheetsGrantStatus,
  startGoogleSheetsGrant,
} from "./googleSheetsGrantService";
import { redirectToGoogle } from "./externalRedirect";

export type GoogleSheetsGrantState = "loading" | "connected" | "disconnected" | "error";

export const START_FAILED_MESSAGE = "Could not start the Google connection. Try again.";
export const DISCONNECT_FAILED_MESSAGE = "Could not disconnect Google Sheets. Try again.";

export interface GoogleSheetsGrant {
  status: GoogleSheetsGrantState;
  /** Start answered 503: the flow is not configured on this server. */
  unavailable: boolean;
  /** A curated message for the last failed start or disconnect; never server text. */
  message: string | null;
  busy: boolean;
  refresh: () => Promise<void>;
  /** Runs `beforeRedirect` (save the return state) and then sends the browser to Google. */
  connect: (beforeRedirect?: () => void) => Promise<void>;
  disconnect: () => Promise<void>;
}

export function useGoogleSheetsGrant(): GoogleSheetsGrant {
  const [status, setStatus] = useState<GoogleSheetsGrantState>("loading");
  const [unavailable, setUnavailable] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const refresh = useCallback(async () => {
    try {
      const grant = await getGoogleSheetsGrantStatus();
      setStatus(grant.connected ? "connected" : "disconnected");
    } catch {
      setStatus("error");
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    getGoogleSheetsGrantStatus().then(
      (grant) => {
        if (!cancelled) setStatus(grant.connected ? "connected" : "disconnected");
      },
      () => {
        if (!cancelled) setStatus("error");
      },
    );
    return () => {
      cancelled = true;
    };
  }, []);

  const connect = useCallback(async (beforeRedirect?: () => void) => {
    setBusy(true);
    setMessage(null);
    try {
      const url = await startGoogleSheetsGrant();
      beforeRedirect?.();
      redirectToGoogle(url);
    } catch (err) {
      if (err instanceof GoogleSheetsGrantStartError && err.reason === "unavailable") {
        setUnavailable(true);
      } else {
        setMessage(START_FAILED_MESSAGE);
      }
    } finally {
      setBusy(false);
    }
  }, []);

  const disconnect = useCallback(async () => {
    setBusy(true);
    setMessage(null);
    try {
      await disconnectGoogleSheetsGrant();
      await refresh();
    } catch {
      setMessage(DISCONNECT_FAILED_MESSAGE);
    } finally {
      setBusy(false);
    }
  }, [refresh]);

  return { status, unavailable, message, busy, refresh, connect, disconnect };
}

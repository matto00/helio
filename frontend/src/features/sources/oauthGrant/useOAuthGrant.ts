// HEL-514 D6, shared since HEL-2257: a user's provider grant as the UI sees it. State comes from the status route only (never from
// parsing a source's `fetchError` text). `connect(saveReturnState)` runs the caller's save step before the browser leaves.

import { useCallback, useEffect, useRef, useState } from "react";

export type OAuthGrantState = "loading" | "connected" | "disconnected" | "error";

export interface OAuthGrantStatus {
  connected: boolean;
}

export interface OAuthGrantApi<S extends OAuthGrantStatus> {
  getStatus: () => Promise<S>;
  /** Answers the consent url. */
  start: () => Promise<string>;
  /** Answers a notice for the user when there is something to say about the disconnect, else null or nothing. */
  disconnect: () => Promise<string | null | void>;
  redirect: (url: string) => void;
  /** Whether a failed start means the flow is not configured on this server. */
  isUnavailable: (error: unknown) => boolean;
  startFailedMessage: string;
  disconnectFailedMessage: string;
}

export interface OAuthGrant<S extends OAuthGrantStatus = OAuthGrantStatus> {
  status: OAuthGrantState;
  /** The last status answer; null until one arrives. */
  details?: S | null;
  /** Start answered 503: the flow is not configured on this server. */
  unavailable: boolean;
  /** A curated message for the last failed start or disconnect; never server text. */
  message: string | null;
  /** HEL-2331: what the last disconnect said, until the next connect or disconnect. */
  notice?: string | null;
  busy: boolean;
  refresh: () => Promise<void>;
  /** Runs `beforeRedirect` (save the return state) and then sends the browser to the provider. */
  connect: (beforeRedirect?: () => void) => Promise<void>;
  disconnect: () => Promise<void>;
}

/** `enabled` false asks the server nothing (a flag that is off for this user). */
export function useOAuthGrant<S extends OAuthGrantStatus>(
  api: OAuthGrantApi<S>,
  enabled = true,
): OAuthGrant<S> {
  const [status, setStatus] = useState<OAuthGrantState>("loading");
  const [details, setDetails] = useState<S | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  // The calls are read at call time: a caller may build the api object on every render.
  const calls = useRef(api);
  useEffect(() => {
    calls.current = api;
  });

  const apply = useCallback((grant: S) => {
    setDetails(grant);
    setStatus(grant.connected ? "connected" : "disconnected");
  }, []);

  const refresh = useCallback(async () => {
    try {
      apply(await calls.current.getStatus());
    } catch {
      setStatus("error");
    }
  }, [apply]);

  useEffect(() => {
    if (!enabled) return undefined;
    let cancelled = false;
    calls.current.getStatus().then(
      (grant) => {
        if (!cancelled) apply(grant);
      },
      () => {
        if (!cancelled) setStatus("error");
      },
    );
    return () => {
      cancelled = true;
    };
  }, [enabled, apply]);

  const connect = useCallback(async (beforeRedirect?: () => void) => {
    setBusy(true);
    setMessage(null);
    setNotice(null);
    try {
      const url = await calls.current.start();
      beforeRedirect?.();
      calls.current.redirect(url);
    } catch (err) {
      if (calls.current.isUnavailable(err)) {
        setUnavailable(true);
      } else {
        setMessage(calls.current.startFailedMessage);
      }
    } finally {
      setBusy(false);
    }
  }, []);

  const disconnect = useCallback(async () => {
    setBusy(true);
    setMessage(null);
    setNotice(null);
    try {
      // Before the status is read again, so it shows with what takes focus then, also when that read fails.
      setNotice((await calls.current.disconnect()) ?? null);
      await refresh();
    } catch {
      setMessage(calls.current.disconnectFailedMessage);
    } finally {
      setBusy(false);
    }
  }, [refresh]);

  return { status, details, unavailable, message, notice, busy, refresh, connect, disconnect };
}

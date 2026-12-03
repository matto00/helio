import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type Dispatch,
  type MutableRefObject,
  type SetStateAction,
} from "react";

import type { RequestErrorKind } from "../../../services/classifyRequestError";

/** The refresh-guard and queued-refresh plumbing of `usePanelData` (its refs, `queued` state and the
 *  `refresh`/`queueRefresh`/`drain`/`dropQueued` callbacks), moved verbatim out of the hook body and called at
 *  the same point, so the hook-call order is unchanged. `prevFetchKeyRef`, `setErrorForKey` and `setRefreshToken`
 *  are the hook's own state, passed in because `startRefresh` writes them. */
export function useRefreshQueue({
  prevFetchKeyRef,
  setErrorForKey,
  setRefreshToken,
}: {
  prevFetchKeyRef: MutableRefObject<string | null>;
  setErrorForKey: Dispatch<
    SetStateAction<{ key: string; message: string; kind: RequestErrorKind } | null>
  >;
  setRefreshToken: Dispatch<SetStateAction<number>>;
}) {
  // HEL-579 design.md D2: mutated SYNCHRONOUSLY INLINE at the two points this
  // hook actually starts/settles a fetch -- never mirrored from Redux state
  // via a second `useEffect`, which would lag the real dispatch by a full
  // render-plus-passive-effect-flush cycle and fail to close a same-tick
  // double-activation race. This is the single guard shared by all three
  // `refresh()` callers (manual button, `usePanelPolling`, and the HEL-1094
  // SSE fan-out) -- one `usePanelData` instance per panel, so one ref covers
  // all three uniformly.
  const inFlightRef = useRef(false);
  const replayFullQueryRef = useRef(false);
  // HEL-1392 design.md D2/D8 — set when this mount's first decision was "the child owns the
  // request"; the effect's re-run for the same key and refresh token (StrictMode's dev double run,
  // or a render that has not yet seen the entry) must not send the stripped query after all.
  const ownershipSkippedKey = useRef<{ key: string; token: number } | null>(null);

  // HEL-1738 design D2 -- the one queued refresh. `queuedRef` is the synchronous truth (repeat calls
  // are no-ops); `queued` mirrors it for `isRefreshing` and is cleared only right after the queued
  // dispatch (never at drain time) so `isRefreshing` has no false gap between the two requests.
  const queuedRef = useRef(false);
  const mountedRef = useRef(false);
  // The latest request THIS hook dispatched; a newer `latestFetchRequestId` that differs is someone else's (a sort/filter refetch, load-more, the detail modal).
  const ownRequestIdRef = useRef<string | null>(null);
  const [queued, setQueued] = useState(false);

  const startRefresh = useCallback(() => {
    inFlightRef.current = true;
    prevFetchKeyRef.current = null;
    // design.md D9a-i/C4 — a refresh (manual/poll/SSE) replays the FULL last query; a plain
    // mount/remount replays only the URL/Redux-held terms (see `replayableQuery`).
    replayFullQueryRef.current = true;
    setErrorForKey(null);
    setRefreshToken((t) => t + 1);
  }, [prevFetchKeyRef, setErrorForKey, setRefreshToken]);

  const refresh = useCallback(() => {
    if (inFlightRef.current) return;
    startRefresh();
  }, [startRefresh]);

  const queueRefresh = useCallback(() => {
    if (!inFlightRef.current) {
      startRefresh();
      return;
    }
    queuedRef.current = true;
    setQueued(true);
  }, [startRefresh]);

  // Called wherever `inFlightRef` falls to false: sends the queued refresh, if any, synchronously
  // (so `inFlightRef` is true again before any other caller can enter).
  const drain = useCallback(() => {
    if (!queuedRef.current || !mountedRef.current) return;
    queuedRef.current = false;
    startRefresh();
  }, [startRefresh]);

  const dropQueued = useCallback(() => {
    queuedRef.current = false;
    setQueued(false);
  }, []);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      queuedRef.current = false;
    };
  }, []);

  return {
    inFlightRef,
    replayFullQueryRef,
    ownershipSkippedKey,
    queuedRef,
    ownRequestIdRef,
    queued,
    setQueued,
    refresh,
    queueRefresh,
    drain,
    dropQueued,
  };
}

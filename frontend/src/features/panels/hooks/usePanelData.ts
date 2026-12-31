import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useStore } from "react-redux";

import { fetchPanelPage } from "../state/panelsSlice";
import { CROSS_FILTER_EQ_REJECTED } from "../state/panelThunks";
import { getOutputId } from "../state/panelNarrowing";
import { getKnownOutputKind } from "../state/outputMetaCache";
import { isPendingFor, isReusable, normalizeQuery, type RowsQuery } from "../state/panelRowsReuse";
import { MAX_KEPT_ROWS, ROWS_PAGE } from "../state/panelRowsWindow";
import { useLasted } from "./useLasted";
import {
  consumeRestoreMarker,
  hasRestoreMarker,
  useConsumeRestoreMarkerOnUnmount,
} from "../state/restoreMarkers";
import type { CrossFilterEq, Panel } from "../types/panel";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import type { RootState } from "../../../store/store";
import type { RequestErrorKind } from "../../../services/classifyRequestError";
import type { OutputRowsFilterOp } from "../../pipelines/services/outputService";
import { recordsToPanelRows } from "../ui/outputRenderInputs";
import { replayableQuery } from "./panelQueryReplay";
import type { PanelDataResult, UsePanelDataOptions } from "./usePanelDataTypes";
import { useRefreshQueue } from "./useRefreshQueue";

/** HEL-2258: how long a refresh nobody asked for runs before the card says it is waiting. */
const SLOW_REFRESH_MS = 1_000;

// The result and options types moved to `usePanelDataTypes.ts` (file-length split); still importable from here.
export type { PanelDataResult, UsePanelDataOptions } from "./usePanelDataTypes";

export function usePanelData(
  panel: Panel,
  controlFilterOps: OutputRowsFilterOp[] = [],
  crossFilterEq: CrossFilterEq | null = null,
  options: UsePanelDataOptions = {},
): PanelDataResult {
  const dispatch = useAppDispatch();
  const store = useStore<RootState>();
  const { mountOwnership } = options;
  const paginationEntry = useAppSelector((state) => state.panels.paginationState[panel.id]);
  const activeCrossFilter = useAppSelector((state) => state.panels.crossFilter);

  const outputId = getOutputId(panel);
  // HEL-1744 D7 -- an `insight` Output has no rows to show (its panel reads the stored render), so once its kind is known no rows
  // are requested: not on a warm remount, and not after a run completes (the kind outlives the invalidated metadata). A cold first
  // load cannot know the kind before the metadata arrives, and waiting for it would delay every other panel's rows, so that one
  // first request is still made (measured: exactly one per insight panel) and its result ignored.
  const isInsightOutput = outputId !== null && getKnownOutputKind(outputId) === "insight";
  const controlFilterOpsKey = controlFilterOps.length > 0 ? JSON.stringify(controlFilterOps) : "";
  const crossFilterEqKey = crossFilterEq ? JSON.stringify(crossFilterEq) : "";
  const currentFetchKey =
    outputId && !isInsightOutput
      ? panel.id + "|" + outputId + "|" + controlFilterOpsKey + "|" + crossFilterEqKey
      : null;

  const prevFetchKey = useRef<string | null>(null);
  const [refreshToken, setRefreshToken] = useState(0);
  const [errorForKey, setErrorForKey] = useState<{
    key: string;
    message: string;
    kind: RequestErrorKind;
  } | null>(null);

  const {
    inFlightRef,
    replayFullQueryRef,
    ownershipSkippedKey,
    queuedRef,
    ownRequestIdRef,
    backgroundRef,
    queued,
    setQueued,
    refresh,
    backgroundRefresh,
    queueRefresh,
    drain,
    dropQueued,
  } = useRefreshQueue({ prevFetchKeyRef: prevFetchKey, setErrorForKey, setRefreshToken });

  // HEL-1783 D3b -- a warm-restore marker is a ONE-MOUNT right to reuse the restored window; only the hosts that own a mount
  // request (`mountOwnership`: the card and the phone stack) ever read it.
  useConsumeRestoreMarkerOnUnmount(panel.id, mountOwnership !== undefined);

  // HEL-1392 design.md D2/D8 (N2/N3) -- waits, without dispatching, for a request somebody else
  // owns: holds the refresh guard until the entry settles, and surfaces THAT request's failure (a
  // later, unrelated one -- e.g. a user-driven sort refetch -- is the toast's business, not ours).
  // The subscription is tied to the component's mount (below), so an unmounted card never
  // receives a late `setState`; `waitRecord` lets StrictMode's cleanup/re-run resume it.
  const waitRecord = useRef<{ key: string; waitedId: string | undefined } | null>(null);
  const unsubscribeWait = useRef<(() => void) | null>(null);

  const subscribeWait = useCallback(
    (record: { key: string; waitedId: string | undefined }) => {
      const settled = () => {
        const entry = store.getState().panels.paginationState[panel.id];
        return !entry || !entry.isLoadingMore ? entry : null;
      };
      if (settled() !== null) {
        // No drain: this runs synchronously on mount, before any `queueRefresh()` can exist (design.md D2).
        waitRecord.current = null;
        inFlightRef.current = false;
        return;
      }
      inFlightRef.current = true;
      const unsubscribe = store.subscribe(() => {
        const entry = settled();
        if (entry === null) return;
        unsubscribe();
        unsubscribeWait.current = null;
        waitRecord.current = null;
        inFlightRef.current = false;
        drain();
        if (entry?.lastError && entry.lastError.requestId === record.waitedId) {
          const { message, kind } = entry.lastError;
          setErrorForKey({ key: record.key, message, kind });
        }
      });
      unsubscribeWait.current = unsubscribe;
    },
    [store, panel.id, drain, inFlightRef],
  );

  const waitForOwnedRequest = useCallback(
    (key: string) => {
      const record = { key, waitedId: store.getState().panels.latestFetchRequestId[panel.id] };
      waitRecord.current = record;
      subscribeWait(record);
    },
    [store, panel.id, subscribeWait],
  );

  useEffect(() => {
    if (waitRecord.current && unsubscribeWait.current === null) subscribeWait(waitRecord.current);
    return () => {
      unsubscribeWait.current?.();
      unsubscribeWait.current = null;
    };
  }, [subscribeWait]);

  useEffect(() => {
    if (!currentFetchKey || !outputId) {
      // Losing the Output binding mid-fetch must not wedge the guard `true`
      // for a hook instance that could later be rebound to a new Output.
      inFlightRef.current = false;
      dropQueued();
      return;
    }

    // N1 -- precedes every other check, and clears only on the RENDER-CAPTURED entry (the live
    // store would show the owner's pending entry on StrictMode's re-run and re-open the door to
    // the stripped query).
    const skipped = ownershipSkippedKey.current;
    if (skipped !== null) {
      if (skipped.key === currentFetchKey && skipped.token === refreshToken) {
        if (paginationEntry == null) return;
      }
      ownershipSkippedKey.current = null;
    }

    if (prevFetchKey.current === currentFetchKey && paginationEntry != null) {
      return;
    }
    const isFirstMountDecision = prevFetchKey.current === null && !replayFullQueryRef.current;
    prevFetchKey.current = currentFetchKey;

    // An explicit argument (the detail modal's) takes precedence; otherwise replay the last query.
    const explicit = controlFilterOpsKey !== "" || crossFilterEq !== null;
    const fullReplay = replayFullQueryRef.current;
    replayFullQueryRef.current = false;
    const liveEntry = store.getState().panels.paginationState[panel.id];
    // HEL-1783 D3b / skeptic-design-6 CR1 -- the FIRST mount after a warm restore of a shared dashboard builds its query from
    // the window's FULL last query (sort, whole filter, cross-filter by the usual still-active rule), not the stripped mount
    // query: the window was captured under the card's corrected query, and after a reload the scoped Output metadata the
    // child needs to rebuild that query is not held yet, so the stripped one could never match it. No marker: unchanged.
    const restoredMount =
      isFirstMountDecision && mountOwnership !== undefined && hasRestoreMarker(panel.id);
    const replay = explicit
      ? null
      : replayableQuery(
          liveEntry?.lastQuery,
          outputId,
          panel.id,
          activeCrossFilter,
          fullReplay || restoredMount,
        );

    // HEL-1392 -- a refresh (manual, poll, SSE) always fetches. Anything else first asks whether
    // the window already held, or the request already in flight, is exactly what would be sent.
    if (!fullReplay) {
      if (isFirstMountDecision && mountOwnership?.current && liveEntry) {
        ownershipSkippedKey.current = { key: currentFetchKey, token: refreshToken };
        waitForOwnedRequest(currentFetchKey);
        return;
      }
      const query: RowsQuery = {
        outputId,
        sort: replay?.sort,
        filter: explicit
          ? controlFilterOpsKey
            ? { ops: controlFilterOps }
            : undefined
          : replay?.filter,
        crossFilterEq: explicit ? crossFilterEq : (replay?.crossFilterEq ?? null),
      };
      if (isReusable(liveEntry, query, panel.id)) {
        // No drain (design.md D2): a reusable window means no request is pending, and the only way a
        // queue exists is behind an in-flight request whose own settlement (`.finally`) drains it.
        inFlightRef.current = false;
        return;
      }
      if (isPendingFor(liveEntry, query)) {
        waitForOwnedRequest(currentFetchKey);
        return;
      }
    }

    // Covers the initial mount / output-changed dispatch too, which never
    // goes through `refresh()` at all.
    inFlightRef.current = true;
    const keyAtDispatch = currentFetchKey;
    // HEL-1783: this mount is fetching, so a restored window's one-shot reuse right is spent.
    if (mountOwnership !== undefined) consumeRestoreMarker(panel.id);

    const sent: RowsQuery = {
      outputId,
      sort: replay?.sort,
      filter: explicit
        ? controlFilterOpsKey
          ? { ops: controlFilterOps }
          : undefined
        : replay?.filter,
      crossFilterEq: explicit ? crossFilterEq : (replay?.crossFilterEq ?? null),
    };
    const background = fullReplay && backgroundRef.current;
    if (!fullReplay) backgroundRef.current = false;
    // HEL-2258: a refresh reads as many rows as were loaded (up to 1,000); a changed query starts at the first page.
    const loaded = (liveEntry?.isLoadingMore ? liveEntry.pendingRows : liveEntry?.rows.length) ?? 0;
    const keep =
      fullReplay &&
      loaded > ROWS_PAGE &&
      loaded <= MAX_KEPT_ROWS &&
      normalizeQuery(liveEntry?.lastQuery) === normalizeQuery(sent);
    const request = dispatch(
      fetchPanelPage({
        panelId: panel.id,
        dashboardId: panel.dashboardId,
        ...sent,
        page: 0,
        pageSize: ROWS_PAGE,
        rowCount: keep ? loaded : undefined,
        // HEL-2276 D10: only the refresh path's read may be joined.
        refresh: fullReplay,
        background,
      }),
    );
    // HEL-1738 D3 -- the queued refresh's request is now pending (`isLoadingMore` true), so the
    // `queued` bridge is no longer needed.
    if (!queuedRef.current) setQueued(null);
    // The request whose settlement may drain the queue: this one, or the CROSS_FILTER retry below.
    let lastRequestId = request.requestId;
    ownRequestIdRef.current = lastRequestId;
    void request
      .unwrap()
      .then(() => {
        setErrorForKey((prev) => (prev?.key === keyAtDispatch ? null : prev));
      })
      .catch((err: { message?: string; kind?: RequestErrorKind; code?: string } | undefined) => {
        // design.md D3a — a rejected cross-filter `eq` is self-healing, never an error state.
        // An EXPLICIT `crossFilterEq` (the detail modal's) heals through its own fetch key (the
        // mode flips, the key changes, the effect refetches). A REPLAYED one has no key change
        // to ride on, so retry the same replay WITHOUT the `eq` right here — otherwise the panel
        // would keep the stale server-narrowed window that was on screen.
        if (err?.code === CROSS_FILTER_EQ_REJECTED) {
          if (!explicit) {
            const retry = dispatch(
              fetchPanelPage({
                panelId: panel.id,
                dashboardId: panel.dashboardId,
                outputId,
                page: 0,
                pageSize: ROWS_PAGE,
                sort: replay?.sort,
                filter: replay?.filter,
                crossFilterEq: null,
                refresh: fullReplay,
                background,
              }),
            );
            lastRequestId = retry.requestId;
            ownRequestIdRef.current = lastRequestId;
            // Returned so `.finally` (guard release + queue drain) waits for the retry to settle.
            return retry;
          }
          return;
        }
        setErrorForKey({
          key: keyAtDispatch,
          message: err?.message ?? "Failed to load data.",
          kind: err?.kind ?? "error",
        });
      })
      .finally(() => {
        inFlightRef.current = false;
        if (!queuedRef.current) return;
        const state = store.getState().panels;
        const latest = state.latestFetchRequestId[panel.id];
        // Never send the queued refresh over a newer pending request. Our own newer request (an Output
        // rebind) drains at its own settlement. A request this hook did not send (a sort/filter refetch,
        // load-more, the detail modal) has no finally of ours: hand the queue to it and drain when it settles.
        if (latest === lastRequestId) drain();
        else if (latest !== ownRequestIdRef.current) {
          if (state.paginationState[panel.id]?.isLoadingMore) {
            subscribeWait({ key: keyAtDispatch, waitedId: undefined });
          } else drain();
        }
      });
    // `crossFilterEq`/`activeCrossFilter`/`paginationEntry.lastQuery` are read fresh from the
    // closure on every run; `crossFilterEqKey` (via `currentFetchKey`) is the change trigger.
    // `controlFilterOps` itself is intentionally excluded — `controlFilterOpsKey` (already a
    // dependency via `currentFetchKey`) is the stable proxy for it; the array is read fresh from
    // the closure on every re-run `currentFetchKey`'s change triggers.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentFetchKey, outputId, panel.id, dispatch, refreshToken, paginationEntry]);

  const rows = useMemo(() => paginationEntry?.rows ?? [], [paginationEntry]);

  const columns = paginationEntry?.columns;
  const { headers, rawRows } = useMemo(() => recordsToPanelRows(rows, columns), [rows, columns]);

  // HEL-1738 D3 -- `queued` bridges the gap between the in-flight request settling and the queued one pending.
  // HEL-2258: only a request a person is waiting for is busy; a run's or a poll's shows only once it is slow.
  const pending = paginationEntry?.isLoadingMore ?? false;
  const isRefreshing = (pending && !paginationEntry?.background) || queued === "person";
  const isSlowRefresh = useLasted(
    currentFetchKey !== null &&
      !isRefreshing &&
      (queued === "background" || (pending && paginationEntry?.background === true)),
    SLOW_REFRESH_MS,
  );

  if (!currentFetchKey) {
    return {
      data: null,
      rawRows: null,
      headers: null,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: false,
      neverMaterialized: false,
      paginationRows: null,
      rowsTruncated: false,
      refresh,
      backgroundRefresh,
      queueRefresh,
      isRefreshing: false,
      isSlowRefresh: false,
    };
  }

  const error = errorForKey?.key === currentFetchKey ? errorForKey.message : null;
  const errorKind = errorForKey?.key === currentFetchKey ? errorForKey.kind : null;
  // HEL-2258: a background refresh of an empty table keeps saying it is empty.
  const loading = pending && !paginationEntry?.quiet;
  const isLoading = paginationEntry == null || (loading && rows.length === 0);
  const noData = paginationEntry != null && !loading && rows.length === 0 && !error;
  // HEL-946 Bug C(2) -- defaults to `true` (materialized) before the fetch
  // resolves, so `neverMaterialized` never fires spuriously while loading;
  // `paginationEntry.materialized` only becomes meaningful once `noData` is
  // also true.
  const neverMaterialized = noData && paginationEntry?.materialized === false;
  return {
    data: null,
    rawRows,
    headers,
    isLoading,
    error,
    errorKind,
    noData,
    neverMaterialized,
    paginationRows: rows.length > 0 ? rows : null,
    columns,
    rowsTruncated: paginationEntry?.hasMore ?? false,
    refresh,
    backgroundRefresh,
    queueRefresh,
    isRefreshing,
    isSlowRefresh,
  };
}

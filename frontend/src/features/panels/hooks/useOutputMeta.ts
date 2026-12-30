import { useEffect, useRef, useState } from "react";

import { isAxiosError } from "axios";

import { subscribeOutputRefresh } from "../state/outputFreshness";
import {
  fetchOutputMeta,
  getOutputMetaCached,
  markRefreshDelivered,
  subscribeOutputSchema,
  withSchema,
} from "../state/outputMetaCache";
import type { Output } from "../../pipelines/types/output";
import { useJoinsDashboardReads } from "./dashboardReads";

export interface OutputMetaResult {
  output: Output | null;
  isLoading: boolean;
}

/** Fetches an Output's metadata (`kind`/`config`/`schema`, NOT rows — see
 *  `usePanelData` for rows) via `GET /api/outputs/:id`. An `OutputPanel`
 *  placement carries only `outputId`; rendering it kind-aware (chart vs.
 *  table vs. metric, etc.) requires this separate fetch — see design.md's
 *  "Cycle-1 executor finding". Pass `null` for a non-output panel.
 *
 *  HEL-1392 — results are shared through `outputMetaCache`: concurrent consumers of one Output
 *  issue a single request, and a card remounting while its Output is still retained starts with the
 *  held value (no request, no loading flash). */
export function useOutputMeta(outputId: string | null): OutputMetaResult {
  const [output, setOutput] = useState<Output | null>(
    () => (outputId ? getOutputMetaCached(outputId) : undefined) ?? null,
  );
  const [isLoading, setIsLoading] = useState(() =>
    outputId === null ? false : getOutputMetaCached(outputId) === undefined,
  );

  // HEL-1380 — mirrors the committed state so the effect below can skip queuing an update whose
  // value equals it (React bails out of committing such an update but still re-invokes the
  // component). Synced in an effect declared BEFORE the fetch effect, so the fetch effect reads
  // the state committed for the render that triggered it; never written during render.
  const committed = useRef({ output, isLoading });
  useEffect(() => {
    committed.current = { output, isLoading };
  });

  // HEL-2043 (evaluation-8 CR3): EVERY read of this panel is numbered, the mount read included, so only the newest may set the
  // state (a slow first read landing after a refresh read can no longer put the old config back), failure paths too.
  const latestRead = useRef(0);
  const join = useJoinsDashboardReads();
  useEffect(() => {
    let cancelled = false;
    latestRead.current += 1;
    const mount = latestRead.current;
    if (!outputId) {
      // Resolve asynchronously (not a synchronous setState call inside the
      // effect body) so switching a panel away from an Output still clears
      // a previously-fetched one.
      // Skipped entirely when state already is the cleared state (a null mount).
      if (committed.current.output !== null || committed.current.isLoading) {
        void Promise.resolve().then(() => {
          if (!cancelled) {
            setOutput(null);
            setIsLoading(false);
          }
        });
      }
      return () => {
        cancelled = true;
      };
    }
    // Only queued when not already loading (a cache-miss mount starts loading); a switch from a
    // loaded/absent Output to an uncached one still flips to loading.
    if (getOutputMetaCached(outputId) === undefined && !committed.current.isLoading) {
      void Promise.resolve().then(() => {
        if (!cancelled) setIsLoading(true);
      });
    }
    void fetchOutputMeta(outputId, { join })
      .then((result) => {
        if (!cancelled && mount === latestRead.current) {
          setOutput(result);
          setIsLoading(false);
        }
      })
      .catch(() => {
        if (!cancelled && mount === latestRead.current) {
          setOutput(null);
          setIsLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [outputId, join]);

  // HEL-2043 (skeptic-final-2 CR1): an apply or an Undo changed Outputs; re-read this one without a loading state, keeping what is
  // shown until the answer arrives. Only the newest read may update the panel (an older answer that lands later is dropped), and
  // a read that fails keeps what is shown unless the Output is gone.
  useEffect(() => {
    if (!outputId) return undefined;
    let cancelled = false;
    const unsubscribe = subscribeOutputRefresh(() => {
      latestRead.current += 1;
      const mine = latestRead.current;
      void fetchOutputMeta(outputId, { join })
        .then((result) => {
          if (cancelled || mine !== latestRead.current) return;
          markRefreshDelivered(result);
          setOutput(result);
          setIsLoading(false);
        })
        .catch((err: unknown) => {
          if (cancelled || mine !== latestRead.current) return;
          if (isAxiosError(err) && err.response?.status === 404) {
            setOutput(null);
            setIsLoading(false);
          }
        });
    });
    return () => {
      cancelled = true;
      unsubscribe();
    };
  }, [outputId, join]);

  // HEL-2276 D12: a run changed this Output's columns: take the new schema, and only the schema.
  useEffect(() => {
    if (!outputId) return undefined;
    return subscribeOutputSchema(outputId, (fresh) =>
      setOutput((shown) => (shown?.id === outputId ? withSchema(shown, fresh.schema) : shown)),
    );
  }, [outputId]);

  return { output, isLoading };
}

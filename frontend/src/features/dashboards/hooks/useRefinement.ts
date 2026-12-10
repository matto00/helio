import { useEffect, useState } from "react";

import { postRefinement, RefinementRequestError } from "../services/refinementService";
import type { AuthoringErrorKind } from "../types/authoring";
import type { RefinementResult, RefinementTarget } from "../types/refinement";

export interface UseRefinementOptions {
  target: RefinementTarget;
  message: string;
  active: boolean;
  /** design.md D3 — omitted for a fresh turn 1 (behaves exactly as before this field existed); set
   *  to a prior turn's returned `RefinementResult.conversationId` to continue refining the same
   *  target. The server owns history/the working patch set entirely — this hook never re-sends
   *  either. */
  conversationId?: string;
  /** HEL-2032: change it to re-send the SAME message (the dialog's banner retry): the effect below depends on it. */
  attempt?: number;
}

export interface RefinementState {
  /** True for the duration of the buffered `POST /api/refinements` call. */
  loading: boolean;
  /** Set once a successful response lands. */
  result: RefinementResult | null;
  /** Set once a failed response (or a connection failure) lands. */
  error: string | null;
  /** Mirrors `useDashboardAuthoringStream`'s `errorKind` (HEL-401 design.md D1) — `null` for a
   *  failure outside the four defined categories, or a connection-level failure that never reached
   *  the server. */
  errorKind: AuthoringErrorKind | null;
  /** True when the failure is transient, so re-sending the same message can succeed (HEL-2032). */
  errorRetryable: boolean;
}

const INITIAL_STATE: RefinementState = {
  loading: false,
  result: null,
  error: null,
  errorKind: null,
  errorRetryable: false,
};

/** Buffered (no SSE) request/response state for `POST /api/refinements` (HEL-411) — mirrors
 *  `useDashboardAuthoringStream`'s shape (options in, terminal state out, one attempt per
 *  `active`/`target`/`message`/`conversationId` change) minus the SSE connection/parsing machinery
 *  (design.md Non-Goals — the new endpoint is buffered only): fires `postRefinement` once when
 *  `active` flips true, and resolves straight to a terminal `result`/`error` — no intermediate
 *  progress/status state to track. */
export function useRefinement({
  target,
  message,
  active,
  conversationId,
  attempt = 0,
}: UseRefinementOptions): RefinementState {
  const [state, setState] = useState<RefinementState>(INITIAL_STATE);

  useEffect(() => {
    if (!active) {
      return;
    }

    let unmounted = false;
    setState({ ...INITIAL_STATE, loading: true });

    postRefinement({ target, message, conversationId })
      .then((result) => {
        if (!unmounted) setState({ ...INITIAL_STATE, result });
      })
      .catch((err) => {
        if (unmounted) return;
        if (err instanceof RefinementRequestError) {
          setState({
            ...INITIAL_STATE,
            error: err.message,
            errorKind: err.kind,
            errorRetryable: err.retryable,
          });
        } else {
          setState({ ...INITIAL_STATE, error: "Connection failed", errorRetryable: true });
        }
      });

    return () => {
      unmounted = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [active, target.kind, target.id, message, conversationId, attempt]);

  return state;
}

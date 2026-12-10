import { useEffect, useRef, useState } from "react";

import { useRefinement } from "./useRefinement";
import { REFINEMENT_CONVERSATION_ID_PREFIX } from "../state/refinementConversationIds";
import { fetchAuthoringConversation } from "../services/authoringService";
import { summarizeRefinementPatchSet } from "../utils/refinementSummary";
import type { AuthoringDisplayTurn, AuthoringErrorKind } from "../types/authoring";
import type { PatchSet } from "../../patchSets/types/patchSet";

export type RefinementPhase = "idle" | "loading" | "error";

export interface RefinementConversation {
  phase: RefinementPhase;
  message: string;
  setMessage: (message: string) => void;
  thread: AuthoringDisplayTurn[];
  latestPatchSet: PatchSet | null;
  error: string | null;
  errorKind: AuthoringErrorKind | null;
  errorRetryable: boolean;
  /** Sends the trimmed message as the next turn; a no-op while a turn is pending or the message is empty. */
  submit: () => void;
  /** Re-sends the last submitted message (the banner retry). */
  retry: () => void;
  /** Forgets the stored conversation and starts a fresh one (also clears the field). */
  startNew: () => void;
  /** The "Review & apply" hand-off bookkeeping: forgets the stored conversation and the local thread, returns the patch set. */
  takeForReview: () => PatchSet | null;
  /** Clears the field and any pending or failed turn; the thread is kept (resuming a draft on reopen is intended). */
  reset: () => void;
}

/** The per-dashboard "Refine with AI" conversation (HEL-411 design.md D4/D6), moved out of the dialog component unchanged in
 *  behaviour: `conversationId` persisted to `sessionStorage` keyed per dashboard (a conversation is only valid against the
 *  dashboard it was grounded in), rehydrated on every open, reset on a dashboard switch. Nothing here navigates or applies. */
export function useRefinementConversation(
  dashboardId: string,
  open: boolean,
): RefinementConversation {
  const storageKey = `${REFINEMENT_CONVERSATION_ID_PREFIX}${dashboardId}`;
  // Tells "the target dashboard just changed" apart from "open toggled": ONE effect, so a fresh mount rehydrates once, not twice.
  const prevDashboardIdRef = useRef(dashboardId);

  const [message, setMessage] = useState("");
  const [submittedMessage, setSubmittedMessage] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [conversationId, setConversationId] = useState<string | null>(null);
  const [thread, setThread] = useState<AuthoringDisplayTurn[]>([]);
  const [latestPatchSet, setLatestPatchSet] = useState<PatchSet | null>(null);

  const { result, error, errorKind, errorRetryable } = useRefinement({
    target: { kind: "dashboard", id: dashboardId },
    message: submittedMessage ?? "",
    active: submittedMessage !== null,
    conversationId: conversationId ?? undefined,
    attempt,
  });

  // Gate on submittedMessage first: the hook resets its error only at the START of the next attempt, so once the field is
  // back to idle the previous attempt's stale error must not be read.
  const phase: RefinementPhase =
    submittedMessage === null ? "idle" : error !== null ? "error" : "loading";

  function rehydrateFromStorage() {
    const storedId = window.sessionStorage.getItem(storageKey);
    if (!storedId) return;
    fetchAuthoringConversation(storedId)
      .then((view) => {
        if (view && view.latestPatchSet) {
          setConversationId(view.conversationId);
          setThread(view.displayTurns);
          setLatestPatchSet(view.latestPatchSet);
        } else {
          // A stale/foreign/other-flow id degrades to a fresh conversation, never an inline error.
          window.sessionStorage.removeItem(storageKey);
        }
      })
      .catch(() => window.sessionStorage.removeItem(storageKey));
  }

  useEffect(() => {
    const dashboardChanged = prevDashboardIdRef.current !== dashboardId;
    prevDashboardIdRef.current = dashboardId;
    if (dashboardChanged) {
      setMessage("");
      setSubmittedMessage(null);
      setConversationId(null);
      setThread([]);
      setLatestPatchSet(null);
    }
    if (open) rehydrateFromStorage();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, dashboardId]);

  // Terminal success: append the turn and re-open the input for a follow-up; never navigates.
  useEffect(() => {
    if (!result) return;
    setThread((prev) => [
      ...prev,
      { role: "user", text: submittedMessage ?? "" },
      { role: "assistant", text: summarizeRefinementPatchSet(result.patchSet) },
    ]);
    setLatestPatchSet(result.patchSet);
    setConversationId(result.conversationId);
    window.sessionStorage.setItem(storageKey, result.conversationId);
    setMessage("");
    setSubmittedMessage(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [result]);

  function forgetConversation() {
    window.sessionStorage.removeItem(storageKey);
    setThread([]);
    setLatestPatchSet(null);
    setConversationId(null);
  }

  return {
    phase,
    message,
    setMessage,
    thread,
    latestPatchSet,
    error,
    errorKind,
    errorRetryable,
    submit() {
      const trimmed = message.trim();
      if (trimmed.length === 0 || phase === "loading") return;
      setSubmittedMessage(trimmed);
      setAttempt((n) => n + 1);
    },
    retry() {
      if (submittedMessage !== null && phase === "error") setAttempt((n) => n + 1);
    },
    startNew() {
      forgetConversation();
      setMessage("");
      setSubmittedMessage(null);
    },
    takeForReview() {
      const patchSet = latestPatchSet;
      if (patchSet) forgetConversation();
      return patchSet;
    },
    reset() {
      setMessage("");
      setSubmittedMessage(null);
    },
  };
}

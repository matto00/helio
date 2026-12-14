import { isAxiosError } from "axios";

import { getConversation } from "../services/assistantConversationsService";
import type { AssistantConversationDetail } from "../types";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";

// HEL-2038 D5 — cut-off recovery for `POST /:id/converse`. A converse is one request that returns only when the whole
// tool loop has finished. The server (and Cloud Run in front of it) can end that request while the turn keeps
// running and is saved under its idempotency key; the client must then ASK for the saved turn, never re-send it.

/** The `code` of the server's own cut-off answer (`schemas/assistant/converse-timeout-response.schema.json`). */
export const ConverseTimeoutCode = "CONVERSE_TIMEOUT";
/** Client-side rejection codes of the `converse` thunk after a cut-off (`MessageComposer` switches on them). */
export const ConverseRecoveryExpiredCode = "CONVERSE_RECOVERY_EXPIRED";
export const ConverseUnreachableCode = "CONVERSE_UNREACHABLE";
/** The session ended while polling: every caller ignores it (no error text, nothing dispatched). */
export const SessionChangedCode = "SESSION_CHANGED";

/** What a converse request is doing for one conversation: waiting on the response, or (cut off) polling for the
 *  saved reply. */
export type ConverseInFlightPhase = "sending" | "recovering";

export type SavedTurnResult =
  | { kind: "saved"; detail: AssistantConversationDetail }
  | { kind: "expired" }
  | { kind: "unreachable" }
  | { kind: "session-changed" };

/** Polling window after the cut-off: the converse timeout is 270 s, so a turn that is still running 300 s after the
 *  cut-off has outlived anything this route can promise (a longer one is streaming's job, HEL-721). */
export const RecoveryWindowMs = 300_000;
export const PollIntervalMs = 3_000;
/** Consecutive poll failures with no HTTP status (the browser cannot reach the server) before giving up. */
export const MaxConsecutiveNetworkFailures = 5;

export interface AwaitSavedTurnOptions {
  windowMs?: number;
  intervalMs?: number;
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
}

/** True when the request ended without the turn's own answer: no response at all (the browser's bare "Network
 *  Error", which is also how a cross-origin response without CORS headers looks), a 504 from the platform, or the
 *  server's own `503 CONVERSE_TIMEOUT`. A 503 with any other body (assistant not configured) is a real failure. */
export function isCutOff(err: unknown): boolean {
  if (!isAxiosError(err)) return false;
  if (err.response === undefined) return true;
  const { status, data } = err.response;
  if (status === 504) return true;
  return status === 503 && (data as { code?: unknown } | undefined)?.code === ConverseTimeoutCode;
}

// HEL-703 design.md D9 — the CONVERSE thunk's rejectValue widens from a plain `string` (every
// other thunk keeps that string contract) to this small object so `MessageComposer` can switch on
// `code` (`TIER_FORBIDDEN` / `CHAT_LIMIT_REACHED`) instead of string-matching a message.
// `code`/`limit` mirror the backend's `TierErrorResponse` wire shape verbatim.
export interface ConverseErrorPayload {
  code?: string;
  message: string;
  limit?: number;
}

export function extractConverseError(err: unknown): ConverseErrorPayload {
  if (isAxiosError(err)) {
    const data = err.response?.data as Record<string, unknown> | undefined;
    const code = typeof data?.code === "string" ? data.code : undefined;
    const limit = typeof data?.limit === "number" ? data.limit : undefined;
    const message =
      (typeof data?.message === "string" && data.message) ||
      (typeof data?.error === "string" && data.error) ||
      undefined;
    if (code !== undefined || message !== undefined) {
      return { code, message: message ?? "Failed to send message.", limit };
    }
  }
  if (err instanceof Error && err.message) return { message: err.message };
  return { message: "Failed to send message." };
}

/** HEL-2038 D7 — the user-facing copy for each client rejection code. None of it suggests re-sending: a same-key
 *  re-send while the turn still runs misses the server's replay check and is charged again (HEL-721's race). */
export const ConverseRecoveryCopy = {
  expired:
    "The assistant is taking longer than expected. If it finishes, the reply will appear when you reopen this conversation.",
  unreachable:
    "We couldn't reach Helio to check on this reply. Check your connection, then reopen this conversation.",
  generic: "Something went wrong sending this message. Try again.",
  working: "The assistant is still working…",
};

/** The rejection payload of a recovery that did not find the saved turn (`SavedTurnResult` minus `saved`). */
export function recoveryFailure(kind: Exclude<SavedTurnResult["kind"], "saved">): {
  code: string;
  message: string;
} {
  switch (kind) {
    case "expired":
      return { code: ConverseRecoveryExpiredCode, message: ConverseRecoveryCopy.expired };
    case "unreachable":
      return { code: ConverseUnreachableCode, message: ConverseRecoveryCopy.unreachable };
    case "session-changed":
      return { code: SessionChangedCode, message: "" };
  }
}

const defaultSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/** Polls `GET /:id` every 3 s until the conversation's `lastIdempotencyKey` is `idempotencyKey` (the turn landed), the
 *  window ends, the session changes, or the server cannot be reached. Never sends the message again and never charges. */
export async function awaitSavedTurn(
  id: string,
  idempotencyKey: string,
  options: AwaitSavedTurnOptions = {},
): Promise<SavedTurnResult> {
  const {
    windowMs = RecoveryWindowMs,
    intervalMs = PollIntervalMs,
    now = Date.now,
    sleep = defaultSleep,
  } = options;
  const startEpoch = getSessionEpoch();
  const startedAt = now();
  let networkFailures = 0;

  for (;;) {
    await sleep(intervalMs);
    if (getSessionEpoch() !== startEpoch) return { kind: "session-changed" };
    if (now() - startedAt > windowMs) return { kind: "expired" };
    try {
      const detail = await getConversation(id);
      if (getSessionEpoch() !== startEpoch) return { kind: "session-changed" };
      networkFailures = 0;
      if (detail.lastIdempotencyKey === idempotencyKey) return { kind: "saved", detail };
    } catch (err: unknown) {
      if (getSessionEpoch() !== startEpoch) return { kind: "session-changed" };
      const status = isAxiosError(err) ? err.response?.status : undefined;
      if (status === 401 || status === 403 || status === 404) return { kind: "unreachable" };
      if (status === undefined) {
        networkFailures += 1;
        if (networkFailures >= MaxConsecutiveNetworkFailures) return { kind: "unreachable" };
      }
    }
  }
}

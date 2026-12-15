import { isAxiosError } from "axios";

import type { User } from "../types/user";

/**
 * HEL-1577: the retry loop behind `rehydrateAuth` (design.md D1). Only a `401` answers "signed out"; a `429`, `408`,
 * `5xx`, network error or timeout is retried with bounded, jittered backoff; anything else gives up as "unavailable".
 * The loop never touches the store: it returns what it found, and the thunk decides what to dispatch.
 */

/** At most this many requests per check. */
export const MAX_ATTEMPTS = 5;
/** Backoff before attempt 2, 3, 4, 5; each wait is half fixed, half random ("equal jitter"). */
export const BACKOFF_MS: readonly number[] = [1000, 2000, 4000, 8000];
/** Random extra on top of a server-given `Retry-After`, so tabs that were limited together do not return together. */
export const RETRY_AFTER_JITTER_MS = 3000;
/** No wait may end later than this after the check started (covers the longest `Retry-After` of 60 s plus jitter). */
export const MAX_TOTAL_WAIT_MS = 75_000;

export type SessionCheckResult =
  | { kind: "user"; user: User }
  | { kind: "signedOut" }
  | { kind: "unavailable" }
  | { kind: "superseded" };

export interface SessionCheckDeps {
  request: () => Promise<User>;
  /** True once something else (a sign-in, an MFA challenge, a sign-out) has decided the session; the loop then stops. */
  isSuperseded: () => boolean;
  /** Test seams; default to the real clock and timers. */
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
}

type Verdict =
  | { retry: false; result: SessionCheckResult }
  | { retry: true; retryAfterMs: number | null };

function isRetryableNetworkCode(code: string | undefined): boolean {
  return code === "ERR_NETWORK" || code === "ECONNABORTED" || code === "ETIMEDOUT";
}

/** Whole, non-negative seconds only: an HTTP date, a negative or a fractional value falls back to backoff. */
export function parseRetryAfterMs(raw: unknown): number | null {
  if (typeof raw !== "string" && typeof raw !== "number") return null;
  const text = String(raw).trim();
  if (!/^\d+$/.test(text)) return null;
  const seconds = Number(text);
  return Number.isSafeInteger(seconds) ? seconds * 1000 : null;
}

function judge(error: unknown): Verdict {
  if (!isAxiosError(error)) return { retry: false, result: { kind: "unavailable" } };
  const response = error.response;
  if (response === undefined) {
    return isRetryableNetworkCode(error.code)
      ? { retry: true, retryAfterMs: null }
      : { retry: false, result: { kind: "unavailable" } };
  }
  if (response.status === 401) return { retry: false, result: { kind: "signedOut" } };
  if (response.status === 429 || response.status === 408 || response.status >= 500) {
    const headers = response.headers as Record<string, unknown> | undefined;
    return { retry: true, retryAfterMs: parseRetryAfterMs(headers?.["retry-after"]) };
  }
  return { retry: false, result: { kind: "unavailable" } };
}

function waitBeforeAttempt(attempt: number, retryAfterMs: number | null): number {
  if (retryAfterMs !== null) return retryAfterMs + Math.random() * RETRY_AFTER_JITTER_MS;
  const base = BACKOFF_MS[Math.min(attempt - 1, BACKOFF_MS.length - 1)];
  return base / 2 + (Math.random() * base) / 2;
}

const realSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

export async function runSessionCheck(deps: SessionCheckDeps): Promise<SessionCheckResult> {
  const now = deps.now ?? Date.now;
  const sleep = deps.sleep ?? realSleep;
  const startedAt = now();
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt += 1) {
    let verdict: Verdict;
    try {
      const user = await deps.request();
      return deps.isSuperseded() ? { kind: "superseded" } : { kind: "user", user };
    } catch (error) {
      verdict = judge(error);
    }
    if (deps.isSuperseded()) return { kind: "superseded" };
    if (!verdict.retry) return verdict.result;
    if (attempt === MAX_ATTEMPTS) break;
    const wait = waitBeforeAttempt(attempt, verdict.retryAfterMs);
    if (now() - startedAt + wait > MAX_TOTAL_WAIT_MS) break;
    await sleep(wait);
    if (deps.isSuperseded()) return { kind: "superseded" };
  }
  return { kind: "unavailable" };
}

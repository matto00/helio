/**
 * One request attempt and its seams (HEL-1913: split out of `httpClient.ts`): the time
 * limit and invocation-cancel handling (HEL-1163, HEL-1911), the cancellable 429 wait and
 * the error-body read. Plain functions over the client's `deps`; no client state.
 */

import { HelioApiError, HelioBodyReadError, HelioTimeoutError } from "./httpErrors.js";

export const CANCELLED_MESSAGE = "tool invocation cancelled while waiting for the Helio backend";

export interface ErrorBody {
  message?: unknown;
  code?: unknown;
}

/** The request shape `dispatch` builds. Spelled structurally rather than as
 *  `RequestInit` for the same reason the `dispatch` doc gives: the DOM-only
 *  type names aren't declared as globals under this package's `lib`, so naming
 *  them trips `no-undef` even though `fetch` accepts this structurally. */
export interface HelioRequestInit {
  method: string;
  headers: Record<string, string>;
  body?: string | FormData;
  /** Aborted by the client on timeout or invocation cancel (HEL-1163). */
  signal?: AbortSignal;
}

/** Seams for tests: the real `fetch` and a real timer in production. */
export interface HelioHttpClientDeps {
  fetchImpl: (url: string, init: HelioRequestInit) => Promise<Response>;
  /** `signal`, when given, lets a real timer be cleared on abort; a fake may ignore it
   *  (`dispatch` races the wait against the signal itself). */
  sleep: (ms: number, signal?: AbortSignal) => Promise<void>;
  warn: (message: string) => void;
  /** Starts a timer for `ms`; returns a function that clears it. A test injects a manual one. */
  startTimer: (ms: number, onFire: () => void) => () => void;
}

/** One request attempt bounded by the time limit and the invocation signal (HEL-1163): the
 *  fetch and the body read both race the abort, so a stalled socket or a fake that ignores its
 *  signal still ends. The timer and the listener are released on every path. Reads a non-2xx
 *  body (except 401's) or a non-204 2xx body exactly once (a real body is single-use). */
export async function attemptOnce(
  deps: HelioHttpClientDeps,
  displayBaseUrl: string,
  url: string,
  init: HelioRequestInit,
  timeoutSeconds: number,
  invocationSignal: AbortSignal | undefined,
): Promise<{ response: Response; errorBody?: ErrorBody; successText?: string }> {
  const controller = new AbortController();
  let abortError: HelioApiError | undefined;
  let rejectAborted: (error: HelioApiError) => void = () => {};
  const aborted = new Promise<never>((_resolve, reject) => {
    rejectAborted = reject;
  });
  aborted.catch(() => undefined);
  const abortWith = (error: HelioApiError) => {
    if (abortError) return; // the first reason wins
    abortError = error;
    rejectAborted(error);
    controller.abort();
  };
  const onCancel = () => abortWith(new HelioApiError(0, url, CANCELLED_MESSAGE));
  const clearTimer = deps.startTimer(timeoutSeconds * 1_000, () =>
    abortWith(new HelioTimeoutError(url, timeoutSeconds, init.method)),
  );
  invocationSignal?.addEventListener("abort", onCancel, { once: true });
  const guard = <R>(work: Promise<R>): Promise<R> => Promise.race([work, aborted]);
  try {
    let response: Response;
    try {
      response = await guard(deps.fetchImpl(url, { ...init, signal: controller.signal }));
    } catch (cause) {
      // Network-level failure (backend down, DNS, connection refused).
      throw new HelioApiError(
        0,
        url,
        `Could not reach the Helio API at ${displayBaseUrl}. Check HELIO_API_BASE_URL and your network connection; for a local backend, check that it is running. (${String(
          (cause as Error)?.message ?? cause,
        )})`,
      );
    }
    if (response.status === 401 || response.status === 204) return { response };
    if (!response.ok) return { response, errorBody: await guard(readErrorBody(response)) };
    try {
      return { response, successText: await guard(response.text()) };
    } catch (cause) {
      // Our own timeout/cancel keeps its error; any other failure of the 2xx read is a broken answer.
      if (abortError) throw abortError;
      throw new HelioBodyReadError(response.status, url, init.method, response.statusText, cause);
    }
  } catch (error) {
    if (abortError) throw abortError;
    throw error;
  } finally {
    clearTimer();
    invocationSignal?.removeEventListener("abort", onCancel);
  }
}

/** Sleep `delay` ms; resolves `true` if `signal` aborted first (the wait stops at once and
 *  the abort listener is always removed, so retries never accumulate listeners). */
export async function sleepUnlessAborted(
  deps: HelioHttpClientDeps,
  delay: number,
  signal: AbortSignal | undefined,
): Promise<boolean> {
  if (!signal) {
    await deps.sleep(delay);
    return false;
  }
  // One listener on the invocation signal forwards to a private controller, which both
  // stops a real timer (via the sleep seam) and ends the race for fakes that ignore it.
  const inner = new AbortController();
  const cancelled = new Promise<true>((resolve) =>
    inner.signal.addEventListener("abort", () => resolve(true), { once: true }),
  );
  const onAbort = () => inner.abort();
  signal.addEventListener("abort", onAbort, { once: true });
  try {
    return await Promise.race([
      deps.sleep(delay, inner.signal).then(() => signal.aborted),
      cancelled,
    ]);
  } finally {
    signal.removeEventListener("abort", onAbort);
  }
}

/** Parse a non-2xx body as JSON; `undefined` when it isn't JSON. */
async function readErrorBody(response: Response): Promise<ErrorBody | undefined> {
  try {
    return (await response.json()) as ErrorBody;
  } catch {
    return undefined; // non-JSON body
  }
}

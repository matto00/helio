/**
 * Thin typed HTTP client over the Helio REST API.
 *
 * Mirrors the conventions of `frontend/src/services/httpClient.ts`:
 * - a single client instance carries the `Authorization: Bearer <token>`
 *   default header (there, `setAuthToken`; here, the PAT from config);
 * - a 401 is treated as a distinct, actionable condition rather than a generic
 *   failure (there, the interceptor clears auth + redirects to /login; here —
 *   with no UI to redirect — we throw a typed `HelioAuthError` carrying a
 *   remediation message so the MCP tool surfaces "your PAT is invalid/revoked"
 *   instead of an opaque 401).
 *
 * A 429 is the one status this client retries (HEL-495). The total time spent sleeping
 * is capped at `RATE_LIMIT_WAIT_BUDGET_MS` (HEL-1349), half the MCP SDK's default 60s
 * request timeout; a wait that would not fit (or exhausted retries) throws
 * `HelioRateLimitError` carrying the server's retry-after, so the caller gets an
 * actionable `isError` result instead of an opaque -32001 timeout. The budget is
 * per tool invocation (HEL-1381): `createServer` runs every tool/resource handler inside
 * `runWithRateLimitScope`, so all HTTP requests one invocation makes share one budget
 * (the SDK's 60s clock covers the whole call, not each request) and the invocation's abort
 * signal cuts a wait short. Outside a scope (scripts, e2e) each request has its own
 * budget, as before. The backend's
 * rate-limiting directive budgets `RATE_LIMIT_REQUESTS_PER_WINDOW` requests per
 * PAT per fixed window and refuses the overflow with a `Retry-After`
 * delta-seconds header. Agent-driven runs are bursty by nature — helio-news
 * creates a source + pipeline + run + panel + bind for every panel on every
 * board — so without this a long run dies partway through on a condition that
 * resolves itself in seconds. Retrying is safe even for writes: a rate-limited
 * request is refused by the directive *before* the route runs, so nothing was
 * created to duplicate.
 *
 * One 429 is NOT retried (HEL-1205): `CHAT_LIMIT_REACHED`, the beta-tier daily
 * chat/authoring cap. It is an answer from the route (after the rate limiter),
 * carries no `Retry-After`, and will not clear for hours, so backing off 15s
 * and re-sending only delays the same refusal. It is surfaced immediately.
 * Denied attempts are never charged, so a retry would not double-count, only waste time.
 *
 * Deliberately dependency-light: uses the Node built-in `fetch` (Node >= 18)
 * rather than axios, so the wrapper stays thin and the package has no runtime
 * HTTP dependency to pin.
 */

import { AsyncLocalStorage } from "node:async_hooks";
import { DEFAULT_API_TIMEOUT_SECONDS, type HelioConfig } from "./config.js";
import {
  buildRequestUrl,
  HelioRequestUrlError,
  maskUrlUserinfo,
  scrubUrlUserinfo,
} from "./requestUrl.js";
import type { DashboardResponse } from "./types.js";

export { HelioRequestUrlError };

/** Base error for any non-2xx Helio response. */
export class HelioApiError extends Error {
  constructor(
    readonly status: number,
    url: string,
    message: string,
    /** The parsed JSON body of a non-2xx response (HEL-1524), when it had one. */
    readonly body?: unknown,
  ) {
    // The one chokepoint (HEL-1904): every subclass, `err.url` consumer and embedded fetch TypeError
    // text is covered here, so no userinfo of the configured base URL reaches a message or a tool result.
    super(scrubUrlUserinfo(message, url));
    this.url = maskUrlUserinfo(url);
    this.name = "HelioApiError";
  }
  /** The request URL with any userinfo masked. */
  readonly url: string;
}

/** 409 from a dashboard layout write whose body carries the server's current dashboard
 *  (HEL-1457/HEL-1524): the layout moved since the caller read it. `current` is that dashboard
 *  (with its newer `layoutVersion`); `expectedLayoutVersion` is the precondition that was sent,
 *  or `null` when none was (a server-side retry budget miss). */
export class HelioLayoutConflictError extends HelioApiError {
  constructor(
    url: string,
    message: string,
    readonly current: DashboardResponse,
    readonly expectedLayoutVersion: number | null,
  ) {
    super(409, url, message, { dashboard: current });
    this.name = "HelioLayoutConflictError";
  }
}

/** 401 specifically — the PAT is missing/expired/revoked. */
export class HelioAuthError extends HelioApiError {
  /** `hint` replaces the stdio remediation text; only the HTTP entry point supplies one. */
  constructor(url: string, hint?: string) {
    super(
      401,
      url,
      hint ??
        "Unauthorized (401): the Helio PAT was rejected. It may be revoked, " +
          "expired, or wrong. Mint a fresh token via POST /api/tokens and update HELIO_PAT.",
    );
    this.name = "HelioAuthError";
  }
}

/** 429 specifically (HEL-1349) — the request stayed rate limited past the wait budget or
 *  the retry attempts. `retryAfterSeconds` is the server's own `Retry-After` from the
 *  last 429 when it sent a usable one, else `undefined`. */
export class HelioRateLimitError extends HelioApiError {
  constructor(
    url: string,
    message: string,
    readonly retryAfterSeconds: number | undefined,
  ) {
    super(429, url, message);
    this.name = "HelioRateLimitError";
  }
}

/** An attempt that got no answer within the time limit (HEL-1163). Status 0: no HTTP answer
 *  arrived. The message names the limit and the request path, never the base URL. */
export class HelioTimeoutError extends HelioApiError {
  constructor(
    url: string,
    readonly timeoutSeconds: number,
    method: string,
  ) {
    super(
      0,
      url,
      `Timed out after ${timeoutSeconds}s waiting for the Helio backend to answer ${method} ${pathOf(url)}`,
    );
    this.name = "HelioTimeoutError";
  }
}

/** A 2xx answer whose body read broke (connection reset, or closed before the declared length) for a
 *  reason other than our own timeout or cancel. `status` is the response status. The message names the
 *  method and request path, never the base URL; the cause text is appended (undici keeps the useful
 *  detail, e.g. `other side closed`, on the nested cause). Not retried: a POST may already be applied. */
export class HelioBodyReadError extends HelioApiError {
  constructor(status: number, url: string, method: string, statusText: string, cause: unknown) {
    super(
      status,
      url,
      `${status} ${statusText}: the connection broke while reading the Helio backend's answer to ${method} ${pathOf(url)} (${describeCause(cause)})`,
    );
    this.name = "HelioBodyReadError";
  }
}

function describeCause(cause: unknown): string {
  const outer = cause as { message?: unknown; cause?: unknown } | undefined;
  const parts: string[] = [String(outer?.message ?? cause)];
  const inner = outer?.cause as { message?: unknown; code?: unknown } | undefined;
  if (inner && typeof inner === "object") {
    const innerMessage = typeof inner.message === "string" ? inner.message : undefined;
    if (innerMessage) parts.push(innerMessage);
    if (typeof inner.code === "string" && !innerMessage?.includes(inner.code))
      parts.push(inner.code);
  }
  return parts.join(": ");
}

function pathOf(url: string): string {
  try {
    return new URL(url).pathname;
  } catch {
    return "(unknown path)";
  }
}

/** Floor for the calls that can legitimately run long: ask, refinements, the synchronous pipeline
 *  run and the CSV content upload. A request's timeout is max(configured, this); never less than
 *  either. Every other call keeps the configured timeout. */
export const LONG_REQUEST_TIMEOUT_SECONDS = 120;

/** Max total time one request spends sleeping across all its 429 retries. Half of the
 *  MCP SDK's default request timeout (60s), leaving the rest for the HTTP round trips
 *  themselves; guarded against the installed SDK by `httpClient.test.ts`. */
export const RATE_LIMIT_WAIT_BUDGET_MS = 30_000;

interface RateLimitScope {
  /** Cumulative milliseconds slept on 429 waits so far in this scope. */
  waitedMs: number;
  /** The invocation's abort signal (the SDK's `extra.signal`), if any. */
  signal: AbortSignal | undefined;
}

const rateLimitScope = new AsyncLocalStorage<RateLimitScope>();

/** Run `fn` (one MCP tool invocation or resource read) with a single 429 wait budget shared
 *  by every `HelioHttpClient` request made in its async continuation, and `signal` (when
 *  given) cancelling any 429 wait. Requests made outside a scope keep a per-request budget. */
export function runWithRateLimitScope<T>(signal: AbortSignal | undefined, fn: () => T): T {
  return rateLimitScope.run({ waitedMs: 0, signal }, fn);
}

/** True when called inside `runWithRateLimitScope` (a guard seam: `server.scope.test.ts`). */
export function isInRateLimitScope(): boolean {
  return rateLimitScope.getStore() !== undefined;
}

/** Max retries after the initial attempt before a 429 is surfaced to the caller. */
const MAX_RATE_LIMIT_RETRIES = 5;
/** Backoff when a 429 arrives without a usable `Retry-After`: 1s, 2s, 4s, … */
const BASE_BACKOFF_MS = 1_000;

const CANCELLED_MESSAGE = "tool invocation cancelled while waiting for the Helio backend";

const CANCELLED_NOTE = "tool invocation cancelled while waiting out the rate limit";

/** `TierErrorResponse.code` values the tier gate (HEL-703/HEL-1205) answers with. */
const CHAT_LIMIT_REACHED = "CHAT_LIMIT_REACHED";
const TIER_FORBIDDEN = "TIER_FORBIDDEN";

interface ErrorBody {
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

/** Per-call options for a request. */
export interface HelioRequestOptions {
  /** Raises the time limit to at least this many seconds (never lowers a larger configured one). */
  minTimeoutSeconds?: number;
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

const defaultDeps: HelioHttpClientDeps = {
  fetchImpl: (url, init) => fetch(url, init),
  sleep: (ms, signal) =>
    new Promise((resolve) => {
      const onAbort = () => {
        clearTimeout(timer);
        resolve();
      };
      const timer = setTimeout(() => {
        signal?.removeEventListener("abort", onAbort);
        resolve();
      }, ms);
      signal?.addEventListener("abort", onAbort, { once: true });
    }),
  warn: (message: string) => console.error(message),
  startTimer: (ms, onFire) => {
    const timer = setTimeout(onFire, ms);
    timer.unref?.();
    return () => clearTimeout(timer);
  },
};

export class HelioHttpClient {
  private readonly baseUrl: string;
  /** `baseUrl` with any userinfo masked: the only form that may be printed (HEL-1904). */
  private readonly displayBaseUrl: string;
  private readonly authHeader: string;
  private readonly authErrorHint: string | undefined;
  private readonly deps: HelioHttpClientDeps;
  private readonly timeoutSeconds: number;

  constructor(config: HelioConfig, deps: Partial<HelioHttpClientDeps> = {}) {
    this.baseUrl = config.baseUrl;
    this.displayBaseUrl = maskUrlUserinfo(config.baseUrl);
    this.authHeader = `Bearer ${config.pat}`;
    this.authErrorHint = config.authErrorHint;
    this.timeoutSeconds = config.requestTimeoutSeconds ?? DEFAULT_API_TIMEOUT_SECONDS;
    this.deps = { ...defaultDeps, ...deps };
  }

  /** GET `path` (relative, e.g. `/api/dashboards`) and parse the JSON body as `T`. */
  get<T>(path: string, query?: Record<string, string | number | undefined>): Promise<T> {
    return this.send<T>("GET", path, undefined, query);
  }

  /** POST a JSON body to `path` and parse the JSON response as `T`. */
  post<T>(
    path: string,
    body?: unknown,
    query?: Record<string, string | number | undefined>,
    options?: HelioRequestOptions,
  ): Promise<T> {
    return this.send<T>("POST", path, body, query, options);
  }

  /** PATCH a JSON body to `path` and parse the JSON response as `T`. */
  patch<T>(path: string, body?: unknown): Promise<T> {
    return this.send<T>("PATCH", path, body);
  }

  /** PUT a JSON body to `path` and parse the JSON response as `T` (HEL-363,
   *  first caller: `PUT /api/dashboards/:id/contents`). */
  put<T>(path: string, body?: unknown): Promise<T> {
    return this.send<T>("PUT", path, body);
  }

  /** DELETE `path`. Helio's delete endpoints answer `204 No Content`, so the
   *  response body is empty — `dispatch` returns `undefined` for a 204 rather
   *  than trying to `JSON.parse("")`. Callers default `T` to `void`. `query`
   *  (HEL-1081) mirrors `get`'s signature — `DELETE /api/data-sources/:id/rows/:rowId`
   *  reads its `updatedAt` precondition from the query string, not the body. */
  delete<T = void>(path: string, query?: Record<string, string | number | undefined>): Promise<T> {
    return this.send<T>("DELETE", path, undefined, query);
  }

  /** POST a `multipart/form-data` body (e.g. CSV upload) to `path` and parse
   *  the JSON response as `T`. `Content-Type` (with its boundary) is set by
   *  `fetch` itself when the body is a `FormData` instance — never set it
   *  manually, or the boundary will be missing and the backend's multipart
   *  unmarshaller will fail to parse the parts. */
  async postMultipart<T>(path: string, form: FormData, options?: HelioRequestOptions): Promise<T> {
    const url = buildRequestUrl(this.baseUrl, path);
    const headers: Record<string, string> = {
      Authorization: this.authHeader,
      Accept: "application/json",
    };
    return this.dispatch<T>(url, { method: "POST", headers, body: form }, options);
  }

  // `async`: a URL-building refusal is a rejected promise, never a synchronous throw (HEL-1161).
  private async send<T>(
    method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE",
    path: string,
    body?: unknown,
    query?: Record<string, string | number | undefined>,
    options?: HelioRequestOptions,
  ): Promise<T> {
    const url = buildRequestUrl(this.baseUrl, path, query);
    const headers: Record<string, string> = {
      Authorization: this.authHeader,
      Accept: "application/json",
    };
    if (body !== undefined) headers["Content-Type"] = "application/json";

    return this.dispatch<T>(
      url,
      {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
      },
      options,
    );
  }

  /** Shared request/response handling for both JSON and multipart bodies.
   *  `body` is typed as `string | FormData` (a JSON string or a multipart
   *  form) rather than the DOM-only `BodyInit`/`RequestInit` type names, which
   *  aren't declared as global values under this package's `lib` (they're
   *  TS-only ambient interfaces, so referencing them by name trips `no-undef`
   *  even though `fetch`'s own signature accepts this structurally). */
  private async dispatch<T>(
    url: string,
    init: HelioRequestInit,
    options?: HelioRequestOptions,
  ): Promise<T> {
    // Inside a tool invocation the budget is the invocation's; otherwise this request's own.
    const budget: RateLimitScope = rateLimitScope.getStore() ?? { waitedMs: 0, signal: undefined };
    const timeoutSeconds = Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0);
    for (let attempt = 0; ; attempt++) {
      // A cancelled invocation must not send a request: it may be a write.
      if (budget.signal?.aborted) throw new HelioApiError(0, url, CANCELLED_MESSAGE);
      const { response, errorBody, successText } = await this.attemptOnce(
        url,
        init,
        timeoutSeconds,
        budget.signal,
      );

      if (response.status === 401) {
        // Release the unread body without waiting on it: a cancel that never settles must not hang.
        try {
          void Promise.resolve(response.body?.cancel()).catch(() => undefined);
        } catch {
          // best effort
        }
        throw new HelioAuthError(url, this.authErrorHint);
      }
      if (response.status === 429 && errorBody?.code === CHAT_LIMIT_REACHED) {
        throw new HelioApiError(429, url, this.describeError(response, errorBody));
      }
      // Throttled: wait out the window and re-send, but only while the request's
      // cumulative wait stays inside the budget and attempts remain. Only 429 is
      // retried — every other non-2xx is a real answer about the request itself and
      // would fail identically a second time.
      if (response.status === 429) {
        const retryAfterSeconds = this.retryAfterSeconds(response);
        const delay =
          retryAfterSeconds !== undefined
            ? retryAfterSeconds * 1_000
            : BASE_BACKOFF_MS * 2 ** attempt;
        // Never sleep less than the server asked (a clamped wait would just be refused
        // again): a wait that does not fit the remaining budget is surfaced at once.
        if (
          attempt >= MAX_RATE_LIMIT_RETRIES ||
          budget.waitedMs + delay > RATE_LIMIT_WAIT_BUDGET_MS
        ) {
          throw this.rateLimitError(url, response, errorBody, retryAfterSeconds);
        }
        if (budget.signal?.aborted) {
          throw this.rateLimitError(url, response, errorBody, retryAfterSeconds, CANCELLED_NOTE);
        }
        // stderr, never stdout: stdout is the MCP stdio transport's JSON-RPC
        // channel and a stray line there corrupts the session. Logged because a
        // silent retry is indistinguishable from a slow backend — the 2026-08
        // news outage went three days undiagnosed for exactly that reason.
        this.deps.warn(
          `helio-mcp: 429 rate limited on ${init.method} ${maskUrlUserinfo(url)}; ` +
            `retrying in ${delay}ms (attempt ${attempt + 1}/${MAX_RATE_LIMIT_RETRIES})`,
        );
        budget.waitedMs += delay;
        if (await this.sleepUnlessAborted(delay, budget.signal)) {
          throw this.rateLimitError(url, response, errorBody, retryAfterSeconds, CANCELLED_NOTE);
        }
        continue;
      }
      if (!response.ok) {
        throw new HelioApiError(
          response.status,
          url,
          this.describeError(response, errorBody),
          errorBody,
        );
      }
      // 204 No Content (e.g. some DELETEs) — return undefined as T.
      if (response.status === 204) return undefined as T;
      if (successText === undefined || successText.trim() === "") return undefined as T;
      try {
        return JSON.parse(successText) as T;
      } catch {
        // The body is never echoed: a proxy's HTML page is noise and may be large.
        const contentType = response.headers?.get("content-type") ?? "none";
        throw new HelioApiError(
          response.status,
          url,
          `${response.status} ${response.statusText}: the Helio backend answered with a body that is not JSON (content-type: ${contentType})`,
        );
      }
    }
  }

  /** One request attempt bounded by the time limit and the invocation signal (HEL-1163): the
   *  fetch and the body read both race the abort, so a stalled socket or a fake that ignores its
   *  signal still ends. The timer and the listener are released on every path. Reads a non-2xx
   *  body (except 401's) or a non-204 2xx body exactly once (a real body is single-use). */
  private async attemptOnce(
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
    const clearTimer = this.deps.startTimer(timeoutSeconds * 1_000, () =>
      abortWith(new HelioTimeoutError(url, timeoutSeconds, init.method)),
    );
    invocationSignal?.addEventListener("abort", onCancel, { once: true });
    const guard = <R>(work: Promise<R>): Promise<R> => Promise.race([work, aborted]);
    try {
      let response: Response;
      try {
        response = await guard(this.deps.fetchImpl(url, { ...init, signal: controller.signal }));
      } catch (cause) {
        // Network-level failure (backend down, DNS, connection refused).
        throw new HelioApiError(
          0,
          url,
          `Could not reach the Helio backend at ${this.displayBaseUrl}. Is it running? (${String(
            (cause as Error)?.message ?? cause,
          )})`,
        );
      }
      if (response.status === 401 || response.status === 204) return { response };
      if (!response.ok) return { response, errorBody: await guard(this.readErrorBody(response)) };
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
  private async sleepUnlessAborted(
    delay: number,
    signal: AbortSignal | undefined,
  ): Promise<boolean> {
    if (!signal) {
      await this.deps.sleep(delay);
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
        this.deps.sleep(delay, inner.signal).then(() => signal.aborted),
        cancelled,
      ]);
    } finally {
      signal.removeEventListener("abort", onAbort);
    }
  }

  /** The server's `Retry-After` as a non-negative integer of delta-seconds (RFC 9110),
   *  or `undefined` for anything else: absent, blank, whitespace, hex, negative,
   *  fractional, non-numeric or the HTTP-date form (the caller then backs off
   *  exponentially). */
  private retryAfterSeconds(response: Response): number | undefined {
    const header = response.headers?.get("Retry-After");
    if (header === null || header === undefined || !/^[0-9]+$/.test(header)) return undefined;
    const seconds = Number(header);
    return Number.isFinite(seconds) ? seconds : undefined;
  }

  /** The error for a 429 that stayed throttled past the wait budget or the retry cap.
   *  The message is a contract: `scripts/rateLimitRetry.ts` parses `retry after <N>s`. */
  private rateLimitError(
    url: string,
    response: Response,
    body: ErrorBody | undefined,
    retryAfterSeconds: number | undefined,
    note?: string,
  ): HelioRateLimitError {
    const advice =
      retryAfterSeconds !== undefined
        ? `retry after ${retryAfterSeconds}s`
        : "the backend sent no retry-after, retry later";
    return new HelioRateLimitError(
      url,
      `429 Too Many Requests: rate limited by the Helio backend${note ? ` (${note})` : ""}; ${advice} ` +
        `(${this.describeError(response, body)})`,
      retryAfterSeconds,
    );
  }

  /** Parse a non-2xx body as JSON; `undefined` when it isn't JSON. */
  private async readErrorBody(response: Response): Promise<ErrorBody | undefined> {
    try {
      return (await response.json()) as ErrorBody;
    } catch {
      return undefined; // non-JSON body
    }
  }

  /** Extract the backend's `{ "message": ... }` error body when present. A tier-gate
   *  `code` (`TIER_FORBIDDEN`/`CHAT_LIMIT_REACHED`, HEL-1205) is appended so an agent sees
   *  which refusal it got, not just prose. */
  private describeError(response: Response, body: ErrorBody | undefined): string {
    const fallback = `${response.status} ${response.statusText}`;
    if (body && typeof body.message === "string") {
      const tierCode =
        body.code === CHAT_LIMIT_REACHED || body.code === TIER_FORBIDDEN ? ` [${body.code}]` : "";
      return `${fallback}${tierCode}: ${body.message}`;
    }
    return fallback;
  }
}

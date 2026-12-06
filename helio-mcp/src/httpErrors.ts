/**
 * The Helio HTTP error classes (HEL-1913: split out of `httpClient.ts`, which re-exports
 * every one of them, so importers are unchanged). `HelioApiError` is the one chokepoint
 * that keeps base-URL userinfo out of every message and `url` (HEL-1904).
 */

import { maskUrlUserinfo, scrubUrlUserinfo } from "./requestUrl.js";
import type { DashboardResponse } from "./types.js";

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
          "expired, or wrong. Create a fresh token in Helio Settings (signed in) and update HELIO_PAT.",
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

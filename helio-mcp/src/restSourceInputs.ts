/** HEL-1013: how a REST source pages, mirroring the backend's `RestPagination` and `schemas/sources`'s
 *  `RestPagination` (one variant per style). `maxRequests` is 1..100, default 20. Forward exactly what was
 *  authored: the backend validates and rejects an unknown key inside this object. */
export type RestPaginationInput =
  | { style: "link"; maxRequests?: number }
  | { style: "next_url"; nextUrlPath: string; maxRequests?: number }
  | { style: "cursor"; cursorPath: string; cursorParam: string; maxRequests?: number }
  | {
      style: "page";
      pageParam?: string;
      startPage?: number;
      pageSizeParam?: string;
      pageSize?: number;
      maxRequests?: number;
    }
  | {
      style: "offset";
      limit: number;
      offsetParam?: string;
      limitParam?: string;
      maxRequests?: number;
    };

/** HEL-597: how a REST source copes with a rate-limited API, mirroring the backend's `RestRateLimit` and
 *  `schemas/sources`'s `RestRateLimit`. Every field is optional (an absent object means the backend defaults); the
 *  backend validates the bounds and rejects an unknown key inside this object. */
export interface RestRateLimitInput {
  /** Retries of a 429 (and of a 503 when `retryOn503`), 0..10, default 3; 0 disables retrying. */
  maxRetries?: number;
  /** Total seconds waited across one request's retries, 1..120, default 60. */
  maxWaitSeconds?: number;
  /** Also retry HTTP 503; default false. */
  retryOn503?: boolean;
  /** Minimum milliseconds between the starts of one read's requests (a client-side throttle), 0..60000, default 0. */
  minIntervalMs?: number;
}

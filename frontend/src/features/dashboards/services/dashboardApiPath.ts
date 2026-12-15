// HEL-2135: the one builder of `/api/dashboards/:id/...` request paths. A request for a missing dashboard id (`undefined`,
// `null`, empty, or the strings `"undefined"` / `"null"`, which an id already stringified upstream becomes) is refused here,
// before any request exists. The service functions that call it are async, so the throw reaches their callers as a
// rejection and each caller's existing error handling applies. A lint selector (eslint.config.cjs) reports a raw
// `/api/dashboards/${...}` template anywhere else.

export class MissingDashboardIdError extends Error {
  constructor(received: unknown) {
    super(
      `Missing dashboard id (received ${describe(received)}): no dashboard-scoped request was sent`,
    );
    this.name = "MissingDashboardIdError";
  }
}

function describe(value: unknown): string {
  return typeof value === "string" ? JSON.stringify(value) : String(value);
}

/** True for a string that can name a dashboard: not empty and not the text of a missing value. */
export function isRealDashboardId(value: unknown): value is string {
  return typeof value === "string" && value !== "" && value !== "undefined" && value !== "null";
}

/** `/api/dashboards/<id>/<segments...>`, each part URL-encoded. Throws `MissingDashboardIdError` for a missing id. */
export function dashboardApiPath(dashboardId: unknown, ...segments: string[]): string {
  if (!isRealDashboardId(dashboardId)) throw new MissingDashboardIdError(dashboardId);
  const tail = segments.map((segment) => `/${encodeURIComponent(segment)}`).join("");
  // eslint-disable-next-line no-restricted-syntax -- the one place a dashboard-scoped path is assembled; it is passed to httpClient by the callers
  return `/api/dashboards/${encodeURIComponent(dashboardId)}${tail}`;
}

import { apiOrigin } from "../config/apiOrigin";

// HEL-2117: the ONE builder of a browser-side (non-axios) API URL. In prod the SPA (Firebase Hosting) and the API
// (Cloud Run) are different origins with no `/api` rewrite, so a root-relative `/api/...` asks the SPA host and gets the
// HTML shell. This imports only `config/apiOrigin` (never `httpClient`/axios) so the landing bundle stays axios-free.

/** `<API origin>/api/...` (root-relative when no API base is configured, as in dev and e2e). */
export function apiUrl(path: `/api/${string}`): string {
  return `${apiOrigin()}${path}`;
}

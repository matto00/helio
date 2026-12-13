import { apiUrl } from "./apiUrl";

// HEL-2104: the ONE builder of an upload image URL. In prod the SPA (Firebase Hosting) and the API (Cloud Run) are
// different origins with no `/api` rewrite, so a root-relative `/api/uploads/image/<id>` asks the SPA host and gets the
// HTML shell. Every client-built upload URL goes through here and targets `API_BASE_URL` (empty in dev/e2e, where the
// Vite proxy serves `/api` same-origin and the URL stays root-relative).

// eslint-disable-next-line no-restricted-syntax -- HEL-2117: prefix matched against stored URLs and joined by apiUrl()
const UPLOADS_PATH_PREFIX = "/api/uploads/image/";
const HELIO_IMAGE_PREFIX = "helio://uploads/image/";

// A resolved upload id is a single safe path segment: no slashes, no `.`/`..` traversal, no query/hash.
const SAFE_ID = /^[A-Za-z0-9._-]+$/;

function isSafeId(id: string): boolean {
  return SAFE_ID.test(id) && id !== "." && id !== "..";
}

/** `<API origin>/api/uploads/image/<id>` (root-relative when no API base is configured). */
export function uploadImageUrl(uploadId: string): string {
  return apiUrl(`${UPLOADS_PATH_PREFIX}${uploadId}`);
}

/**
 * Resolve an upload reference to the API origin: exactly a root-relative `/api/uploads/image/<id>` path or a
 * `helio://uploads/image/<id>` ref (safe single-segment `<id>`). Anything else is returned unchanged.
 */
export function resolveUploadImageUrl(url: string): string {
  for (const prefix of [UPLOADS_PATH_PREFIX, HELIO_IMAGE_PREFIX]) {
    if (url.startsWith(prefix)) {
      const id = url.slice(prefix.length);
      if (isSafeId(id)) return uploadImageUrl(id);
    }
  }
  return url;
}

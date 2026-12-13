// URL transform for markdown-embedded asset references (HEL-245).
//
// Markdown authors reference uploaded images with a stable
// `helio://uploads/image/<id>` scheme. react-markdown v10's default
// `urlTransform` strips unknown protocols (so a bare `helio://` URL would
// resolve to an empty `src`), so we intercept that one scheme and rewrite it
// to the uploads route on the API origin, delegating every other URL to
// react-markdown's own `defaultUrlTransform`.

import { defaultUrlTransform } from "react-markdown";

import { resolveUploadImageUrl } from "../../../services/uploadImageUrl";

/**
 * Resolve a markdown URL for rendering.
 *
 * - `helio://uploads/image/<id>` or a literal `/api/uploads/image/<id>` with a
 *   safe single-segment `<id>` → `<API origin>/api/uploads/image/<id>`
 *   (HEL-2104: the SPA and the API are different origins in prod; root-relative
 *   when no API base is configured).
 * - Any other `helio://` URL (or an unsafe id) → delegated to
 *   `defaultUrlTransform`, which strips the unknown protocol.
 * - Every other URL → delegated to `defaultUrlTransform` unchanged.
 *
 * Applies to links and images alike — a `helio://` link resolves to the same
 * asset as the equivalent image ref, which is intended.
 */
export function resolveMarkdownUrl(url: string): string {
  const resolved = resolveUploadImageUrl(url);
  return resolved === url ? defaultUrlTransform(url) : resolved;
}

/**
 * Runtime configuration, resolved once from the environment.
 *
 * - `HELIO_API_BASE_URL` — base URL of a Helio backend
 *   (default `https://api.helioapp.dev`, the production API).
 * - `HELIO_PAT` — a Personal Access Token (`helio_pat_…`) minted via
 *   `POST /api/tokens` with a session, i.e. in Settings (HEL-148 Phase 1; a PAT cannot mint one, HEL-1858). Required; we fail fast with a clear
 *   message when it is absent so the server never starts half-authenticated.
 */

import { stripTrailingSlashes } from "./requestUrl.js";

export interface HelioConfig {
  readonly baseUrl: string;
  readonly pat: string;
  /** HTTP mode only: replaces the stdio 401 remediation text (which tells the user to edit
   *  `HELIO_PAT`, meaningless for a remote connector). Never set by `loadConfig`. */
  readonly authErrorHint?: string;
  /** Per-attempt time limit in seconds (HEL-1163); absent means 30. */
  readonly requestTimeoutSeconds?: number;
}

/** The production Helio API, targeted when `HELIO_API_BASE_URL` is unset so `npx -y helio-mcp` needs only
 *  `HELIO_PAT` (HEL-1561). Local development sets `HELIO_API_BASE_URL=http://localhost:8080`. */
export const DEFAULT_BASE_URL = "https://api.helioapp.dev";
const PAT_PREFIX = "helio_pat_";

/** The authority of a raw URL string, exactly as WHATWG parsing sees it for a special scheme: everything
 *  after the first `:`, minus a leading run of `/` and `\` (possibly none, e.g. `http:@h`), up to the
 *  first `/`, `\`, `?` or `#`. Used only to spot an `@` that `URL` hides when userinfo is empty. The input
 *  must already have the ASCII tabs and newlines the parser removes taken out (HEL-1935). */
function rawAuthority(raw: string): string {
  const afterScheme = raw.slice(raw.indexOf(":") + 1).replace(/^[/\\]+/, "");
  const end = afterScheme.search(/[/\\?#]/);
  return end === -1 ? afterScheme : afterScheme.slice(0, end);
}

/** The server-side `HELIO_API_BASE_URL` rule, shared by `loadConfig` and `loadHttpConfig`: an absolute
 *  `http:`/`https:` URL with no userinfo (not even an empty `@`) and no query or fragment; returned with
 *  trailing slashes stripped. The message names the variable and the offending part only, never the
 *  value (HEL-1917: it would carry the userinfo). */
export function validateApiBaseUrl(raw: string): string {
  const expected = "e.g. https://helio.example or https://host/helio";
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error(`HELIO_API_BASE_URL must be an absolute http(s) URL, ${expected}.`);
  }
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new Error(
      `HELIO_API_BASE_URL must be an absolute http(s) URL, ${expected} (its scheme is "${url.protocol}").`,
    );
  }
  // The raw `@` check catches empty userinfo (`https://@h`), which `URL` reports as empty fields; the
  // parsed-field check is belt-and-braces for the non-empty forms.
  // The parser removes every ASCII tab and newline before splitting the authority, so the raw scan must too
  // (`https:/\t/@h`).
  const parsedText = raw.trim().replace(/[\t\n\r]/g, "");
  if (url.username !== "" || url.password !== "" || rawAuthority(parsedText).includes("@")) {
    throw new Error(
      `HELIO_API_BASE_URL must not contain userinfo (a user name or password before "@"), ${expected}.`,
    );
  }
  // `?`/`#` on the raw value: `new URL("https://h/?")` reports an empty `search`.
  if (/[?#]/.test(raw)) {
    const part = raw.includes("?") ? "a query string" : "a fragment";
    throw new Error(`HELIO_API_BASE_URL must not contain ${part}, ${expected}.`);
  }
  return stripTrailingSlashes(raw);
}

export const DEFAULT_API_TIMEOUT_SECONDS = 30;

/** `HELIO_API_TIMEOUT_SECONDS` (HEL-1163), shared by `loadConfig` and `loadHttpConfig`: an integer
 *  from 1 to 300, default 30; blank is unset. The message names the variable, never the value. */
export function parseApiTimeoutSeconds(env: Record<string, string | undefined>): number {
  const raw = env.HELIO_API_TIMEOUT_SECONDS?.trim();
  if (raw === undefined || raw === "") return DEFAULT_API_TIMEOUT_SECONDS;
  const message = "HELIO_API_TIMEOUT_SECONDS must be an integer from 1 to 300.";
  if (!/^\d+$/.test(raw)) throw new Error(message);
  const seconds = Number(raw);
  if (seconds < 1 || seconds > 300) throw new Error(message);
  return seconds;
}

/** Read + validate config, or throw a message suitable for printing to stderr. */
export function loadConfig(env: Record<string, string | undefined> = process.env): HelioConfig {
  const baseUrl = validateApiBaseUrl(env.HELIO_API_BASE_URL?.trim() || DEFAULT_BASE_URL);

  const pat = env.HELIO_PAT?.trim();
  if (!pat) {
    throw new Error(
      "HELIO_PAT is not set. Mint a Personal Access Token with " +
        "`POST /api/tokens` while signed in (Settings, or see helio-mcp/README.md) and export it, e.g.\n" +
        "  export HELIO_PAT=helio_pat_xxxxxxxx",
    );
  }
  if (!pat.startsWith(PAT_PREFIX)) {
    throw new Error(
      `HELIO_PAT does not look like a Helio token (expected a "${PAT_PREFIX}" prefix). ` +
        "Re-check the value you exported.",
    );
  }

  return { baseUrl, pat, requestTimeoutSeconds: parseApiTimeoutSeconds(env) };
}

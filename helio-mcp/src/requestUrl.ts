/**
 * The one place a base URL and a request path are joined (HEL-1160 origin check, HEL-1161 prefix check).
 * `requestPathGuard.test.ts` fails when any other module builds a request URL by joining strings.
 */

/** A request path or base URL that would send the request somewhere other than the configured API. */
export class HelioRequestUrlError extends Error {
  override readonly name = "HelioRequestUrlError";
  constructor(
    readonly path: string,
    reason: string,
  ) {
    super(`Refusing request path ${JSON.stringify(path)}: ${reason}`);
  }
}

/** `s` without its trailing `/` characters. Linear and regex-free: a `/\/+$/` replace is quadratic on a
 *  long run of slashes followed by another character (CodeQL js/polynomial-redos). */
export function stripTrailingSlashes(s: string): string {
  let end = s.length;
  while (end > 0 && s.charCodeAt(end - 1) === 47) end--;
  return s.slice(0, end);
}

/** True when `path` holds a backslash, an ASCII control character or a space. WHATWG URL parsing
 *  strips tab/newline and reads `\` as `/` for http(s), so these could turn `/\evil.example/x` into a
 *  same-origin path; no legitimate request path contains one (`pathSegment` encodes ids). */
function hasForbiddenCharacter(path: string): boolean {
  for (let i = 0; i < path.length; i++) {
    const code = path.charCodeAt(i);
    if (code === 0x5c || code <= 0x20 || code === 0x7f) return true;
  }
  return false;
}

/** `baseUrl` + `path` (+ `query`) as an absolute URL beneath the base's origin and path prefix, or a
 *  `HelioRequestUrlError`. A base with and without a trailing slash gives the same URL. */
export function buildRequestUrl(
  baseUrl: string,
  path: string,
  query?: Record<string, string | number | undefined>,
): string {
  if (path.startsWith("//")) {
    throw new HelioRequestUrlError(path, "a protocol-relative path is not allowed");
  }
  if (hasForbiddenCharacter(path)) {
    throw new HelioRequestUrlError(
      path,
      "a path may not contain a backslash, a control character or a space",
    );
  }
  let base: URL;
  try {
    // `?` and `#` are checked on the raw value: `new URL("https://h/?")` reports an empty `search`.
    if (/[?#]/.test(baseUrl)) throw new Error("query or fragment");
    base = new URL(`${stripTrailingSlashes(baseUrl)}/`);
  } catch {
    throw new HelioRequestUrlError(path, "the API base URL is not an absolute http(s) URL");
  }
  if (base.protocol !== "http:" && base.protocol !== "https:") {
    throw new HelioRequestUrlError(path, "the API base URL is not an absolute http(s) URL");
  }
  // Resolve the BARE path (one leading `/` removed), never `"./" + path`: under `./` a path such as
  // `/https://evil.example/x` would resolve same-origin inside the prefix and be sent, making the
  // origin check unreachable.
  const url = new URL(path.startsWith("/") ? path.slice(1) : path, base);
  if (url.origin !== base.origin) {
    throw new HelioRequestUrlError(path, `it resolves to ${url.origin}, not ${base.origin}`);
  }
  if (!url.pathname.startsWith(base.pathname)) {
    throw new HelioRequestUrlError(path, `it resolves outside the base path ${base.pathname}`);
  }
  if (query) {
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined) url.searchParams.set(key, String(value));
    }
  }
  return url.toString();
}

/** `raw` parsed as a URL when it carries a username or password, else `undefined` (not a URL, or none). */
function parseWithUserinfo(raw: string): URL | undefined {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return undefined;
  }
  return url.username === "" && url.password === "" ? undefined : url;
}

/** `raw` with any username and password replaced by `***`, for stderr lines and error text (HEL-1904).
 *  Parses rather than scans, so every form the WHATWG parser reads as userinfo is masked. A value that is
 *  not a URL (a relative request path) or has no userinfo is returned verbatim. A URL with userinfo comes
 *  back in serialized form: `scheme://***@host[:port]/path?query#fragment`. Idempotent. */
export function maskUrlUserinfo(raw: string): string {
  const url = parseWithUserinfo(raw);
  if (!url) return raw;
  return `${url.protocol}//***@${url.host}${url.pathname}${url.search}${url.hash}`;
}

/** `text` with the serialized userinfo of `url` (`user:pw@`, `user@` or `:pw@`, `@` included) replaced
 *  by `***@`. Never the bare username, which could mangle unrelated text. No-op when `url` is not a URL
 *  or has no userinfo. */
export function scrubUrlUserinfo(text: string, url: string): string {
  const parsed = parseWithUserinfo(url);
  if (!parsed) return text;
  const { username, password } = parsed;
  const needle = `${username}${password === "" ? "" : `:${password}`}@`;
  return text.split(needle).join("***@");
}

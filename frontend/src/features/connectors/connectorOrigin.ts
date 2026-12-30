// HEL-2274: which address a Connector's credential is sent to. These only decide what the edit
// form shows; the server decides what is accepted.

const IPV4 = /^\d+\.\d+\.\d+\.\d+$/;
/** The host of a web address as typed: after the scheme and any user info, before the port. */
const WRITTEN_HOST = /^[a-z][a-z0-9+.-]*:[/\\]*(?:[^/\\?#]*@)?([^/\\?#:@]+)/i;

/** The origin of `url` (`"null"` for one that has none), `null` when it does not parse. */
function parseOrigin(url: string): string | null {
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    return null;
  }
  const { protocol, hostname, port, origin } = parsed;
  if (origin === "null" || !IPV4.test(hostname)) return origin;
  // `URL` rewrites a numeric host (`010.0.0.1` becomes `8.0.0.1`); the server keeps it as written.
  const written = WRITTEN_HOST.exec(url.trim())?.[1].toLowerCase();
  if (written === undefined || written === hostname || !readsAs(written, hostname)) return origin;
  return `${protocol}//${written}${port === "" ? "" : `:${port}`}`;
}

/** Guards the pattern above: the text taken as the host must be the one `URL` read. */
function readsAs(written: string, hostname: string): boolean {
  try {
    return new URL(`http://${written}`).hostname === hostname;
  } catch {
    return false;
  }
}

/** True when both parse and share scheme, host and port: the server needs the secret again for anything else. */
export function sameOrigin(stored: string, next: string): boolean {
  const origin = parseOrigin(stored);
  return origin !== null && origin === parseOrigin(next.trim());
}

/** The origin a secret will be sent to; the whole text when it does not parse. */
export function originOf(url: string): string {
  return parseOrigin(url) ?? url;
}

/** True when `typed` is a web address on another origin than `stored`; half-typed text is not. */
export function isAnotherOrigin(stored: string, typed: string): boolean {
  const origin = parseOrigin(typed.trim());
  return origin !== null && origin !== "null" && !sameOrigin(stored, typed);
}

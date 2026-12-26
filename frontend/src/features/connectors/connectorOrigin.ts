// HEL-2274: which address a Connector's credential is sent to. These only decide what the edit
// form shows; the server decides what is accepted.

/** True when both parse and share scheme, host and port: the server needs the secret again for anything else. */
export function sameOrigin(stored: string, next: string): boolean {
  try {
    return new URL(stored).origin === new URL(next.trim()).origin;
  } catch {
    return false;
  }
}

/** The origin a secret will be sent to; the whole text when it does not parse. */
export function originOf(url: string): string {
  try {
    return new URL(url).origin;
  } catch {
    return url;
  }
}

/** True when `typed` is a web address on another origin than `stored`; half-typed text is not. */
export function isAnotherOrigin(stored: string, typed: string): boolean {
  try {
    return new URL(typed.trim()).origin !== "null" && !sameOrigin(stored, typed);
  } catch {
    return false;
  }
}

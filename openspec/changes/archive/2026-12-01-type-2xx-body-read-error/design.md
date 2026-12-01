## Context

`HelioHttpClient.attemptOnce` (helio-mcp/src/httpClient.ts) races the fetch and the body read
against an internal `aborted` promise that rejects with our own timeout/cancel error. Its outer
`catch (error) { if (abortError) throw abortError; throw error; }` rethrows any other rejection
unchanged. The fetch call itself already maps a non-abort rejection to a typed "Could not reach the
Helio backend" `HelioApiError(0, ...)`; the 2xx body read (`guard(response.text())`) has no such
mapping, so an undici `TypeError: terminated` (cause `SocketError: other side closed` or
`ECONNRESET`) escapes with no status and no URL.

`HelioApiError`'s constructor is the single userinfo chokepoint (HEL-1904): it masks `url` via
`maskUrlUserinfo` and scrubs the message via `scrubUrlUserinfo(message, url)`.

## Goals / Non-Goals

**Goals:** type the broken 2xx body read; keep own-abort precedence; no userinfo leak; red-first
proof against a real socket.

**Non-Goals:** splitting httpClient.ts (HEL-1913); retrying the request; changing the non-2xx
`readErrorBody` path (it already swallows any read failure into `undefined`, so the caller gets a
typed `HelioApiError` with the status); any backend/frontend change; MCP deploy.

## Decisions

1. **A dedicated subclass `HelioBodyReadError extends HelioApiError`** (constructor
   `(status, url, method, statusText, cause)`), mirroring `HelioTimeoutError`. A subclass lets a
   caller `instanceof`-distinguish "the answer was cut off" from other API errors, and inherits the
   HEL-1904 masking for free because it goes through `super(status, url, message)`. Message shape:
   `` `${status} ${statusText}: the connection broke while reading the Helio backend's answer to ${method} ${pathOf(url)} (${causeText})` ``
   where `causeText` is the cause's `message` plus, when present, `cause.cause.message`, and its
   `.code` only when that nested message does not already contain the code (no `ECONNRESET: ECONNRESET`)
   (undici puts the useful detail, e.g. `other side closed` / `ECONNRESET`, on the nested cause).
   Path only, never the full URL or base URL, matching `HelioTimeoutError`. `pathOf` already exists.
   *Alternative rejected:* plain `HelioApiError` — works but is not distinguishable by type, and
   the ticket asks for a typed error.
2. **Map at the read site, after the own-abort check.** Wrap only the 2xx read:
   `try { successText = await guard(response.text()) } catch (cause) { if (abortError) throw abortError; throw new HelioBodyReadError(...) }`.
   When our timer/cancel fires, `guard` rejects with `abortError` (and the aborted fetch body also
   rejects with an AbortError); both must keep mapping to the existing timeout/cancel errors. The
   existing OUTER `catch (error) { if (abortError) throw abortError; ... }` is what actually
   guarantees that precedence: it restores the own-abort error even if the inner catch threw
   `HelioBodyReadError`. The inner check is kept as defence-in-depth so the inner catch is locally
   correct on its own; both checks stay. *Alternative rejected:* mapping in the outer
   catch for "anything not ours" — that would also swallow genuine programming errors from other
   statements in the try block and attribute them to the network.
3. **No retry.** Same reasoning as every non-429 outcome: a POST may already have been applied.
4. **Userinfo proof without a real userinfo fetch.** Node's real `fetch` refuses a URL with
   userinfo, so the leak test uses a `fetchImpl` wrapper that strips userinfo before delegating to
   real `fetch` against the reset server, and (separately) a fake whose body stream errors with a
   message embedding the full userinfo URL; assert neither `err.url` nor `err.message` contains the
   username/password.

## Test plan (red-first, C12)

New test file `helio-mcp/src/httpClient.bodyRead.test.ts` with a real `node:http` server on
127.0.0.1:0 and the real global `fetch` as `fetchImpl` (real timers or a long timeout):
- reset mid-body: write 200 headers with `content-length: 1000`, write a partial chunk, flush, then
  `res.socket.resetAndDestroy()` (true RST);
- early close: same headers, partial chunk, then `res.socket.end()` (FIN before declared length);
- each asserts `instanceof HelioBodyReadError`, `instanceof HelioApiError`, `status === 200`,
  `url` equals the request URL, message contains the method and path and not the base origin's
  userinfo; and that fetch was called exactly once (no retry);
- userinfo: as Decision 4;
- regressions: own timeout during a stalled 2xx body read still yields `HelioTimeoutError`; own
  cancel during the body read still yields the cancellation error (both may reuse the existing fake
  patterns in `httpClient.timeout.test.ts`; at least one should use the real server stalling).
The reset and early-close tests (whose real undici cause text, `terminated` / `other side closed` /
`read ECONNRESET`, carries no URL) also assert the message names the path but does NOT contain the
origin (no `127.0.0.1:<port>`, no `://`); the spec requires the message to name the request path,
never the base URL or origin, apart from cause text. The userinfo-fake test does NOT assert "no
origin": its cause legitimately carries the URL, which the chokepoint masks to `scheme://***@host`.
It asserts the FORBIDDEN needles on BOTH `err.url` and `err.message`. The strip-userinfo wrapper
variant (real fetch, URL-free cause) proves only `err.url` masking; the fake variant carries the
message-scrub proof.

The userinfo test reuses `userinfoRedaction.test.ts`'s fixtures and FORBIDDEN needles, including the
fixture whose password the URL serializer re-encodes, and embeds the URL in the serialized form
`fetchImpl` actually receives. Do not paste Node's fetch refusal text verbatim (it contains a word
the backend `CredentialSurfaceEnumerationSpec` greps for); paraphrase as "userinfo".

Red run: each test must fail on its own assertion, not at TypeScript compile time. Either land the
bare `HelioBodyReadError` class first with no mapping, or have the red tests assert
`instanceof HelioApiError` / `status` / `name` before the class exists. Commit the red run as `.txt`
before the mapping.

Mutations to prove (each recorded red, then restored):
- (a) drop the mapping (raw TypeError returns) -> reset and early-close tests red;
- (b) remove `if (abortError) throw abortError` from BOTH the inner and the outer catch ->
  own-timeout and own-cancel regression tests red (both become `HelioBodyReadError` status 200,
  probed in skeptic-design-3). Removing only one of the two checks leaves the tests green (the
  other check restores the error), so that is not recorded as proof;
- (c1) build the message from the full `url` instead of `pathOf(url)` -> the "no origin in the
  message" assertion red (note: a full-URL message alone would NOT trip the userinfo test, because
  the `HelioApiError` constructor scrubs it; that is why (c1) is killed by the origin assertion);
- (c2) disable the chokepoint: make `scrubUrlUserinfo` (and `maskUrlUserinfo`) in
  `helio-mcp/src/requestUrl.ts` return their input unchanged -> the userinfo-fake test red on its
  `err.message` assertion (not only `err.url`), proving the message-scrub path is exercised. Also
  run (c2') no-op `scrubUrlUserinfo` alone (mask left intact) and confirm the message assertion
  goes red on its own.

## Risks / Trade-offs

- undici error text varies by Node version; tests assert type/status/path, never the exact cause
  text.
- Avoid the word "credential" in new code and prose (backend `CredentialSurfaceEnumerationSpec`
  greps helio-mcp/src for it); say "userinfo".

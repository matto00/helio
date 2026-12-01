## Context

See proposal.md (Why). Sites on main d3c82435a where the base URL, or a request URL built from it, reaches output:

| Site | Today |
| --- | --- |
| `index.ts:45` stdio startup line | `helio-mcp: targeting ${config.baseUrl}` (raw) |
| `httpClient.ts:~457` network failure | `Could not reach the Helio backend at ${this.baseUrl}. Is it running? (${cause.message})` |
| same, cause text | Node 22 `fetch` throws `TypeError: Request cannot be constructed from a URL that includes credentials: <full URL>` (verified locally: the password is in the message) |
| `httpClient.ts:~385` 429 retry warn | `helio-mcp: 429 rate limited on ${method} ${url}` (raw request URL) |
| `HelioApiError.url` (all subclasses) | raw request URL; printed by every `tools/*.ts` handler as `for ${err.url}` and by `layoutConflict.ts` |

Stderr sinks of a `HelioApiError` message (covered by D4/D5, no own change): `context.ts:276`/`:311`,
`unhandledRejectionGuard.ts:29`. Out of scope (dev tooling outside `src`): `helio-mcp/scripts/layoutPreconditionSeam.ts:48`.

Normalization: `buildRequestUrl` returns `new URL(...).toString()`, so the request URL handed to `fetch` (and embedded
in fetch's TypeError) carries SERIALIZED userinfo (`ops:p@ss|w;rd@H.Example` -> `ops:p%40ss%7Cw%3Brd@h.example`),
while `this.baseUrl` and the startup line carry the RAW configured text. The two differ whenever the password has a
character the serializer encodes; each display site must mask the form it actually prints.

Not affected: `HelioTimeoutError` prints only the path (`pathOf`); `HelioRequestUrlError` prints `origin`/`pathname`
(no userinfo); `validateApiBaseUrl` never echoes the value; `oauth/patCheck.ts` prints nothing; `http.ts` prints
`resourceUrl`, not the API base; `oauth/familyClient.ts` prints only `err.name`.

## Goals / Non-Goals

Goals: no username or password of the base URL in any stderr line, error message, `err.url` or tool result.
Non-goals: see proposal.md. Requests themselves are unchanged (the raw URL is still what `fetchImpl` receives).

## Decisions

**D1. One helper, in `requestUrl.ts`, not `config.ts`.** `maskUrlUserinfo(raw: string): string`. `requestUrl.ts` is
already the URL-helper module both `config.ts` (imports `stripTrailingSlashes`) and `httpClient.ts` import, and
`requestPathGuard.test.ts` fails when another module rebuilds request URLs by string joining, so URL string surgery
belongs there. `config.ts` itself needs no change: `validateApiBaseUrl` never echoes the value.
Alternative (helper in `config.ts` next to validation): would make `httpClient.ts` import `config.ts` for a display
concern; rejected.

**D2. Mask, do not drop.** Output is `scheme://***@host[:port]/rest`. Showing `***@` tells an operator that userinfo
is configured (which matters: `fetch` refuses it, so every request fails). AC allows "removed or masked".

**D3. Parse, never scan text.** `maskUrlUserinfo(raw)`: if `new URL(raw)` throws (a relative path such as the
`/api/dashboards/<id>` that `helioApi.ts:292`/`:331` pass as an error url, or any non-URL text), return `raw`
verbatim. If it parses and `username` and `password` are both empty, return `raw` verbatim (so `http://localhost:8080`
gets no trailing slash). Otherwise return a reconstruction from the parsed URL:
`${protocol}//***@${host}${pathname}${search}${hash}`. No raw-text scan exists, so WHATWG oddities the validator
accepts (`https:ops:pw@h/helio`, `https:\\ops:pw@h/helio`, `https:///ops:pw@h/helio`, a literal second `@`) are
handled by the parser itself. Trade-off: a userinfo URL is shown in serialized form (lowercased host, encoded path,
`/` for an empty path); a URL without userinfo is untouched. Path prefix, scheme, host and port stay visible.
`scrubUrlUserinfo(text, url)`: if `url` does not parse or has no userinfo, return `text` unchanged; otherwise replace
every occurrence of the parsed URL's serialized userinfo (`${username}:${password}@`, or `${username}@` / `:${password}@`
when one part is empty) in `text` with `***@`.

**D4. Chokepoint in `HelioApiError`'s constructor.** Its `url` argument is either the request URL actually passed to
`fetch` (serialized by `buildRequestUrl`) or a relative path (no userinfo; returned verbatim, scrub is a no-op). The constructor stores `url` masked and scrubs that URL's userinfo text (`user:password@` /
`user@`, as it appears in the serialized URL, `@` included) out of `message`, replacing it with `***@`. The scrub is a
second exported helper in `requestUrl.ts` (`scrubUrlUserinfo(text, url)`). Every subclass, every `err.url` consumer
and the fetch TypeError text embedded in the network-failure message are covered without touching the tool handlers.
Alternative: mask in each tool handler; rejected (15 sites, easy to miss the next one).

**D5. `httpClient.ts` network-failure and 429 sites.** The client stores a masked copy of the RAW configured base URL
at construction; the network-failure message names that copy (its cause text, which embeds the serialized request
URL, is scrubbed by D4, not by a second scrub here: one layer per form). The 429 warn line prints the masked request
URL. `this.baseUrl` (raw) is still what `buildRequestUrl` uses. With a real Node `fetch`, the 429 and non-2xx paths are
unreachable for a userinfo base (fetch refuses the URL first): their masking is defensive and its tests use a fake
`fetchImpl`; they are not reproductions of a live leak.

**D6. Startup line.** `index.ts` prints `maskUrlUserinfo(config.baseUrl)`.

**D7. Tests (red first, behavioural on main, no compile-only red).** Red tests compile on main (existing exports
only). Two fixtures throughout: plain `https://ops:s3cretPW@h.example:8443/helio` and normalization-sensitive
`https://ops:p@ss|w;rd@H.Example:8443/helio` (raw `p@ss|w;rd`, serialized `p%40ss%7Cw%3Brd`). Every leak assertion
checks that none of `s3cretPW`, `p@ss|w;rd`, `ss|w;rd`, `p%40ss%7Cw%3Brd`, `ops:` appears, and the startup and
network-failure tests assert the exact expected line/message, not only absence.
- `HelioApiError` constructor test (direct): userinfo `url` + a `message` embedding that url; assert both masked.
- `httpClient` network-failure test: fake `fetchImpl` rejecting with a TypeError whose message embeds the URL IT
  RECEIVED, worded neutrally: `Request cannot be constructed from a URL that includes userinfo: ${receivedUrl}`. Only
  the embedded serialized URL is load-bearing for the scrub; the real Node wording (Context table) contains a word the
  backend `CredentialSurfaceEnumerationSpec` forbids, so it is not copied. Splitting that word to dodge the grep, or
  editing the backend allow-list, is forbidden; assert the message names `https://***@h.example:8443/helio` for both fixtures and `err.url`/`String(err)`
  leak nothing.
- `httpClient` 429 test: `warn` captured; same assertions on the warn line and the thrown error's `url`.
- One tool-level test: the network-failure path with fixture 2; the tool result text leaks nothing.
- Startup line: child-process test (pattern `rateLimitedContextProcess.test.ts`, `node --import tsx src/index.ts`,
  stdin closed, bounded timeout) with both fixtures plus `https:///ops:pw@h.example/helio` and a dummy `helio_pat_`
  value; assert the exact masked `targeting` line and no leak. Plus `http://localhost:8080` printed exactly.
- After the red run, GUARD unit tests for `maskUrlUserinfo`/`scrubUrlUserinfo`: user only, password only, user+password,
  `%40`, a literal second `@`, `https:ops:pw@h/x`, `https:/ops:pw@h/x`, `https:\\ops:pw@h/x`, `https:///ops:pw@h/x`, IPv6 host, port, path
  prefix kept, query kept, no userinfo verbatim, relative path `/api/dashboards/abc@x` verbatim and scrub no-op,
  idempotent on an already masked URL (`helioApi.ts:1605` re-wraps a masked `err.url`).
- Mutations, each proven on its own (record the catching test): (a) identity `maskUrlUserinfo`; (b) D4 `url` masking
  removed; (c) D4 message scrub removed (direct constructor test + network-failure cause text); (d) D5 base masking
  reverted (network-failure test, second fixture: D4 scrubs only the serialized form); (e) 429 warn reverted; (f)
  startup line reverted; (g) reconstruction keeps `username` (e.g. `${username}:***@`) (startup/network tests). If any mutation stays green,
  that layer is redundant: say so and remove it or add the test that isolates it, never leave it unproven.

**D8. Stale labels in `requestUrl.test.ts`.** Relabel "RED-FIRST buildRequestUrl gives one URL..." to GUARD. Correct
the 100,000-slash comment to say it fails against the old `/\/+$/` form; the executor verifies this claim by
mutation (swap in the regex, run, record the time) before writing the comment, and writes what it measured.

## Risks / Trade-offs

- [The word "credential" in new text breaks backend `CredentialSurfaceEnumerationSpec`] -> use "userinfo"; zero-hit
  `grep -ri credential` over the diff's added lines is a gate.
- [Scrubbing a short username such as `a` out of a message could mangle unrelated text] -> scrub the `user:pw@` /
  `user@` text including the `@`, never the bare username.
- [Scrubbing a bare `user@` could also mask unrelated text such as an email `ops@x` in a backend message] -> harmless
  over-masking, accepted.
- [Child-process test flakes on a slow machine] -> bounded timeout, assert only on stderr captured before kill.

## Planner Notes

- Self-approved: helper location (D1), masking over removal (D2), chokepoint (D4). Rejecting userinfo at load is left
  as a candidate follow-up (behaviour change beyond AC).
- helio-mcp jest runs from the REPO ROOT (`npx jest helio-mcp/src/...`); from `helio-mcp/` every suite fails on TS
  syntax.

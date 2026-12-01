## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD d3c82435a0902f3c4b1f7769c095b63aaad15ab3 (the change dir has no commits yet; the artifacts are untracked).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/redact-mcp-base-url-userinfo/HEL-1904`.
- **Node fetch claim: CONFIRMED.** I ran a scratch probe under Node v22.23.2 (`.concertino/scratch/HEL-1904/probe.mjs`).
  `fetch("https://ops:s3cretPW@h.example:8443/helio/api/x")` throws
  `TypeError: Request cannot be constructed from a URL that includes credentials: https://ops:s3cretPW@h.example:8443/helio/api/x`.
  The password is in `message`, and `cause` is undefined. A user-only URL (`https://ops@h/x`) is also refused, with the URL embedded.
- **Normalization (not in the artifacts).** The same probe shows that `buildRequestUrl` returns `new URL(...).toString()`, so the
  request URL handed to `fetch` has *normalized* userinfo: `https://ops:p@ss|w;rd@H.Example:8443/...` becomes
  `https://ops:p%40ss%7Cw%3Brd@h.example:8443/...`. The fetch TypeError embeds this normalized form, not the
  raw `HELIO_API_BASE_URL` text. So the raw userinfo of `this.baseUrl` and the userinfo in the request URL / cause text
  are different strings whenever the password has a character the WHATWG serializer encodes.
- **Site enumeration: COMPLETE for `helio-mcp/src`.** I grepped every `baseUrl`, `.url`, `err.url`, `process.stderr.write`,
  `console.error`, `warn` and `log(` site:
  - `index.ts:45` startup line: raw. In plan (D6).
  - `httpClient.ts:457` "Could not reach … at ${this.baseUrl} (${cause.message})": raw base plus a cause text that carries the
    full request URL. In plan (D5).
  - `httpClient.ts:384-387` 429 warn `${url}`: raw request URL. In plan (D5).
  - `HelioApiError.url`: raw for every subclass, including the `CANCELLED_MESSAGE` errors at :339/:442 and `HelioTimeoutError`. It is
    printed by 14 `tools/*.ts` handlers and by `layoutConflict.ts:36` (`conflict.url`). `helioApi.ts:1605` copies `err.url` into
    `HelioLayoutConflictError`, and `placementsHandlers.ts:73` wraps that error. All are covered by the D4 constructor chokepoint.
  - `context.ts:276`/`:311` print `err.message` of a failed HelioApiError to stderr. The artifacts do not list them, but
    D4's message scrub and D5 cover them.
  - `unhandledRejectionGuard.ts:29` (stdio) prints `reason.message`. Covered by the same scrubs.
  - Not affected, confirmed: `HelioTimeoutError` message uses `pathOf`; `HelioRequestUrlError` prints only `origin`/`pathname`;
    `validateApiBaseUrl` never echoes the value; `http.ts`/`httpApp.ts` log only `resourceUrl`, method/path/status, and error *name*.
    HTTP mode builds `HelioHttpClient` with `apiBaseUrl` (`httpApp.ts:215`), so the client-side fixes cover it.
- **D8 labels exist.** `requestUrl.test.ts:61` is `RED-FIRST buildRequestUrl gives one URL…`, and `:68-69` has the comment
  "passes on the regex form too". The plan has the executor measure this claim before rewriting it. Good.
- **Child-process pattern exists.** `rateLimitedContextProcess.test.ts` uses `spawnSync(process.execPath, ["--import","tsx",…],
  {cwd: packageRoot, timeout})`. D7's startup-line test can follow it.
- **Spec delta.** The `openspec/specs/mcp-request-path-safety/spec.md` capability exists, the delta is `## ADDED Requirements` with
  4 scenarios, and every AC maps to a task (masking: 2.1–2.4; red/mutation: 1.1, 1.2, 3.3; labels: 3.2). No scope drift. The
  `credential`-word hazard is gated (3.5).
- **Red-on-main.** The planned network-failure, 429, err.url and tool-result tests go through existing exports, and main prints
  the raw URL at each of those sites, so they will genuinely be red on main.

### Verdict: REFUTE

### Change Requests

1. **D4 and D7 contradict each other: the "remove the cause-text scrub" mutation cannot go red as designed.** The
   network-failure error is built as `new HelioApiError(0, url, "...(" + cause.message + ")")`
   (`httpClient.ts:454-460`). Here `url` is the request URL, and the cause text embeds that same string (verified above). D4
   makes the constructor scrub `url`'s userinfo out of `message`. With D4 in place, deleting D5's cause scrub, or even reverting
   D5's masked `${this.baseUrl}` when the password needs no encoding (as `s3cretPW` doesn't), leaves every planned test green. The
   reverse also holds: D4's *message* scrub is never the only defence at any tested site, so removing just that scrub (with the
   `url` masking kept) is not in the mutation list, and no planned test would catch it. Task 3.3 says "each must turn at least one
   test red", which the executor cannot satisfy honestly. Revise D7/3.3 so that each layer is proven on its own. For example:
   - add a direct `HelioApiError` constructor test: a userinfo `url` plus a `message` containing that URL, asserting
     `message` and `url` are masked. Add the mutation "remove the D4 message scrub".
   - prove D5 below the chokepoint. Either expose D5's display/scrub as a function and unit-test it, or define the D5 mutation
     as a pair (D5 scrub removed *and* D4 message scrub removed) and state that it is a pair.
   Record which test catches each mutation.

2. **Add a normalization-sensitive userinfo case to the red tests and the D3/D5 text.** The D7 fixture
   `ops:s3cretPW` is identical in raw and serialized form, so it cannot distinguish scrubbing the raw `this.baseUrl` userinfo
   from scrubbing the request URL's serialized userinfo. Real fetch embeds the serialized request URL (`p%40ss%7Cw%3Brd@`,
   lowercased host), not the configured text. D5 says to scrub "the raw `user:password@` text and, if present, the request
   URL", and an implementation that only does the first passes every planned test. Add a case such as
   `https://ops:p@ss|w;rd@H.Example:8443/helio` to the network-failure test (a fake `fetchImpl` that embeds the URL *it
   received*, as real fetch does) and to the 429 / err.url tests. Assert that none of `p@ss|w;rd`, `p%40ss%7Cw%3Brd` or `ops:`
   appears. State in D4/D5 that the scrub source is the URL actually passed to `fetch` (serialized), in addition to the raw
   configured base.

### Non-blocking notes

- Add `context.ts:276`/`:311` (stderr lines carrying `err.message`) and `unhandledRejectionGuard.ts:29` to the design's site
  table as "covered by D4/D5". They are real stderr sinks for a HelioApiError message, and the table currently reads as exhaustive.
- `maskUrlUserinfo` is idempotent on an already-masked URL, because `***` parses as a username. That matters because
  `helioApi.ts:1605` re-wraps an already-masked `err.url` into `HelioLayoutConflictError`. A one-line GUARD test would pin it.
- `helio-mcp/scripts/layoutPreconditionSeam.ts:48` prints `base=${baseUrl}` raw. It is dev tooling outside `src`, so excluding it
  from scope is reasonable, but the proposal's Non-goals should say so explicitly.
- Scrubbing a bare `user@` (username-only) could rewrite unrelated text such as an email `tops@x` in a backend message. That is
  harmless masking, but the Risks entry could mention it.

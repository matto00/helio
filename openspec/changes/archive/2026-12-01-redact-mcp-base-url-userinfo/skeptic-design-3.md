## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD d3c82435a0902f3c4b1f7769c095b63aaad15ab3 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/redact-mcp-base-url-userinfo/HEL-1904`.
- **Site inventory (design Context table) is complete.** I grepped `helio-mcp/src` for `baseUrl`/`apiBaseUrl`, every
  `stderr.write`/`console.*`, `new HelioApiError` and `err.url`. Results:
  - `index.ts:45` prints the raw `config.baseUrl`.
  - `httpClient.ts:457` names `${this.baseUrl}` and the cause message.
  - `httpClient.ts:384-387` (the 429 warn) prints the raw `url`.
  - Twelve `tools/*.ts` handlers print `for ${err.url}`, and so does `layoutConflict.ts:36`.
  - `helioApi.ts:292`/`:331` pass relative paths. `helioApi.ts:1605` re-wraps `err.url`.
  - HTTP mode builds `HelioHttpClient` from `config.apiBaseUrl` (`httpApp.ts:215`), so D4/D5 cover it too.
  - `http.ts`, `httpApp.ts` log lines, `patCheck.ts` (returns an enum and swallows errors) and `familyClient.ts`
    (`err.name` only) never print the base.
  - `validateApiBaseUrl` never echoes the value.
  - `HelioTimeoutError` uses only `pathOf`. `HelioRequestUrlError` prints only `origin`/`pathname`.
  - No site is missing.
- **D3 parse behaviour.** I ran a probe of D3's algorithm under Node v22.23.2
  (`/home/matt/Development/helio/.concertino/scratch/HEL-1904/skeptic-d3-probe.mjs`). Every shape in round 2's finding 1 now
  masks correctly:
  - `https:///ops:pw@…`, `https:ops:pw@…`, `https:\\ops:pw@…` and `https:/ops:pw@…` each give `https://***@h…`.
  - `https://a@b@h/x` gives `https://***@h/x`, and the IPv6 host with port is kept.
  - `http://localhost:8080` is returned verbatim, and `/api/dashboards/abc@x` is returned verbatim.
  - The already-masked `https://***@…` is idempotent: it parses with username `***` and reconstructs identically.
  - Both fixtures give the exact `https://***@h.example:8443/helio` that D7 expects.
- **Normalization claim.** The request URL built like `buildRequestUrl` from the second fixture is
  `https://ops:p%40ss%7Cw%3Brd@h.example:8443/helio/api/x`. A real `fetch` on it throws
  `TypeError: Request cannot be constructed from a URL that includes credentials: <that serialized URL>`, so the design's
  claim is true. The scrub string D3 specifies (`${username}:${password}@` from the parsed URL) is exactly the substring
  in that message.
- **Mutation matrix (D7 a-g).** Each mutation has a test that isolates it:
  - (d) leaves the raw `p@ss|w;rd` that D4's serialized-form scrub cannot match, so it goes red on fixture 2.
  - (g) leaves `ops:`, which is a listed leak token.
  - (c) is caught by the direct constructor test.
  - Round 1's finding (an unprovable layer) and round 2's finding (the text scan, relative paths) are resolved.
- **Spec delta.** It ADDs a requirement to the existing `openspec/specs/mcp-request-path-safety/spec.md`, which today has 3
  requirements, none overlapping. The scenarios match D2/D3. The AC is traced as follows:
  - AC1 is met by D3-D6.
  - AC2 is met by D7, tasks 1.x and 3.3.
  - AC3 is met by D8 and task 3.2. Both labels exist: `requestUrl.test.ts:61` RED-FIRST, and the `:68` comment says
    "passes on the regex form too".
- **Child-process startup test.** It is feasible. `main()` makes no network call before
  `helio-mcp: targeting` / `ready (stdio)`, and the pattern file `rateLimitedContextProcess.test.ts` exists (`spawnSync`,
  `--import tsx`, a 60 s timeout).
- **`CredentialSurfaceEnumerationSpec`.** It is a file-level allow-list of the `grep -rniIl "credential" helio-mcp/src`
  output (`backend/src/test/scala/com/helio/services/assistant/CredentialSurfaceEnumerationSpec.scala:79-110`).
  `httpClient.test.ts` and `requestUrl.test.ts` are NOT on it (verified against today's grep output).

### Verdict: REFUTE

### Change Requests

1. **D7 requires a test fixture that makes the backend `CredentialSurfaceEnumerationSpec` fail, and does not say how to
   resolve this.**
   - D7 says the network-failure test uses a fake `fetchImpl` "rejecting with Node's real message shape". That shape
     contains the word `credentials`: `Request cannot be constructed from a URL that includes credentials: <url>`
     (verified above).
   - Writing that literal into `httpClient.test.ts` (or any new test file) adds a file that is not on the spec's
     allow-list, so the backend spec fails.
   - The design's own Risk row and task 3.5 forbid the word. The executor is therefore guaranteed to hit a conflict
     with three bad exits:
     - splitting the string (`"cred" + "entials"`), which defeats a security grep: gaming it;
     - editing the backend allow-list, which is an unplanned backend change;
     - quietly using an arbitrary message, which drops the "real shape" property D7 asked for.

   Revise D7 (and task 1.1) to pick one exit explicitly. Two acceptable options:
   - (a) The fake rejects with a neutral message that still embeds the URL it received. For example:
     `Request cannot be constructed from a URL that includes userinfo: ${receivedUrl}`. The design records that only
     the embedded serialized URL is load-bearing for the scrub, not the prefix wording. The design's Context row already
     records the verified real message.
   - (b) Add the test file to `CredentialSurfaceEnumerationSpec`'s allow-list with a justification, as a planned backend
     test change in the Impact list and in task 3.5.

   Either way, forbid string-splitting to dodge the grep.

### Non-blocking notes

- Task 3.1 says "GUARD unit tests for `maskUrlUserinfo` (D7 list)". The D7 list also covers `scrubUrlUserinfo` (a
  relative path is a no-op, plus the user-only and password-only `@` forms). Name both functions in 3.1 so that the
  scrub GUARD cases are not skipped.
- D7's "one tool-level test" names no fixture or failure mode. Make it the network-failure path with fixture 2, because
  that is the only live leak a real `fetch` can produce.
- The section header "Backend" in tasks.md lists helio-mcp work. This is cosmetic.
- With fixture 2, D3's reconstruction prints a lowercased host (`h.example`). The exact-line assertions must expect the
  lowercased form; D7 already shows `https://***@h.example:8443/helio`, which is correct.

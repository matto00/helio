## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed the artifacts at HEAD d3c82435a0902f3c4b1f7769c095b63aaad15ab3 (the change directory is untracked; there are no code changes yet).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/redact-mcp-base-url-userinfo/HEL-1904`.
- **Round-3 change request is resolved.**
  - D7 now uses option (a). The fake `fetchImpl` rejects with the neutral wording `...includes userinfo: ${receivedUrl}`.
  - D7 states that only the embedded serialized URL is load-bearing.
  - It forbids both string-splitting and editing the allow-list. Task 3.5 repeats the ban ("no split-word or allow-list workaround").
- **Round-3 non-blocking notes are resolved.**
  - Task 3.1 names both `maskUrlUserinfo` and `scrubUrlUserinfo`.
  - The tool-level test uses the network-failure path with fixture 2.
  - The tasks.md section header is now "helio-mcp".
- **Round-2 change requests stay resolved.**
  - D3 now parses the URL and has no text scan.
  - Relative paths are returned verbatim. `helioApi.ts:292` and `:331` really do pass `/api/...` paths as `url`.
- **Every output site was enumerated again against the live code** (`grep -rn baseUrl|apiBaseUrl|new Helio*Error` over `helio-mcp/src`).
  - The sites are `index.ts:45`, `httpClient.ts:385` (429 warn), `httpClient.ts:454-459` (network failure), and every `HelioApiError` constructor. That covers the `:339/:354/:357/:395/:410/:442/:444/:526` sites and `helioApi.ts:292/331/1604`. All of them are covered by D4/D5/D6.
  - Tool handlers print `for ${err.url}: ${err.message}` (14 sites in `tools/*.ts`, plus `layoutConflict.ts:36`). D4's constructor chokepoint covers them.
  - HTTP mode builds `HelioHttpClient` from `config.apiBaseUrl` (`httpApp.ts:215`), so it is also covered.
  - `http.ts:23` prints `resourceUrl`, not the API base.
  - `patCheck.ts` swallows errors.
  - `familyClient.ts:113` returns only `err.name`, and the `outcome.detail` logged at `provider.ts:247/314` is a status code or an error name.
  - `unhandledRejectionGuard` and the context stderr sinks print `err.message`, which D4 scrubs.
  - Nothing is missed.
- **Node probe** (Node v22.23.2, script `/home/matt/Development/helio/.concertino/scratch/HEL-1904/probe-r4.mjs`) confirmed the design's factual claims:
  - A real `fetch` on a userinfo URL throws `TypeError: Request cannot be constructed from a URL that includes credentials: <serialized URL>`. The password appears in the message.
  - The raw value `https://ops:p@ss|w;rd@H.Example:8443/helio` parses to username `ops`, password `p%40ss%7Cw%3Brd` and host `h.example:8443`. The D3 reconstruction gives `https://***@h.example:8443/helio`, which matches the expected string in D7.
  - `https:ops:pw@h/x`, `https:/…`, `https:\\…` and `https:///ops:pw@h.example/helio` all parse with username `ops` and the correct host, so the parse-only D3 handles them.
  - `/api/dashboards/abc@x` throws, so the verbatim branch is correct.
  - `https://***@h…` parses with username `***`, so reconstruction is idempotent.
  - In a user-only URL a literal second `@` is serialized as `%40`.
  - `http://localhost:8080` has no userinfo, so it is returned verbatim with no trailing slash added.
- **The mutation plan is sound.**
  - (d), reverting the D5 base masking, is only isolatable with fixture 2. D4 scrubs the serialized form `ops:p%40ss%7Cw%3Brd@`, not the raw `ops:p@ss|w;rd@`, so the raw base leaks and the `p@ss|w;rd` assertion catches it. D7 names fixture 2 for exactly this reason.
  - (g), `ops:***@`, is caught by the `ops:` absence assertion.
- **Red-first is behavioural.**
  - The 1.1 and 1.2 tests use only existing exports (`HelioApiError`, `HelioHttpClient` with an injectable `fetchImpl`/`warn`, and `src/index.ts` run in a child process via `tsx`, which is present at `helio-mcp/node_modules/.bin/tsx`).
  - On main, `validateApiBaseUrl` accepts userinfo (`config.ts:28-48`), so the startup line really does print it.
- **The stale labels are real.** In `requestUrl.test.ts`, line 61 carries "RED-FIRST buildRequestUrl gives one URL..." and line 70 has the 100,000-slash test. D8 requires the slash claim to be measured before the comment is rewritten.
- **The scope of the `CredentialSurfaceEnumerationSpec` grep was confirmed.**
  - It applies `grep -rniIl` to `helio-mcp/src` only and checks a file-level allow-list (spec lines 79-85).
  - The artifacts mention the word only under `openspec/`, so they do not trip it.
  - Task 3.5's diff-level zero-hit gate is stricter than the spec, which is fine.
- **AC coverage.**
  - AC1 (both places masked, with scheme, host, port and path visible): D3, D5 and D6.
  - AC2 (red on main, failable by mutation): D7 and tasks 1.x and 3.3.
  - AC3 (stale labels): D8 and task 3.2.
  - The planning additions (fetch cause text, `err.url`, the 429 line): D4 and D5.
- **No contradictions or placeholders.** I found no TODO, TBD or deferred decisions. The proposal, design, tasks and spec delta agree.

### Verdict: CONFIRM

### Non-blocking notes

- Spec scenario 4: the requirement says a URL without userinfo is shown "exactly as configured". `validateApiBaseUrl` already strips trailing slashes, so a configured `http://localhost:8080/` prints without its slash. That is pre-existing behaviour and the scenario does not exercise it. The wording could say "as loaded".
- Spec scenario 1 asserts that neither `ops` nor `pw` appears anywhere on stderr, while D7 asserts the absence of `ops:`. The child-process test should assert the stricter spec form too. The only lines expected are `targeting …` and `ready (stdio)`, so this is cheap.
- With a real Node `fetch`, the 429 and non-2xx paths are unreachable for a userinfo base. D5 already says so honestly, and those tests are defensive.

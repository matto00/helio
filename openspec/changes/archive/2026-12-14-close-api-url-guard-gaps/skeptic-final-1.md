## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `06baa006712e074be01927c25b4a122fdf5ee1ff` against the live-resolved base `1173de3a4775eed7073d9deb73d96d8beaa30457` (`resolve-review-base.sh`, exit 0). Diff: `eslint.config.cjs`, `scripts/check-api-url-guard.mjs`, `scripts/check-api-url-guard.selftest.mjs`, plus change artifacts. There is no UI or runtime change, so step 4 (servers and screenshots) does not apply. Probes are in the main checkout's `.concertino/scratch/HEL-2132/` (`skeptic-probe.mjs`, `sk-*.cjs`).

### What I verified (with evidence)

- **Gates, re-run fresh:** `node scripts/check-api-url-guard.mjs` printed `OK` (exit 0). `node scripts/check-api-url-guard.selftest.mjs` printed `OK` (exit 0). `npm --prefix frontend run lint` (`eslint src --max-warnings=0`) exited 0. Running eslint at `--max-warnings=0` on the three changed files exited 0. Prettier check on the changed files and artifacts reported all clean. `openspec validate close-api-url-guard-gaps --strict` reported the change valid. No `eslint-disable` lines were added. There is no `frontend/eslint.config.*`, so frontend lint uses the root config and the new blocks apply to it.
- **Gap 1, adversarial snippets (`skeptic-probe.mjs`, `services/probe.ts`).** The rule reports all of these reads of `VITE_API_BASE_URL`:
  - dot, single-quote bracket and backtick bracket reads
  - renamed destructure (`{ VITE_API_BASE_URL: b }`) and assignment-pattern destructure
  - an aliased env object (`e.VITE_API_BASE_URL`) and optional chaining
  - function-parameter destructuring

  The same read in `config/apiOrigin.ts` is reported too, so only `env.ts` may read it, as the ticket asks. It is allowed in `config/env.ts` and in test files. Not caught: a variable computed key (`import.meta.env[k]`). design.md lists this as a non-goal.
- **Gap 2, adversarial snippets.**
  - Allowed: `httpClient.get("/api/x")`, ``get(`/api/${x}`)``, `get?.("/api/x")` and `request({ method, url: "/api/x" })`.
  - Reported, each once:
    - a `/api` string in a body object or config `baseURL`
    - a second argument of `request` or a nested `url` inside `request`
    - `head`, `postForm` and computed `["get"]`
    - `httpClient.defaults.baseURL = "/api"`
    - a spread argument
    - both arms of a conditional
  - `httpClient.post("/api/x", "/api/y")` reports exactly once, at column 27.
- **Gap 3, adversarial snippets.**
  - Reported: `${base}/api/x`, `${base}/api`, `${a}/x${b}/api/y` (a middle part), `http://h${port}/api/x`, a tagged template, and a JSX `href` template.
  - Not reported: `${base}/apiary`, `${base}api/x` and `${x}?next=/api`.
  - The second argument of `post` with `${b}/api/y` is reported. The URL argument of an allowed builder is not inspected.
- **Mutations, my own fixtures (`sk-*.cjs`), each run with `check-api-url-guard.mjs <fixture>`, all exit 1:**
  - (e) Removing the properties block turns only the three gap-1 must-report cases red.
  - (g) Removing the third selector turns only the two gap-3 cases red.
  - Stripping only `:first-child` turns `gap2 second argument` and the column check red.
  - Stripping only the verb filter turns `non-request member` and `request direct string` red.
  - Dropping the `request` `url` exemption turns `request config url` red.
  - Removing `env.ts` from the ignores turns `read inside config/env.ts` red.
  - A later block that replaces `no-restricted-properties` for `frontend/src/**` turns gap 1 red, so the override hazard is covered.
  - Each mutation reddens only its own gap's cases. This matches the committed `evidence/mutation-{e,f,g}.txt`.
- **Red premise.** `evidence/red-premise.txt` shows every gap must-report case passing through the old guard, except `getUri`. The file discloses `getUri` as a regression pin. It was committed separately as `03e95edd8`, before the implementation commit.
- **Acceptance criteria:**
  - AC1, all three gaps closed in `eslint.config.cjs`: met (lines 7-14 and 150-191).
  - AC2, selftest cases per gap, each red under its own mutation, green on the real config: met. The one exception is `getUri`, which is a disclosed pin; the old guard already caught it.
  - AC3, frontend lint at zero warnings with no new disables: met.
  - Driver additions are met: the premise was committed red, the enumeration was recorded in design.md, and no file exceeds 400 lines (226/139/113).
- **Spec and design match the shipped rule.** The MODIFIED requirement in the spec delta and design D1-D3 ("Implemented" note) describe the shipped config: the separate `no-restricted-properties` block, the first-child and request-`url` exemption, and the third selector with the shared `allowedApiUrlParent` helper.

### Verdict: CONFIRM

### Non-blocking notes

- `evidence/green.txt` records `wc -l` as 132/109 for the two scripts. The committed files are 139/113, probably reflowed by Prettier after the capture. The under-400 conclusion still holds.
- `httpClient.request({ "url": "/api/x" })` (quoted key) is reported, because `Property[key.name='url']` does not match a string key. This is a conservative false positive with no current site.
- The guard does not inspect the argument of an allowed builder, so ``apiUrl(`${x}/api/x`)`` and ``httpClient.get(`${base}/api/x`)`` pass. A query-only URL (`${base}/api?x=1`, `"/api?x"`) also passes, because of the `^/api(/|$)` regex inherited from HEL-2117. Neither has a current site.
- Selftest mutations (e), (f) and (g) each assert only one case name in stderr. The other cases of each gap are shown red only in the hand-run evidence files and my probes.
- No mutation turns `gap2 getUri config url` red, because the old guard already reports it. This is disclosed in red-premise.txt.

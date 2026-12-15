## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 1173de3a4775eed7073d9deb73d96d8beaa30457. The planning artifacts are untracked in the worktree. Probe: `/home/matt/Development/helio/.concertino/scratch/HEL-2132/skeptic-design-probe.cjs`. It runs the ESLint 9.39.3 `Linter` with the typescript-eslint parser (esquery 1.7.0), using the design's candidate rules and selectors.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=.../scratch/driver branch=task/close-api-url-guard-gaps/HEL-2132`.
- **Current state matches design.md Context.**
  - `eslint.config.cjs` is 189 lines. The two selectors are at lines 141-151 and the `no-restricted-imports` block at lines 156-180.
  - `scripts/check-api-url-guard.mjs` is 95 lines and its selftest is 73 lines, so the ~400-line rule has headroom.
  - `.husky/pre-commit` runs `check:api-url-guard` and its selftest.
  - `frontend` lint is `eslint src --max-warnings=0` and resolves to the root config.
  - No `no-restricted-properties` setting exists in any repo config (grep, excluding node_modules).
- **Enumeration reproduced.** `enumerate.mjs` on the worktree reports `files=2507` and exactly one row: `VITE_API_BASE_URL-READ frontend/src/config/env.ts:1`. `grep -rn '}/api' frontend/src` returns nothing.
- **Probe (1), D1:** `no-restricted-properties` with only `property` set reports:
  - dot access (`import.meta.env.VITE_API_BASE_URL`)
  - bracket access with a string literal
  - destructuring, including renamed (`{ VITE_API_BASE_URL: b }`)
  - an aliased object (`e.VITE_API_BASE_URL`)
  - optional chaining

  It does not report a variable computed key (`env[k]`), an `interface ImportMetaEnv` property signature, or an object-literal key. The D1 claim holds.
- **Probe (2), D2:** `:first-child` selects by position in the parent's list (`arguments`), not among all of the CallExpression's children.
  - `httpClient.post("/api/x", "/api/y")` gives exactly one report, at column 27 (the second argument).
  - `httpClient.post("/api/x", body)`, `httpClient.get("/api/x")` and the template twin are exempt.
  - `httpClient.foo("/api/x")`, `httpClient.getUri({url:"/api/x"})`, `httpClient.request(cfg, {url:"/api/x"})` and `httpClient.get("/api/x", {baseURL:"/api"})` are reported.
  - `httpClient.request({url:"/api/x"})` and `httpClient.request({method, url:"/api/x"})` are exempt.
  - The old wide exemption reports nothing for `post("/api/x","/api/y")` or `foo("/api/x")`, so the gap-2 premise is real.
- **Probe (2), D3:** the candidate `TemplateLiteral:has(> TemplateElement[...]:not(:first-child))` with the D2 exemptions works.
  - Reported: `` fetch(`${base}/api/x`) ``, `` `${a}${b}/api` ``, and the second argument of `` httpClient.post(`${p}/api/x`, `${q}/api/y`) ``.
  - Not reported: `` `${x}/apiary` ``, `` `${x}?next=/api` ``, `` httpClient.get(`${p}/api/x`) ``, `` apiUrl(`${p}/api/x`) ``, `` `${apiOrigin()}${path}` ``, and `` `/api/${x}` `` (the existing `quasis.0` selector covers that one).
- **Probe (3), D4 is workable.**
  - The hook runs the working-tree copy of the check script.
  - `git stash push -- scripts/check-api-url-guard.mjs` restores the unchanged script, and the new `.txt` lives under `openspec/`, which ESLint ignores.
  - The change dir has unchecked tasks, so `check:openspec` does not flag it.
  - `evidence/` dirs under change dirs are an established precedent (ten recent archives have one).
  - The worktree has no commits on the branch yet and no node_modules; task 1.1 installs them before any commit.

### Verdict: REFUTE

The mechanics are sound and all three probes confirm the design. The REFUTE is for one contract contradiction that would surface at the final gate as spec divergence, plus one inaccurate premise statement. Both are cheap to fix now.

### Change Requests

1. **proposal.md and specs/api-origin-url-resolution/spec.md contradict design D2 and task 2.2 on `request`.**
   - The proposal says "Narrow the `httpClient` exemption ... to the FIRST argument of `httpClient.get|post|put|patch|delete|request(...)`".
   - The spec's requirement text says the allowed builders are "the URL (first) argument of the `httpClient` request methods `get`, `post`, `put`, `patch`, `delete` and `request`".
   - D2 (and task 2.2) instead exempt the `url` property of `request`'s first (config-object) argument. My probe shows D2 REPORTS `httpClient.request("/api/x")`, which a literal reading of the spec allows.
   - Fix: reword the proposal bullet and the spec requirement, and its gap-2 scenario, so `request` is described as "the `url` property of its first (config) argument". The archived spec must describe what the rule actually does.
2. **design.md calls D2 a pure narrowing, but for `request` it is a new allowance.** Do not leave this implicit.
   - The current wide exemption only covers a DIRECT child of the call. So `httpClient.request({ url: "/api/x" })` is REPORTED by today's guard (the Literal sits inside an ObjectExpression).
   - The planned must-not-report case `httpClient.request({ url: "/api/x" })` will therefore ALSO fail in the task 1.3 red-premise run, and that is expected.
   - Fix: state in D2 that this is a deliberate widening for `request` (ticket-listed, no current call site). Adjust task 1.3's verify line so the red file is expected to show every gap-1/2/3 must-report case failing plus the `request` must-not-report case failing, with that failure annotated as expected. An evaluator should not read it as an unexplained anomaly.

### Non-blocking notes

- Add to Non-Goals that a variable computed key (`import.meta.env[k]`) is not caught by `no-restricted-properties`. The probe confirmed this, and it is a sibling of the concatenation gap.
- A template like `` `/api/${x}/api/y` `` outside a builder will get two reports (the `quasis.0` selector plus D3). This is harmless. Widening `quasis.0` to "any quasi", which D3 permits as an option, avoids it.
- `httpClient.get("/api/x" as string)` is reported because the TSAsExpression breaks the direct-child exemption. Both the old and new guards behave this way, so it is not a regression. The fix at a call site is to drop the cast.
- Task 3.2 hand-runs the mutation fixtures, but it does not say where those fixture configs live. The selftest uses `os.tmpdir()` (existing pattern), while lane constraint C13 puts scratch in the main checkout's `.concertino/scratch/HEL-2132/`. Name the location in the task.
- In the check script, gap-1 cases need a rule-id parameter (`no-restricted-properties`). The existing loops hard-code `no-restricted-syntax`. Task 1.3 already implies this. If the D2 "exactly one message, on the second argument" claim is to be a selftest assertion rather than a `some()` check, the harness needs a count/column assertion.

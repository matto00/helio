## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 1173de3a4775eed7073d9deb73d96d8beaa30457. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=.../scratch/driver branch=task/close-api-url-guard-gaps/HEL-2132`.
- **Ground truth matches design.md Context.**
  - In `eslint.config.cjs`, the HEL-2117 block has two `no-restricted-syntax` selectors that use the wide `CallExpression[callee.object.name='httpClient']` exemption.
  - A separate `no-restricted-imports` block ignores `config/apiOrigin.ts`.
  - `check-api-url-guard.mjs` (95 lines) hard-codes `no-restricted-syntax` in its loops. Its selftest (73 lines) has mutations (a) to (d) under `os.tmpdir()`.
  - `frontend/src/config/env.ts:1` is the only `VITE_API_BASE_URL` read (grep). No `httpClient.request` call exists.
- **Round-1 change requests are addressed.**
  - CR1: the proposal bullet, the spec requirement text and the gap-2 scenario now all describe `request` as "the `url` property of its first (config) argument". A new scenario, "The request method's config url is allowed", states the allowance explicitly. The proposal, the spec delta, D2 and task 2.2 now agree.
  - CR2: D2 now names the `request` change a "deliberate WIDENING". Task 1.3's verify line expects the `request` must-not-report case to fail in the red-premise run and requires it to be annotated as expected.
  - Round-1 non-blocking notes are also folded in:
    - The computed key and the cast are listed in Non-Goals.
    - Task 3.2 names the main-checkout scratch location.
    - Task 1.3 names the rule-id parameter and the count/column assertion.
- **Spec delta is a valid MODIFIED.**
  - The header matches the base requirement exactly (`openspec/specs/api-origin-url-resolution/spec.md:30`).
  - The base's only scenario ("A bare `/api` fetch is added") is kept verbatim. No scenario is dropped.
- **Fresh probe re-run.** I ran `/home/matt/Development/helio/.concertino/scratch/HEL-2132/skeptic-design-probe.cjs` (ESLint `Linter`, typescript-eslint parser) today. The results match the design:
  - **Gap 1:** `no-restricted-properties` with only `property` set reports dot, bracket, destructured, renamed-destructured, aliased and optional-chained reads. It does not report a variable computed key, an `ImportMetaEnv` property signature or an object-literal key. This matches D1 and its Non-Goal.
  - **Gap 2:** the D2 selectors report `post("/api/x","/api/y")` once, at column 27 (the second argument). They also report `foo(...)`, `getUri({url})`, `request(cfg,{url})`, `get(x,{baseURL:"/api"})` and `get(... as string)`. They exempt `post(x, body)`, `get`, the `get` template, `request({url})`, `request({method,url})` and `apiUrl`. The old exemption reports nothing for `post("/api/x","/api/y")` or `foo("/api/x")`, so the premise holds.
  - **Gap 3:** the D3 selector reports `` `${base}/api/x` ``, `` `${a}${b}/api` `` and the second argument of a `post`. It exempts `/apiary`, `?next=/api`, the first argument of `get`, `apiUrl`, and `` `${apiOrigin()}${path}` ``.
- **Every acceptance criterion maps to tasks.**
  - Each gap is closed in `eslint.config.cjs`: tasks 2.1 to 2.3.
  - New check cases for each gap, a mutation red per gap and a green selftest: tasks 1.3, 3.1 and 3.2.
  - Lint at zero warnings, with any new disable carrying a reason: task 3.3.
  - Driver additions: the premise red is tasks 1.3 and 1.4; the enumeration is the design table plus task 1.2; the ~400-line rule is task 3.4.
- **Scope and contracts.** No API or schema changes. The spec delta covers the behaviour change. There is no hand-waving, and no TBD that blocks implementation. Each fallback (a local rule, `:nth-child(1)`) carries a stated trigger and a requirement to record it.

### Verdict: CONFIRM

### Non-blocking notes

- The spec's gap-2 scenario names "a direct string argument of `request`" as reported. Task 1.3 has no must-report case for `httpClient.request("/api/x")`. Adding it would pin that clause of the spec. The D2 selector does report it, because `request` is not in the get/post/... alternation.
- D3 lets the executor widen `quasis.0` to "any quasi" instead of adding a selector. If the executor takes that option, mutation (g) ("D3 selector removed") must still revert only the gap-3 behaviour, for example by restoring the `quasis.0` form, so the existing first-part cases stay green. Otherwise (g) turns red for the wrong reason. Record which option was taken.
- `httpClient.request({ "url": "/api/x" })` (a string-literal key) is reported, because `Property[key.name='url']` does not match a Literal key. This fails closed, so it is harmless.

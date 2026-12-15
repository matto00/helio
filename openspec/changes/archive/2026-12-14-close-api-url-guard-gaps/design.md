## Context

See proposal.md (Why). Current state, verified at planning time on base 1173de3a4:

- `eslint.config.cjs` (repo root, 189 lines) has the HEL-2117 block for `frontend/src/**/*.{ts,tsx}` (tests ignored) with two `no-restricted-syntax` selectors:
  - `Literal[value=/^\/api(\/|$)/]:not(:matches(CallExpression[callee.name='apiUrl'], CallExpression[callee.object.name='httpClient']) > Literal)`
  - `TemplateLiteral[quasis.0.value.raw=/^\/api(\/|$)/]:not(:matches(...same...) > TemplateLiteral)`
  and a second block (same files, also ignoring `config/apiOrigin.ts`) with `no-restricted-imports` for `API_BASE_URL` from `**/config/env` / `./env`.
- The comment above the block records a HAZARD: a later block that sets `no-restricted-syntax` for overlapping files REPLACES these selectors (flat config merges rule settings per rule, last wins). This shapes D1.
- `scripts/check-api-url-guard.mjs` lints snippets against the real config (optional config-path arg); `scripts/check-api-url-guard.selftest.mjs` proves it red on fixture configs (b) guard removed, (c) later override, (d) imports entry removed. Fixtures live under `os.tmpdir()`. Both run in `.husky/pre-commit` (lines 34-35) and `.github/workflows/ci.yml` (lines 96-97).
- HEL-2117 skeptic probes (main checkout `.concertino/runs/HEL-2117/evidence/scratch/skeptic-guard-probe.mjs`, `skeptic-d5-imports-probe.mjs`) show the snippet-probe pattern; they are reference only, not copied.

### Planning enumeration (AST, base 1173de3a4)

A read-only `@typescript-eslint/typescript-estree` walk over all 2,507 `.ts`/`.tsx` files under `frontend/src` (tests INCLUDED, so the count is an upper bound) found:

| Probe | Sites |
| --- | --- |
| Template whose first quasi is empty and any quasi contains `/api` | **0** |
| Template whose non-first quasi starts with `/api` | **0** |
| `httpClient.<m>(...)` with a `/api`-leading string/template in a non-first argument, or on a method outside get/post/put/patch/delete/request | **0** |
| `httpClient.<m>` with `m` outside the six request methods | `httpClient.interceptors.response.use(...)` is not matched (its callee object is `httpClient.interceptors.response`, not the identifier `httpClient`); no other |
| Member read `*.VITE_API_BASE_URL` | **1**: `frontend/src/config/env.ts:1` (the allowed site) |

Re-run at branch head 1173de3a4 (task 1.2): 2,507 files, 1 row (`frontend/src/config/env.ts:1`, the allowed gap-1 site); gap 2 and gap 3 rows are 0, so no case needs a decision.

Cross-check by text: `grep -rn '}/api' frontend/src` returns nothing. `apiUrl.ts`'s `` `${apiOrigin()}${path}` `` has a leading empty quasi but no `/api` quasi, so the gap-3 rule does not touch it. The executor re-runs the enumeration against the branch head (task 1.2) and records it; any non-zero row is decided here before the rule lands.

Decision per case for gap 3: there is no current site, so no case needs an exemption. A future `` `${apiOrigin()}/api/x` `` (or any `` `${base}/api/...` ``) IS reported on purpose: the one joiner is `apiUrl("/api/x")`, and HEL-2117 Decision 2 rejected hand-rolled `${origin}/api` templates as a "third builder". A future non-URL use (a path-matching prefix) takes a reasoned `eslint-disable-next-line`, as HEL-2117's do.

## Goals / Non-Goals

**Goals:** close the three gaps in the lint gate; one selftest mutation per gap shown red; the real config stays green and `npm --prefix frontend run lint` stays at zero warnings.

**Non-Goals:** the known gap "path assembled from pieces (`"/ap" + "i/x"`)" stays open; namespace import `env.API_BASE_URL` (a HEL-2117 skeptic `info` case) is out of scope; a variable computed key (`import.meta.env[k]`) is not caught by `no-restricted-properties` (design-gate probe), a sibling of the concatenation gap, and stays open; a cast URL argument (`httpClient.get("/api/x" as string)`) is reported by both the old and new guards (the cast breaks the direct-child exemption; fix at the call site by dropping the cast); no production source change; `e2e/`, `helio-mcp/`, tests are out of scope (the guard ignores test files as before).

## Decisions

### D1. Gap 1: `no-restricted-properties` in its own block, not another `no-restricted-syntax` selector

Add a block scoped to `frontend/src/**/*.{ts,tsx}` with the same test ignores plus `frontend/src/config/env.ts`, setting `no-restricted-properties: ["error", { property: "VITE_API_BASE_URL", message: "...use apiUrl()/apiOrigin() (config/apiOrigin.ts strips a trailing slash) (HEL-2132)." }]`.

Why a different rule: allowing the read only in `env.ts` needs a block that excludes `env.ts`. If that block set `no-restricted-syntax`, it would have to repeat the URL selectors (two copies to keep in sync) or it would REPLACE them for every file it matches (the documented HAZARD). `no-restricted-properties` is unused elsewhere in this config (executor confirms with a grep; if another block already sets it for overlapping files, merge into one entry list rather than add a second setting). With only `property` given, ESLint reports any `x.VITE_API_BASE_URL`, `x["VITE_API_BASE_URL"]`, and `const { VITE_API_BASE_URL } = x` regardless of the object, which covers `import.meta.env`. The executor proves each of the three forms with a selftest case; if any form is NOT reported, do not add a `no-restricted-syntax` selector for it (a selector cannot exempt one file without the override hazard above); instead fall back to a small local rule (`eslint-rules/`, loaded as a local plugin, in its own block that ignores `env.ts`), and record why.

Alternative rejected: `no-restricted-syntax` with `MemberExpression[property.name='VITE_API_BASE_URL']` in the existing block plus an inline disable in `env.ts`. It works, but it makes the allowance a line comment anyone can copy, and the ticket asks for a rule that "allows that read only in `config/env.ts`".

`vite-env.d.ts` (or wherever `ImportMetaEnv` declares `VITE_API_BASE_URL`) is a type property signature, not a member read; lint proves it is not reported.

### D2. Gap 2: exempt only the URL argument of the six request methods

Replace the `CallExpression[callee.object.name='httpClient']` exemption in BOTH existing selectors with the URL position:

- `get|post|put|patch|delete`: the node is the FIRST argument — `CallExpression[callee.object.name='httpClient'][callee.property.name=/^(get|post|put|patch|delete)$/] > Literal:first-child` (and the `TemplateLiteral` twin).
- `request`: axios's `request(config)` takes a config object, so its URL argument is the `url` property of the first argument — `CallExpression[callee.object.name='httpClient'][callee.property.name='request'] > ObjectExpression:first-child > Property[key.name='url'] > Literal` (and twin). No `httpClient.request` call exists today; the case exists in the selftest so the exemption is tested, not assumed. **For `request` this is a deliberate WIDENING, not a narrowing** (design-gate round 1): today's exemption covers only a DIRECT child of the call, so the current guard REPORTS `httpClient.request({ url: "/api/x" })` (the Literal sits inside an ObjectExpression). The ticket lists `request` among the methods whose URL argument is allowed, and `url` is that argument for axios's `request(config)`, so the new allowance is intended. A direct string argument `httpClient.request("/api/x")` is reported (axios would read it as a config, not a URL). The red-premise run therefore shows this must-not-report case failing too; that failure is expected and annotated.

Everything else on `httpClient` is reported: a `/api` string as the second argument (`httpClient.post("/api/x", "/api/y")`), as a config value (`httpClient.get("/api/x", { baseURL: "/api" })` is already reported because it is not a direct child), and on any other member (`httpClient.foo("/api/x")`, `httpClient.getUri({ url: "/api/x" })`). `apiUrl(...)`'s exemption is unchanged (single typed parameter).

The executor confirms `:first-child` semantics in this esquery version with the selftest (must-report `httpClient.post("/api/x", "/api/y")` reports exactly one message, on the second argument; must-not-report `httpClient.post("/api/x", body)`). If `:first-child` misbehaves, use `:nth-child(1)`; if neither works, a local rule; record which.

### D3. Gap 3: report a later template part that starts with `/api`

Add a third `no-restricted-syntax` selector in the SAME HEL-2117 block (so the override harness still covers it) that reports a `TemplateLiteral` in which any NON-first `TemplateElement` has `value.raw` matching `^/api(/|$)`, with the same narrowed exemptions as D2 (direct URL argument of the request methods, `request`'s `url`, `apiUrl(...)`). Candidate: `TemplateLiteral:has(> TemplateElement[value.raw=/^\/api(\/|$)/]:not(:first-child)):not(<D2 exemptions> > TemplateLiteral)`. The executor may instead widen the existing `quasis.0` selector to "any quasi" if that is simpler, as long as the existing must-report/must-not-report cases stay green and the mutation for gap 3 still goes red. Only a part that STARTS with `/api` counts (`` `${x}?next=/api` `` is not a root-relative URL head); a non-first part that starts with `/apiary` is not reported (selftest case).

**Implemented (D2/D3 outcome):** `:first-child` works in this esquery (the `post("/api/x", "/api/y")` case reports exactly once at column 27). D3 took the "add a third selector" option, so the `quasis.0` selector is unchanged and mutation (g) simply removes the new selector. The exemption is built once by a helper (`allowedApiUrlParent`) in `eslint.config.cjs` and shared by all three selectors. D1: `no-restricted-properties` reports the dot, bracket and destructured reads (proved by the check script), so no local rule was needed.

### D4. Proof shape

- **Premise red (before any eslint change):** add the new cases to `scripts/check-api-url-guard.mjs` locally, run it against the unchanged config, and save the verbatim stdout+stderr with the Write tool to `openspec/changes/close-api-url-guard-gaps/evidence/red-premise.txt`. Commit ONLY that `.txt` first (the pre-commit hook runs the check script, so committing the new cases before the rules exist would be refused). The output must show each gap's must-report case(s) failing.
- **Mutations (selftest):** `check-api-url-guard.selftest.mjs` gains three fixture configs, each built from the real config with one new piece removed: (e) the `no-restricted-properties` block filtered out → red naming the gap-1 case; (f) the D2 exemption reverted to the old wide `CallExpression[callee.object.name='httpClient']` form (string-replace in the loaded config objects) → red naming the gap-2 case; (g) the D3 selector removed → red naming the gap-3 case. Each asserts the failing case name appears in stderr. Existing (a)-(d) unchanged and green.
- **Green:** `node scripts/check-api-url-guard.mjs`, `node scripts/check-api-url-guard.selftest.mjs`, `npm --prefix frontend run lint` (zero warnings), raw output saved to `evidence/green.txt`.

### D5. Messages and comments

New messages name HEL-2132 and the fix (`apiUrl()` / `apiOrigin()` / pass the path as httpClient's URL argument). The block comment above the HEL-2117 guard is updated to describe the three closed gaps and keep the HAZARD note; the known-gap sentence keeps only the concatenation gap.

## Risks / Trade-offs

- [A selector that is subtly wrong passes the selftest only for the cases written] → each gap has at least two must-report and one must-not-report case, and each is shown red by its own mutation.
- [`no-restricted-properties` added later in another block for overlapping files would replace this entry] → the gap-1 mutation case (e) plus a comment beside the block mirrors the existing HAZARD note.
- [Narrowing gap 2 flags an existing call site] → enumeration found none; `npm --prefix frontend run lint` at zero is the gate. Any site found is moved to the URL argument or `apiUrl`, never disabled without a reason.

## Gate-Chain Implications Checklist

`scripts/check-api-url-guard.mjs` and `scripts/check-api-url-guard.selftest.mjs` are invoked by `.husky/pre-commit` (and CI), so this change is a gate-chain change (CON-132). Neither script is newly wired: the hook lines already existed from HEL-2117, only the scripts' contents changed.

- **What does it execute?** `check-api-url-guard.mjs` loads ESLint's Node API from the repo root's `node_modules` and lints about 25 in-memory snippets (`lintText`) against the real `eslint.config.cjs` (or a fixture config passed as argv[2]); it runs no git command and spawns nothing. `check-api-url-guard.selftest.mjs` spawns `node check-api-url-guard.mjs` once on the real config and once per mutation fixture config (b) to (g).
- **What environment does it inherit, and from where?** Under the hook it inherits git's hook environment, including `GIT_DIR` and `GIT_INDEX_FILE` in a linked worktree, plus the caller's `PATH` and `TMPDIR`. It reads none of them: paths derive from its own file location (`import.meta.url` to `repoRoot`) and the working directory is passed to ESLint explicitly (`cwd: repoRoot`). It reads no `.env` file and no git state.
- **Does it write anything outside its own sandbox?** The check script writes nothing, only stdout and stderr. The selftest writes one fixture `eslint.config.cjs` per mutation into a `mkdtempSync` directory under `os.tmpdir()` (which follows `TMPDIR`), and removes it in a `finally`. The fixtures `require` the real config by absolute path. Nothing is written inside the repo, the index or `.git`.
- **Does it behave differently from a linked worktree than from a main checkout?** No. `repoRoot` is computed from the script's own location, so in a linked worktree it lints that worktree's `eslint.config.cjs` and its `node_modules`, the same as a main checkout. It never calls git, so an inherited `GIT_DIR` has nothing to corrupt. The isolation test confirms it.
- **What happens on its first run?** There is no state to initialise: the first run is the same as every later run. It exits 0 and prints `OK` on a correct config, and exits 1 with the failing case names on stderr otherwise. In a fresh worktree it needs `npm ci` to have installed `eslint` at the root; without it the `createRequire` load fails loudly (non-zero), not silently. The isolation run under a hook-shaped environment passed for both scripts (`scripts__check-api-url-guard.mjs.md` and `scripts__check-api-url-guard.selftest.mjs.md` in the run's `gate-chain-isolation-evidence` directory).

## Migration Plan

None (lint config only). Rollback is reverting the commit.

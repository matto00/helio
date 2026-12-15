## Standing Constraints

(none yet)

## 1. Setup and premise

- [x] 1.1 In the worktree run `nice -n 19 npm ci` at the repo root and `cd frontend && nice -n 19 npm ci`; confirm `node scripts/check-api-url-guard.mjs` and `node scripts/check-api-url-guard.selftest.mjs` are green on the unchanged config (raw output kept for 3.3).
- [x] 1.2 Re-run the design.md enumeration against the branch head (read-only script kept in the main checkout's `.concertino/scratch/HEL-2132/`, e.g. `enumerate.mjs`) and record the rows in design.md's enumeration table; any non-zero row for gaps 2/3, or any `VITE_API_BASE_URL` read outside `config/env.ts`, is decided in design.md before 2.x. Verify: table updated with the branch-head SHA.
- [x] 1.3 Add the new cases to `scripts/check-api-url-guard.mjs` (gap 1: dot, bracket and destructured reads of `VITE_API_BASE_URL` in a services file must report `no-restricted-properties`, and the same read in `frontend/src/config/env.ts` must not; gap 2: `httpClient.post("/api/x", "/api/y")`, `httpClient.foo("/api/x")`, `httpClient.getUri({ url: "/api/x" })`, `httpClient.request("/api/x")` must report, `httpClient.post("/api/x", body)` and `httpClient.request({ url: "/api/x" })` must not; gap 3: `` fetch(`${base}/api/x`) ``, `` const u = `${a}${b}/api`; `` must report, `` `${x}/apiary` `` and `` `${x}?next=/api` `` must not). Run it against the UNCHANGED config and save verbatim stdout+stderr with the Write tool to `openspec/changes/close-api-url-guard-gaps/evidence/red-premise.txt`. The gap-1 cases need a rule-id parameter (`no-restricted-properties`); the existing loops hard-code `no-restricted-syntax`. Assert the gap-2 `post("/api/x", "/api/y")` case reports exactly one message, on the second argument (count/column check, not `some()`). Verify: the file shows every gap-1/2/3 must-report case failing, plus the `httpClient.request({ url: "/api/x" })` must-not-report case failing (EXPECTED: today's guard reports it; D2 widens `request` deliberately), annotated as expected in a short header line written above the verbatim output.
- [x] 1.4 Commit ONLY `evidence/red-premise.txt`. The pre-commit hook runs the check against the WORKING TREE, so first `git stash push -- scripts/check-api-url-guard.mjs`, commit, then `git stash pop` (the script change lands with 2.x). If the hook still refuses, keep the .txt as evidence, say so in the PR, and do not bypass with `-n`. Verify: `git show --stat HEAD` lists just that file.

## 2. Close the gaps (eslint.config.cjs)

- [x] 2.1 Gap 1 (design D1): add the `no-restricted-properties` block ignoring `frontend/src/config/env.ts` and test files. Verify: 1.3's gap-1 cases pass.
- [x] 2.2 Gap 2 (design D2): narrow the `httpClient` exemption in both existing selectors to the first argument of get/post/put/patch/delete and the `url` property of `request`'s first argument. Verify: 1.3's gap-2 cases pass and the HEL-2117 cases stay green.
- [x] 2.3 Gap 3 (design D3): add (or widen to) the selector reporting a non-first template part starting `/api`, with the D2 exemptions. Record in design.md which option was taken; if the `quasis.0` selector is widened, mutation (g) must restore the `quasis.0` form (not delete the selector) so the existing first-part cases stay green and (g) is red for the gap-3 reason only. Verify: 1.3's gap-3 cases pass.
- [x] 2.4 Update the block comment (design D5). Verify: comment names the closed gaps and keeps the HAZARD note.

## 3. Mutations and green

- [x] 3.1 Extend `scripts/check-api-url-guard.selftest.mjs` with (e) gap-1 block removed, (f) gap-2 exemption reverted to the wide form, (g) gap-3 selector removed, each asserting a non-zero exit and the failing case name in stderr (design D4). Verify: selftest green on the real config.
- [x] 3.2 Show each mutation red by hand as well: for each of (e)/(f)/(g) write that fixture config (loading the real config by absolute path, as the selftest does) under the MAIN checkout's `.concertino/scratch/HEL-2132/` (never /tmp, never the worktree), run the check against it and save verbatim output to `evidence/mutation-e.txt`, `mutation-f.txt`, `mutation-g.txt`. Verify: each shows a non-zero exit naming its gap's case.
- [x] 3.3 Run `node scripts/check-api-url-guard.mjs`, `node scripts/check-api-url-guard.selftest.mjs`, `npm --prefix frontend run lint` and save verbatim output to `evidence/green.txt`. Verify: all exit 0, lint zero warnings, no new line disables (or each new one carries a reason).
- [x] 3.4 Confirm no file this change creates or grows exceeds ~400 lines (`wc -l` on the three touched files recorded in `evidence/green.txt`).
- [x] 3.5 Write `files-modified.md` and commit the implementation (`HEL-2132 ...`).

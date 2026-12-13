## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c890fe5d0967c3992ce8ee3ec39d5b9d1e8b390a (base db6bf22f6, resolved live by resolve-review-base.sh).
Commits: 83902a3b9 (red), then c890fe5d0 (fix). Changed code: e2e/hel1819-form-live-region-gap.spec.ts and the new
e2e/support/formStackFixture.ts. Everything else is in the change dir. No frontend/, backend/, schemas/ or openspec/specs/ changes.

### Phase 1: Spec Review — PASS
- AC1 (root cause with a probe): I checked this myself against the four downloaded CI traces
  (scratch/HEL-2109/trace1, tr2, tr3, tr4) with my own jq pass, not the executor's probe.cjs. In every trace the test's
  `POST /api/panels/:id/submit` is 429: 22:24:17.930Z (run 49032421961), 00:26:36.739Z (PR #1443),
  01:45:04.293Z (PR #1445) and 02:09:38.073Z (run 49053094522). Each 429 is on the owner session cookie (2e897d19,
  94b28ec8, 737d9bff, 5c1e0304). The page DOM snapshot of each trace holds `Rate limit exceeded` in the
  `form-panel-view__alert` region. The submit times match the CI log failure lines of jobs 150819314394, 150859044445
  and 150875728760 (each failure comes about 6-7 s after its submit). Job 150886537532's log was not downloadable, so
  that failure rests on its trace artifact alone, as probe-ci.txt says. My naive dedupe counts 105-111 cookie-bearing
  owner entries plus 8-9 entries with no cookie header, against probe-ci.txt's 125-132. My `sort -u` collapses
  same-millisecond duplicates, so the totals are not directly comparable. The conclusion (the owner is at the limit
  and the submit is 429) holds either way.
- AC2 (fix whichever is wrong): the product is correct, because a refused submit shows its error in the alert region.
  The fix is test-only and follows design D4.
- AC3 (red before, green after): the red commit 83902a3b9 comes before the fix commit, and its only e2e change is the
  counter and guard on the unmodified layout (`git diff db6bf22f6 83902a3b9 -- e2e frontend backend`: 1 file, +22/-1).
  I re-ran the red commit's spec myself in a detached scratch worktree against the lane stack. It failed 2/2 repeats on
  the owner guard (117 and 119 charged requests in one 60 s window, target 90) from natural traffic alone. This
  satisfies C1.
- AC4 (C11 line): pr-notes.md says the C11 line is obsolete, so the driver removes it.
- Constraints: C1 is honored (the red is the guard on natural traffic; the induced burn appears only as supplementary
  evidence). C2 is honored: the counter is context-scoped per principal and attached in `newActor` before
  registration. It runs through cleanup and is asserted per principal in `dispose`.
- All tasks are checked and match the diff. No scope creep.

### Phase 2: Code Review — PASS
Gates, run fresh in WORKTREE_PATH:
- `eslint --max-warnings 0` on both e2e files: exit 0.
- `npm run lint`: exit 0.
- `prettier --check` (e2e files and change dir) and `npm run format:check`: both pass.
- `tsc --noEmit -p e2e/tsconfig.json`: exit 0. `npm run typecheck`: exit 0.
- `check:e2e-user-cleanup`, `check:e2e-evidence-paths`, `check:e2e-types`, `check:openspec`, `check:repo-integrity`:
  all exit 0.
- The frontend/backend gate lists do not trigger: no frontend/** or backend/** files changed.

Review findings:
- HEL-1819 geometry assertions are intact. The only edits inside the test bodies are the `dashboardId` parameter on
  `openStack`, the per-test `startStack` and the new 2xx submit assertion.
- Nothing is relaxed. `test.setTimeout(90_000)` and `waitForTimeout(1500)` are unchanged, there is no new timeout and
  no backend or rate-limit change.
- Cleanup (`cleanupStack`) deletes in dependency order: dashboard, then pipeline, then the 3 sources. Each call goes
  through `deleteOk`, which asserts status < 300 with the body in the message. Before this fix the pipeline leaked and
  the chart-source delete returned 409. Cleanup runs in `afterEach`, so it also runs after a failed body.
- The real submit's `waitForResponse` is registered before the click and asserted < 300 before the status text is
  checked, so a future 429 names itself.
- The route-fulfilled 400 is marked uncharged.
- File sizes: 244 and 200 lines, both under the ~400-line budget.
- No `any`, no dead TODOs.

### Phase 3: UI Review — N/A
No UI-affecting trigger matched: the change is e2e-only. I still re-ran the full spec file on the lane stack (DB
helio_hel2109, ports 7541/10448, 2 workers, `--repeat-each=4`, no load): **16/16 passed**. Per-principal worst windows:
- gap-light-owner and gap-dark-owner: 64-66
- live-region-owner: 35
- heights-owner: 20
- heights-viewer: 38-41

There were 0 x 429 everywhere. I stopped the servers with stop-servers.sh and removed the scratch red worktree.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- e2e/support/formStackFixture.ts:25 exports `FORM_TITLE`, and :27/:33 export `Actor`/`newActor`, but nothing outside
  the file imports them. Drop the `export` keywords.
- `FormStack.create` (formStackFixture.ts:166-180) can fail partway through seeding, after the owner context exists.
  `stack` is then still unset, so `afterEach` neither closes that context nor deletes the partial seed. The test still
  fails loudly (`postJson` asserts), so this is only residue in a failure path.
- evidence/red-guard.txt says repeat0's guard message was "cut from this capture". The red holds anyway: my
  independent re-run of 83902a3b9 failed 2/2 with 117 and 119.

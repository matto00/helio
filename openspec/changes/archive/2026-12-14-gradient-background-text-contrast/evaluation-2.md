## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `0b20094655482e289514fb2857cad628253e6a54`, one commit on top of cycle 1's `9c83e2736`. That commit
contains only e2e restructuring and planning artifacts. The CSS, DESIGN.md and frontend code are unchanged since cycle
1, which passed them in evaluation-1.md.

### Phase 1: Spec Review — PASS

- **Cycle 1 CR1 (split per design D5): resolved.** The two cross-filter tests now live in
  `e2e/hel2120-text-contrast-crossfilter.spec.ts`. The phone tests are split into `-phone-light` and `-phone-dark`
  spec files, which share `e2e/support/hel2120-phone.ts` (`registerPhoneTests(theme)`). design.md D5, proposal.md
  Impact, tasks.md, files-modified.md and measurements.md are all updated.
- **Per-file runtimes from my own run** (4 files, 12 tests, `--workers=2`, 1.7 m wall, 12 passed, 0 x 429). Summed test
  time per file:

  | File        | Time  | Executor's claim |
  | ----------- | ----- | ---------------- |
  | desktop     | ~71 s | 66 s             |
  | crossfilter | ~65 s | 59 s             |
  | phone-light | ~33 s | 33 s             |
  | phone-dark  | ~33 s | 33 s             |

  Every file is under the 100 s threshold.
- **Request counts are unchanged**: empty state 30-34, banner 33, cross-filter 86, phone 69-72.
- **Non-blocking suggestions from cycle 1 are done.** The cohesion screenshots are persisted, and I confirmed the
  three files exist under `.concertino/runs/HEL-2120/evidence/e2e-evidence/HEL-2120/`. The "Not sampled" note is closed.
- **Ticket ACs**: unchanged from cycle 1, all still met.

### Phase 2: Code Review — PASS

Gates I ran fresh:
- `npm run lint`: clean.
- `npm run format:check`: clean.
- `npm run check:e2e-types` (tsc over `e2e/`): clean.
- `check:e2e-evidence-paths` and `check:e2e-user-cleanup`: clean (453 e2e files scanned).
- `check:e2e-prod-build-projects`, `check:eslint-ts-rules`, `check:spec-structure`, `check:openspec`: clean.
- `check:e2e-shard:selftest`: 28 cases pass.
- jest and the frontend build were not re-run. No `frontend/**` file changed since cycle 1, where both passed.

**Claim: phone tests registered from a support module.** I checked it and it does not cause a problem.
- In `npx playwright test --list --reporter=json --project=dev`, the phone tests' location is
  `support/hel2120-phone.ts:39`. The **top-level file suite**, however, is `hel2120-text-contrast-phone-light.spec.ts`
  and `-phone-dark.spec.ts`. The list has 0 errors, and no top-level suite has a `support/...` file.
- The e2e shard tooling keys everything on the top-level suite's `file`:
  - `filesFromList` (`scripts/e2e-shard/partition.mjs`) uses it for discovery and partitioning.
  - `testsOf`/`fileSumsForRun` (`scripts/e2e-shard/attribute.mjs`) use it to weight results, with `top.file`.
  - So both phone spec files are discovered and assigned exactly once, and their durations are weighted to the spec
    files, never to the support module.
- `node scripts/e2e-shard.mjs plan` puts all four hel2120 files on legs: crossfilter on leg 3, desktop on leg 4,
  phone-dark on leg 5, phone-light on leg 8. Each gets the 55 s default until weights are regenerated, close to the
  measured 33-71 s.
- The leg's anchored file selector `/(^|\/)e2e\/hel2120-text-contrast-phone-light\.spec\.ts$/` lists exactly the 2
  light tests ("Total: 2 tests in 1 file"). So when a leg selects that file, the tests do run.
- Title paths include the theme and are unique, so `attributeFile`'s title-based re-attribution cannot be ambiguous.
- The support file is not matched as a spec: it is not `*.spec.ts`, and it never appears as a top-level suite.
- The only visible side effect is cosmetic: the list reporter prints `support/hel2120-phone.ts:39` as the test location.

**Claim: the `toPass()` wrapper is bounded and cannot hide a real failure.**
- It is bounded: `toPass({ timeout: 20_000 })` with Playwright's default backoff intervals. Each attempt is
  `clickPieChart` (1.2 s settle, then a click) followed by `expect(dialog).toBeVisible({ timeout: 2_000 })`.
- It cannot hide a real failure:
  - It wraps only the setup step that opens the Inspect dialog.
  - Every contrast, uniformity, theme-base and no-plate assertion runs after it, unwrapped.
  - If the dialog never opens (a real cross-filter or Inspect regression), the test fails at 20 s with the last
    attempt's error.

### Phase 3: UI Review — PASS

No UI-affecting code changed since cycle 1, so the cycle 1 Phase 3 findings stand: both themes, strong and mild
gradients, desktop and 390, 0 console errors. The four spec files re-ran green against the running app (dev 7552,
backend 10459, lane DB helio_hel2120). I stopped the servers afterwards with stop-servers.sh.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `registerPhoneTests` calls `test.setTimeout(240_000)` inside the exported function. It works because the function is
  only called at a spec file's top level. A one-line JSDoc warning not to call it inside a `test`/`describe` body would
  stop it being reused wrongly. The existing comment says "called from the spec file's top level", which is nearly
  enough.
- If the double click ever shows up as a flake: a late-opening dialog on one attempt (slower than 2 s) could be closed
  by the next attempt's click on the backdrop. `toPass` still converges or fails loudly, so this is no correctness risk.

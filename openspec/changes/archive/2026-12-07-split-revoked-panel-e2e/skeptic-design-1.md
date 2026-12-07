## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 0aea45ef668aa084b7871dd80a67625459688085 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-revoked-panel-e2e/hel-2013`.
- **The spec under change**: `e2e/hel1863-revoked-creator-output-panel.spec.ts` is 233 lines, with one test at :47.
  The design's six-step Context matches the file. Seed is :50-134, owner :137-159, phone :163-187, viewer :190-196
  and share :199-231. D5's line count is correct.
- **Driver's CI failure claims (checked, they hold)**:
  - main run 47738079856, attempt 1, job `e2e (6)` 146362716006 failed with `Test timeout of 30000ms exceeded`
    at `hel1863-revoked-creator-output-panel.spec.ts:220:23`. That line is `sharePage.reload()` in the share
    light/dark loop. The first throwaway user was registered at 03:08:41.1 and the test was marked failed at
    03:09:12.8. Attempt 2's `e2e (6)` passed, so the failure was transient.
  - main run 47780815351, attempt 1, job 146499077994 also failed with `Test timeout of 30000ms exceeded`. The
    pending step was `getByText('Unavailable', { exact: true })).toBeVisible()`, the share page's first assertion.
    The error is the TEST timeout, not the 5 s expect timeout. That supports the design's "accumulated cost"
    hypothesis over a single slow boot wait (the HEL-1850 mechanism). D1 still treats this as unproven, which is
    right.
  - I did not re-derive the "~26.5 s green" figure. Task 1.2 measures it, so it is correctly left as a claim.
- **Sharding / parallelism**: `playwright.config.ts` sets `fullyParallel: false`, `retries: 0`, `timeout: 30_000`
  and 2 workers on CI. CI's `e2e` matrix (8 legs) runs `scripts/e2e-shard.mjs`, which partitions spec FILES by
  weight, so a serial describe cannot be split across legs. This spec has no row in `e2e/shard-weights.tsv`
  (the CI log shows `48s ... (defaulted)`). Splitting tests inside the file does not change that.
- **beforeAll timeout in the installed Playwright (1.55.1, resolved from the main checkout's node_modules)**:
  `playwright/lib/worker/workerMain.js:424` gives each hook its own slot,
  `{ timeout: this._project.project.timeout, elapsed: 0 }`. So the plan's premise holds: a `beforeAll` gets its
  own 30 s that is separate from each test's budget. A `beforeAll` failure sets `_skipRemainingTestsInSuite`,
  which matches D2's stated risk.
- **User cleanup**: `e2e/support/auth.ts:48-67`. `registerUser` calls `recordRegisteredUser(res)` right after the
  201, writing to the per-run registry. The global teardown (`userRegistry.globalTeardown.ts`) deletes by recorded
  id. Moving registration into `beforeAll` keeps exact-id cleanup, and users outlive the file's tests as required.
- **HEL-1850 method exists**: `openspec/changes/archive/2026-12-05-bound-boot-wait-commit-specs/` and
  `2026-12-06-deterministic-source-rows-deadlock-spec/contention-runs.txt` define "condition (i)".
- **Coverage of each AC by tasks**:
  - AC1: D2 lists the four audience tests, and task 3.3 maps coverage line by line.
  - AC2: D2 and D3 forbid weakening any assertion. Task 2.3 requires a measured justification for any timeout.
  - AC3: tasks 1.3 and 3.2 measure locally (unloaded and under condition (i), at least 5 runs each), and task 3.4
    covers the PR's CI.
  - AC4: driver-owned, correctly excluded in proposal Non-goals.
  - No placeholders, TODO or TBD. No contract or schema change is needed; the change is test-only (skip_specs).
- **Red evidence and mutations**: D1, D4 and task 1.5 define red per lane-brief C12 (step timeline under contention,
  committed as `.txt` before restructuring). Each split test has a concrete mutation.
- **STOP condition**: a product-caused slow step stops the lane (D1). This matches the lane brief.

### Verdict: CONFIRM

### Non-blocking notes

1. D2's reason for serial mode is imprecise. With `fullyParallel: false` the file's tests already run in one worker,
   and `beforeAll` runs once per worker. What `mode: "serial"` adds is this: after a failure the rest are skipped
   instead of a fresh worker re-running `beforeAll` and re-seeding for the remaining tests. Either is acceptable.
   The executor should state the real reason in the final design text rather than "needed so the fixture is seeded
   once".
2. The seed's pipeline-run poll (`timeout: 30_000`, spec :106) sits inside a `beforeAll` whose own slot is also
   30 s. A slow run would hit the hook timeout before the poll's own message. Task 1.3 should time the poll on its
   own. If the seed approaches the slot, set an explicit `beforeAll` timeout (task 2.3) or shorten the poll so its
   named failure still surfaces.
3. D2 does not say whether pages are shared across tests or opened per test. A page per test adds a page boot each
   time, which is a cost under contention. A shared page couples state, for example the phone test today inherits
   the owner's `dark` localStorage and viewport. Pick one and say so. Make sure the share test's request listener
   is attached before the share page's first `goto` and covers both theme reloads, exactly as :199-224 do today.
4. D3 (theme via `addInitScript`/localStorage before goto): keep the per-theme `data-theme` assertion on the owner
   page. The share loop has no `data-theme` assertion today, and adding one would be a strengthening, which is
   allowed. Do not remove a reload if that would change what the screenshot captures.

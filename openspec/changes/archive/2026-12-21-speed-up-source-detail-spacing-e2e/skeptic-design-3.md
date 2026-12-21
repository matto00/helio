## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: the uncommitted change dir `openspec/changes/speed-up-source-detail-spacing-e2e/` (ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml, workflow-state.md) on worktree HEAD d8260a94772ba6ca4579c0c0edfe515b79185792. `git status --short` shows only the untracked change dir. Spawn-cwd guard: READY.

### What I verified (with evidence)

- **CI ground truth, main run 50858558617, e2e (14).** I read it with `gh api --allow-escape-sequences repos/{owner}/{repo}/actions/jobs/<id>/logs`, stripped ANSI codes and grepped. I saved nothing.
  - **Job 156973962385 (attempt 1).** `:145` desktop failed at 31.0 s. Phone passed at 27.1 s.
  - **Job 157010731153 (attempt 2).** `:145` desktop failed at 30.8 s. Phone passed at 27.1 s.
  - **Failure mode, both attempts.** `Test timeout of 30000ms exceeded.` then `apiRequestContext.delete: Request context disposed.` at spec 236:29.
  - **Attempt 2 desktop timestamps.**
    - Register at 18:37:23.44, first M line at 35.06 (+11.6 s).
    - Light `sql reclosed` at 41.11. Dark `rest closed` at 47.35.
    - Last M line at 52.62, then ✘.
  - **Attempt 2 phone timestamps.** Last M line at 21.08 and ✓ at 21.49, so the cleanup takes under 0.4 s.
  - **Conclusion.** Every phase is a page load plus sub-second measurements. No single step stands out. This matches the design's Context section and the driver's claims (30.8 s desktop, 27.1 s phone, cut off in the `finally` after every M line).
- **HEL-2172 investigation** (`/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/hel2010-flake-investigation.md`):
  - Local runs take 8-13 s, and CI is about 2.4x slower.
  - The passing main run 50115181706 took 18.5 s (desktop) and 16.9 s (phone).
  - The /api request multisets on head and base are identical.
  - The ticket and the design cite these figures accurately.
- **Spec file** `e2e/hel2010-source-warning-spacing.spec.ts` (353 lines). Lines 145-241 match the design's description:
  - per theme: `/sources` plus `setTheme`, REST, SQL;
  - totals: 6 app loads plus 2 for the login, 4 open/close cycles, 4 screenshots;
  - the M tag `${viewport.name}|${theme}` at :154;
  - the cross-source check `near(sqlActions, restActions)` at :207;
  - TOLERANCE 1 (:18, :128-133).
- **Supporting code the plan relies on:**
  - `registerAndLogin` calls `uiLogin` (`e2e/support/auth.ts`). `uiLogin` loads `/login` and waits for `/home` (`e2e/support/isolateLivePage.ts`), so that is 2 page loads.
  - `uniqueEmail` adds a timestamp and a random number, so per-theme tests cannot collide.
  - The `addInitScript` theme pattern exists at `e2e/hel1260-orphan-owner-repair.spec.ts:62` (and :145).
  - `db.cjs` `dbConnection` throws without `E2E_DATABASE_URL`/`DATABASE_URL` and strips `jdbc:`, as tasks C1 says.
  - `playwright.config.ts` sets `timeout: 30_000`, `retries: 0` and `fullyParallel: false`.
- **Round-2 change requests:**
  1. Addressed. D3.5 and task 3.1 forbid `test.slow()` and `test.setTimeout` during the scaled runs. If a split test fails at T, the executor stops and escalates with the durations, without re-tuning T or repeating the run.
  2. Addressed. proposal.md now says `test.slow()` is added only after a D4 escalation is answered.
  3. The non-blocking notes were also taken up:
     - the shard-weight risk now states the extra cold login per viewport;
     - task 1.2 names `--allow-escape-sequences`.
- **AC coverage:**
  - AC1 → D0 and task 1.2: CI-first breakdown, the last-M-to-timeout window, and a product-finding stop.
  - AC2 → D1, D2 and task 2.1. The per-theme split is justified because a per-source split would weaken :207.
  - AC3 → task 2.1 (M-label set diff, `near(`/`expect` counts) and task 3.2 (mutation b covers :207).
  - AC4 → D4 and task 3.3: four CI timings, each at most 20 s, with escalation set in advance.
  - AC5 → task 2.2.
- **Scope and contract.** Test-only, one file, `skip_specs: true`, no API or schema change. `e2e/shard-weights.tsv:199` is keyed by file (106 s), so renaming the test titles does not affect sharding. The only other references to the title are in archived change evidence.
- **Projection check (my own arithmetic from attempt 2).** One split test ≈ 11.6 s (login, seed, `/sources` and REST) minus about 3 s for the dropped `/sources` load, plus about 6 s for one theme's REST+SQL phase, plus under 0.5 s of cleanup. That gives about 15 s on a runner this slow, which is consistent with D4's 15-18 s and under its 20 s threshold.

### Verdict: CONFIRM

The plan is sound and specific enough to implement. Every factual claim I checked holds against the CI logs, the spec file and the support code. The red/green evidence path is closed in both directions:
- **Red:** if it is not red at T, the executor escalates.
- **Green:** if it fails at T, the executor escalates, with no `test.slow()`.

The CI headroom check is pre-registered.

### Non-blocking notes

- **The green at T may fail locally from noise alone.** By D3's rule, T = 0.75 × the *minimum* of three local runs. The split tests keep the fixed per-test costs: a new browser context, register, seed and `psql`. So locally they may come in nearer 0.55-0.65 × the old duration than 0.5. Local durations also swing 8-13 s (60%), and three other lanes share the desktop. One of the four split tests could therefore exceed T without anything being wrong with the change.
  - The plan handles this safely: it escalates and never passes vacuously.
  - The orchestrator should expect this escalation as a possible outcome and answer it with the measured ratio of split duration to old duration. Re-tuning T is not the answer.
  - Running the scaled red and green back to back, under the same system load, reduces the risk.
- **Task 3.2 does not say which timeout or `--grep` the mutation runs use.** The default timeout with `--grep "source detail panel"` is the natural choice. State it in the evidence file header.
- The lane-constraints line saying that db.cjs falls back to the shared DB is still stale; `db.cjs` throws. Rounds 1 and 2 already noted this, and it is harmless.

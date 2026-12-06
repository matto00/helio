## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 8fa37ce768466cb3a49e51a34503a2cbc5633a1a (planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/e2e-boot-wait-commit-specs/HEL-1988`.
- Read ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (`skip_specs: true`), workflow-state.md.
- **`waitUntil: "commit"` file list (design: 8 files).** `grep -rln 'waitUntil: "commit"' e2e` returns exactly the 8 named: hel1562, hel1633, hel1634, hel1678, hel1724 specs; support/hel1665-home-phone-stability.ts, homeBootTimeline.ts, homeLoadProbe.ts. Sites: hel1634:178 (`waitForURL`, not `goto`), hel1678:55, hel1724:63, hel1665 support:61, hel1562:88-89. Claim holds.
- **hel1763 line numbers.** `e2e/hel1763-output-editor-preview-scroll.spec.ts:158` is the desktop test; line 73 is `await expect(canvas).toBeVisible();` inside `openEditor`, which uses plain `page.goto` (load). Claim holds.
- **hel1631 line numbers.** Spec:48 is the server-only-step test; line 79 is `expect(requests.filter((r) => !r.includes("/draft-preview"))).toEqual([]);`. `e2e/support/hel1631-draft-mode.ts` exists. Claims hold.
- **CI runs (read-only `gh run view`/`gh api`).** 47578386499 head bbd25d47c, 47593711850 head 8fa37ce76, both final conclusion success on attempt 2. Attempt-1 failed jobs: `e2e (5)` (job 145856937254) and `e2e (7)` (job 145905742631). Claims hold.
- **Artifact ids.** All exist, none expired: report-shard-5 15958540239 (expires 2026-12-12), json-shard-5 15958340741 and 15957979367, report-shard-7 15963858682 (expires 2026-12-13). Claims hold.
- **Failures confirmed from attempt-1 JSON** (downloaded to main-checkout scratch `.concertino/scratch/HEL-1988/skeptic/`): json 15958340741 -> stats expected 158 / unexpected 1; `hel1763...:158`, `toBeVisible` on `.output-preview-pane__chart canvas`, element(s) not found, 5000 ms, line 73. json 15964257126 -> `hel1631...:48`, line 79 received one `GET /api/pipelines/<id>/steps/<stepId>/preview`. Both carry `trace` and `error-context` attachments, so design Decision 2/3's "read the trace first" is feasible.
- **HEL-1850 evidence bar.** Archive `2026-12-05-fix-home-shelf-e2e-flake/evidence-base-red.txt` lines 7-11 define condition (i) exactly as design cites (two `taskset -c 0,1 nice -n 19` busy loops + spec at `--workers=2`).
- **AC coverage.** AC1 -> tasks 3.1-3.3 (`audit.txt`, includes the two named flakes per design Goals). AC2 -> 5.1 plus 4.3 mutation revert. AC3 -> 1.1-1.3 with an explicit ESCALATION path if unreproducible. Driver addition (hel1631) -> 2.1-2.3, product race reported or fixed only with red-first jest. "Do not change a spec you cannot show red" -> C15 and Decision 4. No placeholders or TBDs that block implementation. Non-goals exclude timeout bumps and shard rebalancing, so there is no scope drift.

### Verdict: CONFIRM

### Non-blocking notes (executor should apply)

1. **Read attempt 1 from the artifacts, not the job log.** `gh run view 47578386499 --job 145856937254 --log` returned attempt 2's log, not attempt 1's. It showed `159 passed`, with timestamps 23:05-23:20, but the attempt-1 job ran 22:42:25-23:00:14 (and attempt 2 is job 145862885899, 23:03-23:20). Map artifacts to attempts by expiry time. Attempt 1 is shard-5 json 15958340741, runner 15957669575, report 15958540239; and shard-7 json 15964257126, runner 15964306943, report 15963858682. The design's "two ids, one per attempt" does not say which is which.
2. **Pin DEV_PORT/BACKEND_PORT on every Playwright run.** `playwright.config.ts:9` defaults `DEV_PORT` to 5173 and only warns, so evidence could be measured against the wrong server. C14 pins the DB but not the ports. Export `DEV_PORT=7420 BACKEND_PORT=10327` in the same command as every condition-(i) run.
3. **hel1631 test-race fix: prove the request is deterministic before a hard wait.** The attempt-2 (passing) run's counter logged `2 GET /api/pipelines/:id/steps/:id/preview` for this test, so saved-step previews are normally issued outside the recorded window. Before adding a bounded 30 s `waitForResponse` for "that" preview, show which step id it targets and that it is issued on every open. Otherwise the wait becomes a new 30 s flake when the request is absent or cached.
4. **`skip_specs: true` vs proposal.** The proposal says a capability delta is added if a hel1631 product fix lands. If that happens, flip `skip_specs` and add the delta in the same change.

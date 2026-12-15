## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: ea277ca85cfdd658bf3cc6cd85d44fc8479c9362 (diff base 6779ed801, resolved live via resolve-review-base.sh).

Verdict: ESCALATION
Question: Standing constraint C15 / design D5a requires the post-fix probe to show ZERO hits, or escalation before shipping. The post-fix probe had 2 stalls in 660 opens, both recovered by the retry. Should C15 be amended to "zero share-view stalls fail a test", or should this lane keep looking for a fix that stops the stall itself?
Options: amend C15 to "no test failures, n opens" and accept the one-retry guard; keep C15 as written (the lane must remove the stall itself, e.g. a Chromium pin/upgrade or a different render path, or park); free-form
Context: The CI evidence supports the root cause: a gdb stack in `cc::LayerTreeHost::WaitForProtectedSequenceCompletion` from `blink::PropertyTreeManager::DirectlyUpdateScrollOffsetTransform`, present in the raw hit lines of ci-hits-run49417662063.txt and ci-hits-run49427694105.txt. Vite answers, a new page answers, no crash. The flag screen found no browser-level mitigation. Pre-fix rate is about 1% per open (16/1680). The shipped fix retries a stalled viewer once in a fresh context. That is within D2's "fix or avoid the renderer wedge" (H3), but it cannot give zero stalls. ci-verify-run49431857605.txt shows 2 recovered stalls and 0 test failures in 660 opens. If the failure rate per open were still 1%, the chance of 0 failures in 660 opens would be 0.99^660, about 0.13%. So the data supports the claim "no stall fails a test". It does not support the C15 wording "post-fix zero hits". D5a's own instruction is "escalate rather than ship". The executor did not escalate. Instead it changed the claim in measurements.md section 2 ("the post-fix claim is 'stalls still happen ... but no stall fails a test'") and ticked task 2.5. Amending a design-gate constraint is outside the evaluator's authority.

### Phase 1: Spec Review — FAIL (pending the escalation)
- AC1 (where the time goes, from CI): PASS. The root cause comes from CI traces plus native captures, and the trace facts were re-derived (section 1).
- AC2 (fix the cause without hiding a slowdown; a raised timeout alone does not count): conditionally PASS. `test.setTimeout` went down from 180 s to 90 s. The guard fails a stall on both attempts in about 15 s (mutation-run2: `attempt 2 of 2`, 15 s). A deterministic product hang still fails the test. Residual risk: an intermittent product hang at rate q fails only at rate q^2, and the first-attempt stall is only an annotation plus a console.warn.
- AC3 (scroll: noise vs cost on the CI runner class, plain baseline, deliberate slowdown fails): PASS. 42+42 cold samples on gradient and plain boards show zero long tasks inside the scroll window. In mutation-run1, a 70 ms per-scroll-event block gives `median 73, perPass [72,73,73]` and FAILS. The old-shape stray 90 ms task passes.
- AC4 (repeat-each=10, 2 workers): PASS, re-run by the evaluator. color-kind gave 40 passed (3.9 m) and editor-share gave 60 passed (3.7 m). Every `HEL2029-PERF` line was medianMs 0. The executor reported 3.8 m before (color-kind) and 3.7 m before (editor-share), so runtime did not grow.
- Task 2.5 is ticked, but its text ("zero hits") is not met. That is a silent reinterpretation (see the escalation).
- C15 not honored as written (see the escalation). C2: one `sed -i` on a probe file (disclosed). C9: the CI red evidence (ci-hits-*.txt) was first committed in 760adff5e, together with the fix, not before it. The local no-repro red (probe-local-norepro.txt) was committed first, in 0945e56ac.
- Probe removal: PASS. No hel2151 probe file remains under `e2e/`; 6a9659dbc removed probe.ts, scroll-probe.ts, verify.ts and verify-a..f. Only the archived `evidence/hel2151-mutation.spec.ts.txt` remains, as intended.
- Scope: PASS. Only the two named specs and two new support files changed. The shared `hel2029-backgrounds.ts` is untouched. No workflow or shard-weight change.

### Phase 2: Code Review — PASS (with change requests on artifacts)
Gates were run fresh in WORKTREE_PATH. `npm run lint` exit 0, `npm run format:check` exit 0, `tsc --noEmit -p e2e/tsconfig.json` clean, and `check-e2e-evidence-paths.mjs` clean (469 files). No `frontend/**` or `backend/**` change, so jest, the frontend build and sbt are not triggered.
- The `// e2e-evidence-path: reviewed — callers pass evidencePath()` marker (hel2029-share-view.ts:91) is the documented escape hatch of scripts/check-e2e-evidence-paths.mjs:21. All three call sites do pass `evidencePath(...)`. Acceptable.
- Typing, DRY and size are fine: the new files are 92 and 109 lines. Comments explain why. No dead code.
- Evidence rawness: ci-verify-run49431857605.txt and ci-hits-*.txt contain filtered lines (only the HEL2151-* lines), not full stdout. Share tokens are replaced by `ELIDED-dummy`, an edit made in 6a9659dbc (ci-hits-run49417662063 +/-16 lines, ci-hits-run49427694105 +/-24 lines). Redacting the tokens is correct, but measurements.md:3 still says "saved verbatim" and does not disclose the edit.
- I checked the cancelled `e2e (1)` job of run 49431857605 myself. The second e-traced worker started at 01:05:32 and was cancelled at 01:09:47 by the job-level timeout, mid-loop and without a stall. Its last log lines are other specs passing, so the "11 completed workers" account is accurate. The `frontend` lint failure in that run came from the probe commit; at HEAD, lint passes.

### Phase 3: UI Review — N/A
No trigger path changed (only `e2e/**` and `openspec/changes/**`). I started servers only for the AC4 re-run, and stopped them with stop-servers.sh.

### Overall: ESCALATION

### Change Requests (to apply once the escalation is ruled on)
1. measurements.md section 2, "Hypotheses H1 (Vite/dev-server), H2 (tracing cost) and H4 refuted": the labels do not match design.md, where H1 = product, H2 = Vite, H3 = renderer wedge outside JS and H4 = tracing. Restate it as: H1 (product) not supported, H2 (Vite) refuted, H4 (tracing-only) refuted, H3 (compositor deadlock) confirmed.
2. measurements.md:3, "saved verbatim": disclose that the ci-hits-*/ci-verify files hold only the HEL2151-* lines filtered from the job logs (full logs at the named run ids), and that share tokens were replaced by `ELIDED-dummy` in ci-hits-run49417662063.txt and ci-hits-run49427694105.txt.
3. measurements.md section 2, "7 of 7 hits that got a native capture": both ci-hits-run49417662063.txt and ci-hits-run49427694105.txt have 7 lines carrying `WaitForProtectedSequenceCompletion`. State the true total and the denominator.
4. measurements.md section 5: add the C9 disclosure (the CI red evidence was committed with the fix, in 760adff5e).
5. Depending on the ruling: either amend C15 in tasks.md/workflow-state.md and D5a in design.md to the ruled wording and re-justify the iteration count against it, or untick task 2.5 and continue the D5a work.

### Non-blocking Suggestions
- After `openShareView` returns, `host.evaluate` and `expect(host).toHaveAttribute("data-dashboard-scrim")` (editor-share.spec.ts, color-kind.spec.ts) are unbounded traced calls. A deadlock that starts after the responsiveness check would still run to the 90 s timeout. Measured late-stall rate: 0/660 opens.
- A first-attempt stall is visible only as an annotation and a console line. Consider a cheap aggregate, such as a grep-able summary line in the CI report, so that a product-side rise in stalls is noticed.
- `closeQuietly` gives up after 5 s and can leave a deadlocked context alive for the rest of that worker's run.
- `scrollPass` counts tasks that start up to 100 ms after the window ends. A paint cost deferred more than 100 ms past the last scroll frame would not be attributed to the scroll. That is acceptable for this budget, and noted for the record.

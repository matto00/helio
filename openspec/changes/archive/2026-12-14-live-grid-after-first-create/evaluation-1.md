## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `2f9eb552617bbe0c433db8c28614b43201499690` against base `4abc5f5d4` (resolved live with `resolve-review-base.sh`).
Commits: `5621afe3a` (red probe, openspec only) and `2f9eb5526` (swaps at hel968 `:165` and hel910 `:260`).

### Phase 1: Spec Review — FAIL

- Red-first (C12/D6): PASS. `5621afe3a` holds only openspec artifacts, and the spec edits come in the later commit.
  No probe spec is in either commit (C1 honoured).
- hel1575 `:45`: PASS. The spec goes straight from the "Add Text panel" click to the bare count, with no picker wait, so the
  probe's confirmation stands. The D8 fallback is justified: `hel1575-timing.txt` shows the `0` case at 512 and 579 ms,
  which is past the `300` case's target. That is D8's literal fallback trigger. Leaving the site unchanged with the
  measurement as the reason is right.
- hel1392 `:59`: PASS. No panels GET fires on the navigation back. `showPanelGridSkeleton` (`panelListGates.ts:53-57`)
  needs `!panelsMatchDashboard`, and both panels are already loaded for that dashboard. Leaving it unchanged is right.
- hel910 `:193`: out of scope (D9), recorded. PASS.
- **hel968 `:165` and hel910 `:260`: NOT confirmed along the specs' own path, so the swaps violate AC2.** AC2 says "Leave
  unchanged, with a reason, any site the probe does not confirm". D2 requires the probe to reproduce "the same Add panel
  button and picker option". Both specs run `await expect(picker).toBeHidden()` immediately before the bare count
  (`hel968:165` follows `:164`; `hel910:262` follows `:259`). The executor's probe dropped that step and filed the drop
  under "harness defects" (`probe-red.txt` Notes): "hel910 `picker toBeHidden` timed out under the hold (the probe drops
  that wait; the picker stays open while the post-create GET is held)". That observation refutes the site rather than
  revealing a harness defect:
  - Code: `OutputPicker.tsx:124-128` calls `onClose()` only after `createPanel(...).unwrap()`, and `createPanel` awaits
    `fetchPanels` (`panelThunks.ts:109`). The picker therefore closes only after the panels GET has resolved.
  - Evaluator probe (scratch, faithful path including `toBeHidden`; output at
    `/home/matt/Development/helio/.concertino/scratch/HEL-2128/eval-1-probe-output.txt`):
    - Under the hold, the picker was still visible after 2.5 s.
    - After release, with the leaving skeleton held for 60 s, the DOM right after the picker hid had `.react-grid-item`
      total=2 (1 stub and 1 live). The bare `toHaveCount(1)` did not resolve within 4 s.
    - A MutationObserver armed before the release recorded no state with exactly one item that was a stub (`[]`).
    - In 5 unheld runs, there were 0 stub-only states at or after the moment Playwright saw the picker hidden.
  - So the bare count at these two sites can only resolve on the live item. The weakness this ticket targets does not
    exist there. `decisions.md` ("CONFIRMED, changed") and `probe-red.txt` claim a confirmation that holds only on a
    modified path, so the committed evidence misstates the result.
- Planning artifacts: `decisions.md`, `verification.txt`, `files-modified.md` and tasks 3.1/4.1 all describe two changed
  sites. They must be updated (see the Change Requests).

### Phase 2: Code Review — PASS (mechanically; the two edits are scoped out by Phase 1)

Gates run fresh by the evaluator in `WORKTREE_PATH`. The changed files match neither `frontend/**` nor `backend/**`, so
the trigger-listed gates do not strictly apply. I ran the relevant ones anyway:
- `npm run lint` (eslint `--max-warnings=0`, covers `e2e/`): exit 0.
- `npm run format:check`: all files pass.
- `npx tsc --noEmit -p e2e/tsconfig.json`: exit 0.
- The two edits are correct in themselves: the import path, the `waitForPanelGrid` use at desktop width, and the comment
  in CONTRIBUTING style. No dead code, no file-length issue.

Neither jest nor the frontend build is relevant to an e2e-only diff, so neither was run.

### Phase 3: UI Review — N/A

No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The e2e verification
below was run as part of AC3 judgment.

### Orchestrator's four flagged points

1. **hel968 (quarantined, fails at `+ Add root`)**: verified. `grep "Add root" frontend/src` (non-test `.tsx`) finds
   nothing, so the control is gone, and the spec is in `testIgnore` (HEL-991). AC3 cannot be met for it. This point is
   moot under Change Request 1: the site is not confirmed, so it reverts, and an unchanged spec needs no
   `--repeat-each`. Even apart from that, keeping an edit to a spec that cannot run and that AC3 cannot cover would be
   wrong under the AC.
2. **hel1575 D8 fallback**: accepted (see Phase 1). Two repeats per case is thin. The 0-case margin over the 300 ms target
   is over 200 ms in both samples, though, so the trigger is not borderline.
3. **hel910 `--repeat-each=10` evidence**: re-run fresh by the evaluator at HEAD with
   `npx playwright test e2e/hel910-pipeline-to-dashboard-flow.spec.ts --workers=2 --repeat-each=10`: 20 passed (1.7m),
   no 429. The output is in `eval-1-probe-output.txt`. That makes the executor's summary accurate. Under Change Request 1,
   hel910 becomes an examined-but-unchanged spec, so it needs one saved run, not a repeat-each.
4. **hel1392 unchanged**: accepted (see Phase 1).

### Overall: FAIL

### Change Requests

1. **Revert both swaps.** `e2e/hel968-multi-root-editor-flow.spec.ts:4,166-167` and
   `e2e/hel910-pipeline-to-dashboard-flow.spec.ts:3,261-262` go back to `await expect(page.locator(".react-grid-item"))
   .toHaveCount(1);`, and the unused `waitForPanelGrid` imports are removed. The diff on `e2e/` should then be empty.
   Reason: AC2. Along each spec's own path, `await expect(picker).toBeHidden()` already gates the bare count on the panels
   GET having resolved, so the probe does not confirm the site.
2. **Correct `decisions.md`.** Change the hel968 `:165` and hel910 `:260` sections to "NOT confirmed along the spec's own
   path, unchanged". Give the reason with these citations: `OutputPicker.tsx:124-128` (onClose after `createPanel(...)
   .unwrap()`), `panelThunks.ts:109` (createPanel awaits `fetchPanels`), and the observed fact that the picker stays open
   under the hold. Keep the earlier reading, but state that it was taken with the spec's `toBeHidden` step removed, so it
   shows the stub exists but not that the spec's count can see it. You may cite the evaluator's faithful-path probe result
   (`eval-1-probe-output.txt` in the lane scratch dir; summarise the numbers rather than relying on a path outside the
   change dir). Optionally re-run an equivalent faithful-path probe yourself and save it as `.txt` in the change dir.
3. **Correct `probe-red.txt`.** In its Notes, stop classing the dropped `picker toBeHidden` wait as a harness defect.
   Append one line stating that it is the spec step that refutes hel968/hel910. Edit `probe-green.txt` to match: it
   covers sites that are no longer changed. Either delete it, or keep it with a header line saying it proves only that
   `waitForPanelGrid` is stub-safe, not that a change was needed.
4. **Update `verification.txt`, `files-modified.md` and `tasks.md`** (3.1 and 4.1 annotations) to the final state: no spec
   changed. Every examined spec is unchanged. Each must have one saved run with `--workers=2`, except hel968, which is
   quarantined; record that reason. hel1575 and hel1392 already have their run. Add a saved one-run (or the repeat-each)
   output for hel910 as `.txt` in the change dir, verbatim rather than summarised.
5. If you think the swaps should stay as harmless hardening despite AC2, do not keep them unilaterally. That is a ticket
   reinterpretation, so raise it to the orchestrator as an escalation instead.

### Non-blocking Suggestions

- The PR title or commit should say "no spec change was needed" if Change Request 1 leaves the e2e diff empty. The value
  delivered is the recorded refutation of three of the four sites and the D8 measurement for hel1575.

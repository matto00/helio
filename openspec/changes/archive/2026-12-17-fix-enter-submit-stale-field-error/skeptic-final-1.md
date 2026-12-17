## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `26a531dd3011d250767cf5d1e9f7823f1d9b6ac0` against base `4c6120fdb31ef336a3bb71705ad540c90bea5022`
(resolved live with resolve-review-base.sh, exit 0). Commits: `2c2405565` (red evidence, no product code), `26a531dd3` (fix).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/form-enter-submit-stale-error/hel-1880`.
- **Diff:** the product change is 6 lines in `frontend/src/features/panels/ui/form/FormPanelView.tsx:216-221`. In the
  success branch, `submitButtonRef.current?.focus()` now runs before `values.reset()`, and the deferred
  `requestFocus("button")` is removed from that branch only. The failure paths still use the deferred effect.
  `git diff --stat 4c6120fdb -- FormPanelView.tsx` at `2c2405565` is empty, so the red commit has no product code.
- **Root cause, checked against the code:** `FormFieldControl.tsx:115` wraps each control in `<div onBlur>` (bubbling
  focusout). `useFormPanelValues.ts:148-155`: `touch` is a functional `setTouched` and `reset` sets `touched` to `{}`.
  Before the fix, the effect at `FormPanelView.tsx:153-166` moved focus after the reset had committed, so the input's
  focusout touched a field that was already empty. After the fix, the `touch` update is queued before `reset()` in the
  same batch, and `reset()` clears it. The submit button uses `aria-disabled`, not native `disabled`, while pending
  (`MultiFieldFormBody.tsx:73-86`), so the synchronous `focus()` is not dropped while the prop is still "pending". This
  is a root-cause fix, not a mask. The "field left after success still reports its error" test rules out a
  suppress-the-next-touch over-fix.
- **AC1 (reproduced with evidence): met.**
  - `red-e2e.json` was committed in `2c2405565` before the fix. Its 3 "valid Enter" failures are at
    `e2e/hel1880-form-enter-submit.spec.ts` line 114, column 58. In the committed spec, line 114 is
    `await expect(form.getByText("Note is required")).toHaveCount(0);` and column 58 is `toHaveCount`. This matches
    exactly, and the failure comes after the status and focus assertions on lines 112-113 pass. C1 is met for the
    browser red, in 390 light, 390 dark and 1280 light.
  - I re-ran the committed red jest file myself. I used a detached scratch worktree at `2c2405565` (pre-fix
    product code) and removed it afterwards. Result: 1 failed and 3 passed. The failure is at
    `FormPanelView.enterSubmit.test.tsx:62:56` (`Note is required` found), after the waits for status and focus on
    lines 60-61 passed. The runner-written output is persisted at
    `/home/matt/Development/helio/.concertino/runs/HEL-1880/evidence/.concertino/scratch/HEL-1880/skeptic-red-2c24.json`.
- **AC2 (red-first test; after the fix a successful submit shows no field error, and a failed validation adds no
  row): met.**
  - Jest at HEAD: `npx jest src/features/panels/ui/form` gave 14 suites and 115 tests, all passed.
  - E2E at HEAD: I ran it fresh on my servers (7312/10219, lane DB `helio_hel1880`; `pg_stat_activity` showed JDBC
    sessions only on `helio_hel1880`). `e2e/hel1880-form-enter-submit.spec.ts --project=dev` gave 7 passed. That covers
    valid Enter with 1 row through the API and no error, empty Enter with 0 rows and no success, and two quick Enters
    with 1 request and 1 row. The JSON is persisted at
    `/home/matt/Development/helio/.concertino/runs/HEL-1880/evidence/.concertino/scratch/HEL-1880/skeptic-green-e2e.json`.
  - Widened by hand, in the running app (Playwright MCP, port 7312) at 390x844:
    - Dark: Note filled, then Enter pressed inside the *Quantity* field (a different input from the spec's). Result:
      "The row was added.", focus on Submit, 0 `aria-invalid`, empty alert, row total 1.
    - Light: Enter in Note. Result: the same, with row total 2.
    - No console errors.
- **Gates (fresh, on the changed files):** `eslint --max-warnings=0` passed on the 2 changed frontend files (exit 0).
  `npm run typecheck` passed (exit 0). Prettier check on all 3 changed files: "All matched files use Prettier code
  style!". File sizes are 299, 112 and 179 lines, all under ~400.
- **UI / design:** the change has no visual surface: it is a focus order only, with no new markup, tokens or styles.
  Screenshots after an Enter submit:
  - Dark:
    `/home/matt/Development/helio/.concertino/runs/HEL-1880/evidence/.concertino/scratch/HEL-1880/skeptic-390-dark-after-enter.png`
  - Light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1880/evidence/.concertino/scratch/HEL-1880/skeptic-390-light-after-enter.png`

  Both show the reset form with "The row was added." and the Submit focus ring, and no field error. Both themes
  match each other and the sibling form views.

### The red-jest.json provenance question (asked by the orchestrator)

The facts:
- The committed `red-jest.json` reports the failure at `enterSubmit.test.tsx:66:56`. Its `startTime` is
  2026-12-17T16:43:13Z, and it is byte-for-byte the scratch file `red-run1.json`.
- The file committed in `2c2405565` fails at line 62. The assertion and the failure message are identical, but the
  file the runner measured was 4 lines longer above that line. That draft was never committed, so nobody can
  inspect what differed.

My judgement: **it does not fully satisfy the rule.** It is runner-written and not retyped; a retype would have used
the committed line number. But the point of "commit the raw runner output of the red run" is evidence that ties to the
committed test, and this output ties to a test version that does not exist in history. On its own it is
evidence-shaped non-evidence for the committed jest test.

**It does not block shipping,** because the rule's purpose is met by other committed, runner-written artifacts that do
tie to committed files:
1. `red-e2e.json`, committed before the fix, fails at the exact committed line and column (114:58), and meets C1.
2. `mutation-jest.json` fails at the committed line 62:56 against the pre-fix `FormPanelView.tsx`. That is a red run
   of the committed jest assertion on the unfixed code.
3. My own fresh red run of the committed `2c2405565` test file, at 62:56, is persisted above.

**Remedy (non-blocking, no new round):** do not add a commit after this verdict, because that would invalidate
`head_sha`. State the provenance in the PR body. `red-jest.json` came from a pre-commit draft 4 lines longer, and the
red run of the committed jest file is `mutation-jest.json` plus this report's `skeptic-red-2c24.json`. For future
lanes, the executor should re-run the red test from the exact committed file and save that output, not an earlier
draft run.

Gate-defect check (CON-160): no report in this chain says its evidence mtimes are unsound. My provenance finding rests
on line and column numbers and on content, not on mtimes, apart from the `startTime` field, which is a value the
runner wrote. No gate defect to record.

### Verdict: CONFIRM

### Non-blocking notes
- `tasks.md` 1.2 says "Playwright MCP ... 390x844 and 1280x800, light and dark". What ran was the Playwright test
  runner on the D4 three-cell matrix; `repro.md` discloses this. The evaluator covered the 1280 dark cell, and I
  covered 390 with a different input.
- The jest assertion changed between the red and fix commits, from `not.toBeInvalid()` to `aria-invalid` not "true".
  This is disclosed and correct: jest-dom treats an empty `required` input as invalid. The failing assertion on line
  62 is unchanged.
- Residue: my throwaway user `d66e54be-f5f5-44d6-bf72-a2b144214e73` and its source, dashboard and panel were deleted
  by exact id from `helio_hel1880`; a check afterwards counted 0. The 7 e2e users were deleted by the spec's own
  cleanup. The scratch worktree was removed. Servers were stopped with stop-servers.sh (`STOPPED ports=7312,10219`).
  Root `npm ci --ignore-scripts` was run in the worktree because root `node_modules` was missing for Playwright. It
  changed no tracked file.

## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `26a531dd3011d250767cf5d1e9f7823f1d9b6ac0` against base `4c6120fdb31ef336a3bb71705ad540c90bea5022`
(resolved live with resolve-review-base.sh). Commits: `2c2405565` (red evidence), `26a531dd3` (fix).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (reproduced with evidence): met. Red jest output and red Playwright output are runner-written JSON. I
  reproduced it myself in a detached scratch worktree at `2c2405565`. The committed test fails at
  `FormPanelView.enterSubmit.test.tsx:62:56` (`Note is required` found) after the `waitFor` on "The row was added."
  (line 60) and the focus-on-Submit `waitFor` (line 61) both passed. C1 is met.
- AC2 (red-first test; after the fix a successful submit shows no field error; a failed validation adds no row):
  met. The jest Enter test is green on HEAD. The e2e "valid Enter" cells assert the status, focus on Submit, no
  `Note is required`, no `aria-invalid="true"` and `total === 1` through `/api/data-sources/:id/rows`. The "empty
  Enter" cells assert the alert, no success status and `total === 0`.
- "Both themes" (orchestrator's question): met. The spec covers 390 light, 390 dark and 1280 light, which is exactly
  the matrix design.md D4 approved ("one theme each plus the other theme at 390"). The ticket's "Do" asks for 390px
  and desktop in both themes. Both themes were reproduced red at 390, and the defect is focus and touch logic, which
  does not depend on theme. I filled the one cell that was not run: at 1280x800 dark in the running lane app
  (Playwright MCP, port 7312, lane DB), a filled Note plus Enter gave "The row was added.", no field error, focus
  on Submit, and a row total of 1. An empty Note plus Enter gave "Note is required" and no success status, and the
  total stayed at 1. At 768 dark a valid Enter gave no field error and a total of 2. There were no console errors.
- Red commit `2c2405565` has no product code: it touches only the e2e spec, the new jest file and openspec artifacts.
  The fix is in `26a531dd3`.
- Spec delta: MODIFIED "A successful submit resets the form unless configured not to" keeps both existing scenarios
  and adds the Enter, left-after-success and invalid-Enter scenarios. Each one has a matching test.
- CONSTRAINTS C1: honoured for both the red run and the mutation run (see Phase 2).
- No scope creep. No API, schema or migration change.

### Phase 2: Code Review — PASS
Issues: none blocking.

I ran the gates fresh in WORKTREE_PATH:
- `npm run lint`: the only errors are the 24 known CON-313 errors, all in gitignored `scripts/concertino/**`. No
  other file is reported. `eslint --max-warnings=0` on the 3 changed source files passes.
- `npm run format:check`: pass. `npm run typecheck`: pass.
- `npm test`: root 134 suites / 1382 tests, frontend 1318 suites / 13317 tests, all pass.
- `npm --prefix frontend run build`: pass.
- I ran every other pre-commit hook step one by one (33 checks, including check:openspec, check:spec-structure,
  check:e2e-user-cleanup, check:api-url-guard and check:tokens). All pass.
- e2e on the lane DB (`helio_hel1880`; `pg_stat_activity` showed JDBC connections only to that DB): hel1880
  (7 tests), hel1087 and both hel1090 form specs. 16 passed.

Mutation (C1), run by me: the HEAD test file against the pre-fix `FormPanelView.tsx` gave 1 failed and 3 passed. The
failure is on line 62 (`Note is required`) after the status and focus waits pass. With the fix restored, 4 of 4
pass. The scratch worktree was removed afterwards.

Root cause, not a symptom mask: `FormFieldControl` wraps the input in `<div onBlur>` (focusout), and
`useFormPanelValues.touch` is a functional `setTouched`. Before the fix, `requestFocus("button")` focused the button in
a post-commit effect, so the input's focusout touched a field that had already been reset to empty. The fix
(`FormPanelView.tsx:216-221`) focuses Submit synchronously before `values.reset()`, so the `touch` update is queued
before `reset()`'s `setTouched({})` and is cleared by it. The button uses `aria-disabled`, not `disabled`, while
pending (`MultiFieldFormBody.tsx:73-86`), so the synchronous `focus()` is not dropped. The failure paths keep the
deferred effect. The click-versus-Enter comparison (click green, Enter red) together with the mutation is the
probe that design D7 accepts.

Skipped hooks (CON-185): both commits say they used `--no-verify` and why (CON-313 root eslint). I confirmed the
claim: lint errors appear only in `scripts/concertino/**`, and every other hook step passes.

File sizes: FormPanelView.tsx 299 lines (was 295), enterSubmit test 112, e2e spec 179. All are under ~400.

Tests are meaningful. The Enter test fails on the real defect. The "left after success" test guards against an
over-fix such as a suppress-next-touch flag. The double-Enter test delays the submit route, so the pending guard is
actually exercised. Each e2e test registers its own user (`registerAndLogin`, so teardown deletes exactly that user)
and seeds a fresh source, so the row totals are real counts of that test's rows.

### Phase 3: UI Review — PASS
Issues: none. Servers were started and stopped through start-servers.sh and stop-servers.sh with the lane
DATABASE_URL. I tested 1280 dark (happy and invalid paths) and 768 dark (happy path) by hand. Playwright tests
cover 390 light, 390 dark and 1280 light. No console errors. The throwaway user, dashboard and source I created were
deleted by exact id.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The committed `red-jest.json` gives the failure at `FormPanelView.enterSubmit.test.tsx:66:56`. In the committed red
  file, and in my fresh run of it, the same assertion is at line 62. So the JSON came from a version of the file 4
  lines longer than the one committed. The committed test does reproduce the bug exactly as C1 requires (I re-ran
  it), so the evidence holds. In future, re-run and save the red output from the exact file that gets committed.
- Annotate tasks.md 1.2. It says "Playwright MCP ... 390x844 and 1280x800, light and dark", but the executor ran the
  Playwright test runner on 3 cells (the D4 matrix). repro.md says so, but the checkbox text claims more than was
  run.
- The jest assertion changed between the red and fix commits (`not.toBeInvalid()` to `aria-invalid` not "true"),
  because jest-dom treats an empty `required` input as invalid. This is disclosed in repro.md and is correct. The
  failing assertion (line 62) is unchanged.

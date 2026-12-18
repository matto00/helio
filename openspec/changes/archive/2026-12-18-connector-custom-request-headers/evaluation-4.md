## Evaluation Report — Cycle 4 (evaluation-4.md): re-evaluation after final-gate round 1

Reviewed HEAD `7f2053f8accec01cddd1178740d470ceccbbb423`. The new commits are 66c3917a9 (red) and 7f2053f8a (fix). The
live base is still `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef`. The delta is `git diff baed9bc83..HEAD` and is frontend
only: there is no change under backend, schemas or .claude. It addresses skeptic-final-1.md:
- the summary font size;
- the row errors' colour and their aria-describedby link;
- the em dash in the summary.

### Phase 1: Spec Review — PASS

- design.md D6 now uses the em dash, which matches the code. Spec text, tasks and the cycle-3 artifacts are unaffected.
  No scope creep.
- Regression check on the source forms: `.key-value-list-field__duplicate` keeps `--app-warning`, and its markup is
  unchanged when `rowError` is absent. This is pinned by the new KeyValueListField jest test, and I verified it live
  (below).

### Phase 2: Code Review — PASS

Fresh gates on HEAD (outputs are in `.concertino/scratch/HEL-1717/eval4-*.txt`):
- `npm ci` (frontend) OK.
- `npm run lint`: 24 errors, all in the rendered `scripts/concertino` files (CON-313). Zero errors elsewhere.
  `eslint --max-warnings=0` on all changed ts/tsx files: exit 0.
- typecheck 0, format:check 0, frontend build 0.
- check:openspec, check:repo-integrity, check:e2e-types and check:e2e-evidence-paths all exit 0.
- `npm test`: root 135/135 suites (1384 tests), frontend 1340/1340 suites (13455 tests).
- Playwright `e2e/hel1717-connector-custom-headers.spec.ts`: 3/3 passed on fresh servers (started 02:34, after the
  HEAD commit at 02:30), with the lane DATABASE_URL in the same command and 2 workers. The teardown deleted its 3 users.
- Red first:
  - red3-jest.txt has 5 failures, covering the error class, aria-describedby, the em dash and the count summaries.
  - red3-e2e.txt has 2 failures, covering the `__error` locator and the em-dash text.
  - Both commits disclose `git commit -n` (the red run, and CON-313).
- No backend change since cycle 2, so the sbt results from evaluation-2.md stand.

Delta review:
- `KeyValueListField.tsx`: `useId` gives a stable id per instance. The name input gets
  `aria-describedby={customError !== null ? errorId : undefined}`, so it is set only when there is a caller error.
  The source-form branch is unchanged.
- `KeyValueListField.css`: the new `.key-value-list-field__error` rule uses only tokens (`--text-xs`, `--app-error`)
  and copies the grid placement of `__duplicate`.
- `ConnectorAdvancedSection.css`: the summary is set to `--text-sm`, scoped to `.connector-advanced > summary`. Only
  tokens are used, which meets the DESIGN.md [mechanical] rules.
- The e2e spec gains a summary-smaller-than-title assertion and uses the new class and text.

### Phase 3: UI Review — PASS

Checked on the running app at 7149 with the lane DB, at 390px, in both themes. Each check opened Add connector, then
Advanced, and entered a header named `authorization` with value `x`:
- Light: the summary reads "Advanced — 1 request header" at 14px, which equals `--text-sm` and is below the 16px
  dialog title. The row error is coloured rgb(175, 51, 37), which equals the light `--app-error`. The name input has
  `aria-describedby` equal to the error span's id, `aria-invalid="true"` and `role="alert"`. Create is disabled.
  Dialog and document overflow are 0.
- Dark: the summary is 14px with an em dash. The row error is rgb(241, 123, 103), which equals the dark `--app-error`.
  `aria-describedby` matches the error span. Create is disabled. Dialog and document overflow are 0.
- Source form (Add data source, REST, Headers, two `X-Team` rows), dark: both rows show "Duplicate name "X-Team" —
  only the last value is used." in `.key-value-list-field__duplicate`. The colour is rgb(245, 185, 68), which equals
  `--app-warning`. `aria-describedby` is absent, as before the change, and `aria-invalid="true"` is unchanged.
- No console errors. The draft was discarded with Cancel and no dialog was left open; the browser is left on
  about:blank.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/eval4-add-error-light-390.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/eval4-add-error-dark-390.png`
  - My claims above rest on the computed-style measurements, not on these images.
- Cleanup: the servers were stopped with stop-servers.sh and both ports are free. Throwaway user
  `c8e05275-9533-4c82-b307-2069b5875c7d` was deleted by exact id (buildUserDeleteSql) from helio_hel1717.

### Overall: PASS

### Non-blocking Suggestions

- In dark theme, the disabled "Create connector" button keeps a strong accent fill, so it reads as enabled. This
  existed before the change and is shared modal-button styling, not this diff. It is noted for the skeptic's
  cohesion call.

Follow-up candidates (not filed): the KeyValueListField per-row accessible names (MINOR, a11y; this predates the change).

## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: 74403b16e39ed922c6b8314eee0558eb4845ad7e against base 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (resolved live;
`git ls-remote` shows origin/main at the same commit).

### What I verified (with evidence)

Evidence directory (E): `/home/matt/Development/helio/.concertino/runs/HEL-2286/evidence/.concertino/scratch/HEL-2286/skeptic1/`.

**Acceptance criteria**

- *A failed load shows an error with a way to try again, in both themes at 1280 and 390 px.* Met. `DatasetRowGrid.tsx`
  renders the shared `InlineError variant="banner"` from `rowsError`/`schemaError`. My own browser probe, real backend with
  the rows GET failed: `first-{light,dark}-{1280,390}.png` in E. The banner is the DESIGN.md pattern, unchanged; no overflow
  at 390 px; "Add row" is dimmed and inert. The row region never contains "no rows yet".
- *An empty dataset still shows the empty message.* Met: `empty-dark-1280.png`, `empty-light-390.png` in E.
- The third ticket point is split off by the driver's ruling and recorded in `ticket.md`.

**The driver's list** (`probe3.txt`, `probe4.txt` in E)

| Case | Seen |
| --- | --- |
| Next fails | 100 rows and "Page 1" stay; Retry goes to page 2 |
| Prev answers 429 | "Failed to load the previous page: Too many requests", page 2 stays |
| Delete fails while that error is shown | two banners, each its own failure; row stays; one Retry clears both |
| Schema request fails | error in both sections, not a permanent "Loading…"; focus returns to Retry, then to "Add field" |
| Refresh fails on an empty dataset | error, no empty text, "Add row" opens no form; the empty message is back after Retry |
| Row added, reload fails | form closed, "The row was added, but the rows couldn't be reloaded."; after Retry the row is there once |
| 403 / 404 | own text, no Retry |
| A's request fails after switching to B | B shows its rows and no error; going back to A shows the error and "Retrying…" |

401: `DatasetRowGrid.session.test.tsx` passes, and the interceptor and epoch middleware are untouched. I did not repeat
401 or the conflict re-read in the browser; the evaluator did.

**Code.** I read the whole source diff. Latest-request ids, the page-one stack reset, `popCursorStack` at length 1, the
`totalStale` rule and the session-epoch guards are consistent with each other. `appendDatasetRow` no longer rejects after the
POST succeeded, which closes the double-add path. No shared component changed. Touched source files are all under 400 lines.

**Gates, run by me at this head**

- `features/sources` jest: 102 suites, 950 tests, all passed. Typecheck, ESLint and Prettier on the changed files: clean.
  `openspec validate --strict`: valid.
- Playwright `hel2286-dataset-rows-load-error` and `hel1080-dataset-row-grid-live`: 6 passed.
- The full `npm test` result (1396 frontend suites) is the evaluator's, on the same commit; I did not repeat it.

**Laws.** The root cause and probe are recorded in `changed-files.md`. The red runs are raw runner output: jest 28 failed,
7 passed; e2e 2 failed on the missing alert, which is the ticket's defect. The regression tests therefore exercise the fixed
path. I read the mutation table but did not repeat the mutations.

**Measurement notes.** Some of my probe lines show no alert because they read 500 ms after navigation; the same cases read at
1500 ms, and in screenshots, show it. In one long probe run the page did not show "Add row" within 10 s after the 404 step.
It did not recur when that part ran alone (`probe4.txt`). I suspect the 120-requests-per-minute limit, but did not prove it.

### Verdict: CONFIRM

### Non-blocking notes

- The PR text must say: the red run is committed together with the implementation (the hook refused a red-only commit); the
  third ticket point is split off; "Add row" is now also dimmed while a draft is open.
- With two banners the gap between them is about 20 px, against 12 px to the toolbar (`two-light-1280.png` in E). Rare state,
  existing `InlineError` margin.
- Follow-ups for the driver, none caused by this change:
  - BUG: pipeline detail Outputs show their empty text after a failed load. Confirmed by search: `outputs.listError` is
    written in `outputsSlice.ts` and read nowhere in the UI.
  - MINOR: a failed delete shows the raw text "Internal server error", without saying what failed.
  - MINOR: a page emptied by deleting all its rows in a longer dataset says "This dataset has no rows yet."
  - MINOR: no Retry in the output history modal; a folder load error shows only in the sidebar.

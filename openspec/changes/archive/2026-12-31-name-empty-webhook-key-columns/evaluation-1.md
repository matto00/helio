## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `7f70e1a4d3bf278643698cee54577e07ba892f26` against base `af938f13137316de97321c4841cffbea70cabbbb` (resolved live).

### Phase 1: Spec Review — PASS

- Page and API name the column: seen in the running app and in `dedupe.keyColumnsWithoutValue`. PASS.
- Rows are added while a key column has never had a value and the newest row is kept: seen live, order 17 of shops A and B both stay, `replacedRows` 0. PASS.
- Replacing as today once every column has had a value: seen live after the name was corrected in the form (`replacedRows` 1). PASS.
- Must not, a column that is only sometimes empty: once seen it stays seen, also after the cap dropped its rows. Two guards, both failed by mutation 2. PASS.
- One reading to note, disclosed in `design.md`: criterion 1 taken literally ("no value in any stored row") would also name a column that once had a value. The change
  names only one that has NEVER had one, the words of the ticket's first sentence and second criterion. Consistent with the "Must not"; not a silent reinterpretation.
- "Keep the first row" is unchanged, disclosed, and said on the page. It does leave out a row that is not a repeat (seen live: 1 row left out). That is a question for the owner, not a defect of this change.
- Schema, spec delta, README and the API contract document agree with the code. `openspec validate --strict` and `check:schemas` pass. No scope creep found. `CONSTRAINTS` is empty.
- Task 4.2 is done by this review (Phase 3).

Issues: none.

### Phase 2: Code Review — PASS

Gates, each through `run-gate.sh`; the logs behind the reused answers were read (command, exit status, counts):

| Gate | Result |
| --- | --- |
| lint, format, build | reused, exit status 0, same code |
| test | reused, 1,475 suites, 14,757 tests passed |
| backend-test (whole suite, run by me on this commit) | 1,625 suites, 17,293 passed, 0 failed, 27 canceled; `gate-logs/backend-test-1798744251716-2647858.log` |

The recent full runs of HEL-2330, HEL-2331 and HEL-2337 also show 27 canceled. The five specs of this change are in the log.

Checked in the code:

- The decision is taken in `appendRows`, under the source lock, from a state read once there. A settings write that raced a delivery is refused by the marker and tried again.
- `StoredShape` is written whole in two other places. The switch to `incremental` is followed by `KeyHashWrite.Replace`, so the list is right; removing the key, also through a switch to `replace`, removes the list.
- `first` with nothing new writes no list. That is sound: an equal hash means the stored row holds the same values, so they were counted when it was stored.
- The status takes key, list and row count from one statement; the race is covered by a test that mutation 6 fails.
- "A value" is the key hash's own rule, from the same pass; no second rule.
- File lengths: every source file is under 400 lines. `domain/connectors/README.md` is 424 (420 before); the limit in `CONTRIBUTING.md` speaks of source files, so this is no violation.
- Tests are at the cheapest level, extend the existing specs and add no browser test. The changed older test is changed for a stated reason and still asserts what it did.
- Evidence is raw runner output. The red run fails 10 of 46 for the expected reasons; each mutation fails the test it is meant for, by assertion and not by a compile error.
- No skipped commit hook was disclosed and I found no sign of one.

Issues: none.

### Phase 3: UI Review — PASS

Own servers on 7752/10659, database `helio_hel2320`, `webhookSource` on through `HELIO_FEATURE_FLAGS`. A private headless browser, not the shared one. Seven sources, real deliveries.

- All six texts of `texts.md` appear for the case they are written for. An empty source names nothing.
- Light and dark, 1280 and 390 px, and 1440, 1100 and 768 px with a key-column name of 1,000 characters: the notice has no horizontal overflow and the page does not scroll sideways. The name breaks inside
  the notice (466 px tall at 390 px).
- The notice uses the same class, and so the same surface, padding and text size, as the four other notices of this section.
- The "Stored rows" sentence and "Repeats are recognised from" say "added twice" and "added again" while nothing is replaced. The edit form does so with the saved columns and changes with other columns.
- Correcting the name by keyboard clears the notice; saving a mistyped name shows it at once.
- A status that answers 500 shows "Failed to load the token status." with Retry. No console error or warning in the normal flows.
- My first run stopped once on a page that did not load in 30 s. I did not record the cause; the paced second run loaded every page with no 4xx or 5xx, which fits the limit of 120 requests a minute.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2320/evidence/.concertino/scratch/HEL-2320/eval/` (`ui3.log` and ten screenshots: `section-last1-*`, `section-long-*`, `two-*`).

Issues: none.

### Overall: PASS

### Non-blocking Suggestions

- "Keep the first row" with EVERY key column unseen: the notice says every new row is added, while "Stored rows" still says "its rows are left out if their keys are still stored. Rows without a key are added twice."
  Both are true together, but a reader has to join them. The spec asks for the change of that sentence only for "newest". Worth a mention to the owner with the texts.
- `DataSourceWebhookOps.webhookTokenStatus`: the local `val summary` has the same name as the implicit reader it is inside. Another name would read better.

### Open, not for the executor

- The texts wait for the owner's yes; so does the question whether "Keep the first row" should add too.
- Three throwaway users are recorded in the run's fixtures for teardown.

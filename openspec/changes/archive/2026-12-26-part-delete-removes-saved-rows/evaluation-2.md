## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `1336285a81a79059acd0646c605552952d09b17e`, against `3e0b46921` (origin/main at the start and at the end of the
review). Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/eval2/` (outside the worktree).

All three change requests are met, and nothing regressed.

### Change requests from evaluation-1

| # | Result | How I checked |
| --- | --- | --- |
| 1. Forget the deleted history after an Undo | Met | The app reads the history again after the Undo. The restored Output has no "same as last run"; the untouched Output keeps it. Both jest cases were red first. `design.md` D5 and `app-check.txt` are updated. |
| 2. No "Showing the last run." without saved data | Met | The app shows neither the caption nor the marker. An Output that has saved rows still shows both. |
| 3. Race the production write | Met | `runWrite` calls `replaceForOutputs` with the run guard on a node with an Output. Recorded mutation: without the guard, 5 of 6 cases fail. The sixth has two more defences, and a comment says so. |

### Phase 1: Spec Review — PASS

Issues: none. The spec delta has the two new rules (no comparison with a deleted run, no "last run" text). C1 and C2 are honoured.

### Phase 2: Code Review — PASS

All gates run by me on the reviewed commit:

| Gate | Result |
| --- | --- |
| `sbt testFull`, in one run | 15961 passed, 0 failed, 0 aborted, 26 cancelled (opt-in or gated measurements) |
| `npm test` (root and frontend) | exit 0; frontend 13998 passed |
| lint, typecheck, format:check, frontend build | exit 0 |
| schemas, scala-quality, openspec, spec-structure, migration-versions, tokens, credential, temp-dir, repo-integrity, jest-shards, e2e-types, api-url-guard, eslint-ts-rules | exit 0 |
| `openspec validate --strict` | exit 0 |

The merged snapshot code:

- HEL-2270 changed three reads in `NodeSnapshotRepository.scala` to `StoredJson.parse`. This branch changed the insert. Both are
  in the merged file, and they do not touch the same lines.
- The new insert sends each row as an element of a text array. No spec covers U+FFFF, the character HEL-2270 is about, through
  that insert. I ran the same `unnest(...)::jsonb` form in Postgres on the lane database: the character comes back unchanged.
- Text that an array has to quote (`a{"b",\n}NULL`) survived a real run and was read back unchanged.

`forgetHistories`:

- It bumps the generation of every load in flight, so a late answer cannot put a deleted point back.
- It is called only after the server confirms the Undo, and after the session check.
- The new counter is on the session allowlist, and it holds no user data.

Issues: none.

### Phase 3: UI Review — PASS

Servers started from this commit on 7704 / 10611 with the lane database. I ran the whole flow (remove step 2, save, Undo) eight
times: dark and light, at 1440 and at 390 (the phone layout), with the source sample available and blocked. The words were the same in both
themes and at both widths.

The pipeline has two Outputs. "Limited rows" is on the removed step. "All rows" is on step 1, which the save does not touch.

| Moment | Text on screen |
| --- | --- |
| Confirmation | "This save removes other things" / "Confirm to save the draft and remove everything listed here." / "Step: Limit rows" / "Output: Limited rows" / "Keep editing" / "Remove and save" |
| After Save & run, toast | "Saved." with "Undo" |
| After Undo, toast | "Undone." |
| After Undo, "Limited rows" | The table with 4 rows, "Rows out", "4", "Rendered from the saved pipeline over the cached sample." |
| After Undo, "All rows" | The table with 6 rows, "Rows out", "6", "same as last run", "Rendered from the saved pipeline over the cached sample." |
| After Undo and a reload, "Limited rows" | The same as before the reload |
| Sample blocked, after Undo, "Limited rows" | "No saved data yet. Save & run to populate it." and nothing else; no marker |
| Sample blocked, after Undo, "All rows" | Marker "saved", the table with 6 rows, "Rows out", "6", "Showing the last run." |
| Sample blocked, after the next run and a reload, "Limited rows" | Marker "saved", the table with 4 rows, "Rows out", "4", "Showing the last run." |

- "Rows out" is drawn in capitals by the style sheet.
- With the sample available, the table after the Undo is computed in the browser from the source sample, not from the deleted rows.
  Its caption says so. This is unchanged since evaluation-1.
- Server after each Undo: "Limited rows" has 0 items, `materialized: false` and 0 history points. "All rows" has 6 items and 2 history
  points. After the next run "Limited rows" has 4 items and 1 history point.
- No sideways overflow at 1440 and 390. I did not repeat 1100 and 768; evaluation-1 found none there, and since then the column only
  hides text.
- Failed requests: the expected 422 that opens the confirmation, and the 404 for a pipeline without a schedule. No other console
  error and no page error.
- With the sample blocked, the phone layout read the restored Output's rows three times after the Undo, then stopped. The column
  clears its cache when it mounts after a settled run, and this change does not touch that effect.

Issues: none.

### Overall: PASS

### Non-blocking Suggestions

- Add a U+FFFF value to `Awkward` in `NodeSnapshotBatchStatementSpec`, so that a spec covers HEL-2270's character through the new insert.
- Still open from evaluation-1: the PR should give the split of the 31 red cases (25 rows left behind, 5 foreign key failures, 1 guard)
  and should not say that a user can delete a source that feeds one of several roots.

## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: e159631579d9ab6945e36090aaa942bbd56e80d0, against main 8af1ba481.

### Phase 1: Spec Review — PASS

Issues: none.

- Change request 1 of evaluation-1 is done. `SourceListReads.place` reads a list in segments when its columns OR its name characters pass a batch, so the
  one-batch charge covers the list and the rename. Design D5 and the comments say the same. The red run was committed first (e91f8a98d).
- Change request 2 is done. `PatchSetUnitHoldSpec` covers preview, apply and undo, each on its own.
- The merge from main (bc30aad94) had no conflict and no hand edit (the combined diff is empty). One file was changed on both sides,
  `SourceConfigEditReinferSpec.scala`, in separate places. HEL-2253 and HEL-2235 add no read of a stored column list: the read-site guard spec is green.
  Main's change to the `source-read-limits` spec does not touch the requirement this change modifies.
- No migration, no wire change, no frontend file in this change's own diff.

### Phase 2: Code Review — PASS

Gates run by me on this commit: `sbt testFull` on the lane DB in 8 shards, 15,098 passed, 0 failed, 25 canceled, the same per shard as the executor's
`evidence/s6-suite-shards.txt`. Green: `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:migration-versions`,
`check:test-temp-dir-hygiene`, `format:check`.

Mutation run by me, then reverted: with the name-character condition removed and `PatchSetRoutes.scala` put back to `schemaUnits.scoped`, four cases go red
(the list and the rename of a long-named list; the hold for preview and for apply). The undo case was not mutated by me; the executor's committed run
(`evidence/s6-mut-routes-back-to-scoped.txt`) shows it red.

Issues: none.

### Phase 3: UI Review — PASS

Lane servers and lane DB, a throwaway user (deleted).
- API: list, rename, refresh, analyze (full and concise), capabilities, context-analyze, workspace context and patch-set preview, apply and undo give the
  same results and body sizes as in evaluation-1. New: a source of 20,000 columns with 1,500-character names lists (66 MB) and renames (61 MB) with
  every column equal to the stored list.
- Browser: source detail and pipeline page show their columns. Console errors are only the 401 of `/api/auth/me` before login and the schedule 404.
- The rename and refresh were done through the API, not by clicking. Bodies were not compared against a running main; that rests on the body specs.

Not re-run on this commit: the heap scenarios and the list timings. The fix only sends more lists to the segmented read that was already measured.

### Overall: PASS

### Non-blocking Suggestions

- To name in the PR, as the executor plans: concise analyze, `validate-expression` and the Output check project without charging the lists their steps
  derive; an ordinary page of 200 sources costs about 44 ms more than main.
- `PatchSetUnitHoldSpec` recognises the hold by the class name `SchemaHold` in the stack trace. A rename of that object turns it red, not silently green,
  so this is acceptable.

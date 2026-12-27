## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed `ee6a8f049af1e0aa00b030b8251d0e5e83ac9bb1` against live base `79437e2f694774dd58fabc9f86a21347cfadf957` (confirmed as the remote's
`main` with `git ls-remote`). Backend only and both flags off, so no UI step.

### What I verified (with evidence)

- **The merge.** `git show --remerge-diff ee6a8f049` is empty: git's own merge, no hand resolution. The added and removed lines of the branch's
  `backend/` and `nested-json-flattening` diff are identical before (`92dcc42bf..36fc9a324`) and after (`79437e2f6..ee6a8f049`) the merge.
- **README.** Main added "The credential stays with its address (HEL-2274)" near line 200; this branch edits "Prefix and glob sources" near
  line 70. Both are present and the branch's text still matches the code.
- **Interaction with main.** In the backend, HEL-2274 changes REST Connector address and credential writes, `SecretDestination` and their
  routes; HEL-2286 has no backend source change. In `domain/connectors` they touch only `SecretDestination.scala` and the README. None of it is
  on the object read, preview, inference or flattening path.
- **AC1, preview = schema = run for one file.** `ObjectStorageDriverCore.preview` and `inferSchema` read the same 100-row window under the same
  claim. `ObjectPreviewRows` calls the same `JsonFlattener.detectColumns` as `inferSchemaFromRows`, flattens with those map paths through the
  existing `ObjectRowUnion.flatten`, and adds the leaves of the other window rows as null. No second flattening was written.
- **AC2, prefix, pattern and newest-file.** Unchanged code path (`fetchInUnit`, first 10 of the union), now covered by a three-way comparison.
- **AC3.** `threeWays` compares the service's preview, the stored schema and an engine run, for each vendor.
- **Fresh run on this head.** `testOnly` over both `ObjectPreviewColumnsSpec` classes, the object storage, union, driver, flattening, sampler and
  infer/refresh specs, plus HEL-2274's `ConnectorOriginRoutesSpec` and `SecretDestinationSpec`: exit 0, 25 suites, 250 succeeded, 0 failed,
  1 canceled.
- **The tests can fail.** `red-run.txt`: 12 succeeded, 16 failed, with `preview: Set("address", "id") was not equal to Set("address.city",
  "address.geo.lat", "id")`. `mutations.md` records what each part of the fix is held by; I did not repeat those mutations, since the code is
  unchanged by the merge.
- **Limits.** Row charge and parse limits precede flattening; a nested-name limit is a `422` with inference's text, tested for four cases.
- **Spec.** The synced requirement equals the archived delta. `check:scala-quality` and `check:openspec` are clean.
- No probe was written; the tree holds no change of mine except this report.

### Verdict: CONFIRM

### Non-blocking notes

- `testFull` was not run on this head by me; CI must supply it.
- Past 100 rows, a run can have columns the schema and the preview lack. It predates this change and is disclosed.
- REST and webhook previews still omit a column that starts after row 10 (`preview-columns.md`, note 2). A different cause; needs its follow-up.
- `evaluation-2.md` and this report are untracked and still have to be committed. A reports-only commit moves the head past the reviewed SHA.

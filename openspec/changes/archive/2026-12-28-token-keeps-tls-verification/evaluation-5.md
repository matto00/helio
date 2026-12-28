## Evaluation Report — EVAL_CYCLES=1 (evaluation-5.md)

Tickets HEL-2281 and HEL-2305, PR #1608. Scope: only whether the merge of main clashes in meaning with the branch.
Reviewed HEAD: d69c542d7a44b964f8538d5c570a6a0ac71d882e.

**The merge is git's own.** `git merge-tree --write-tree d893273a1 cdbba711b` gives 11abe44a9b5f8ead6e7a7b49e111c645a95cff2d,
the tree of HEAD. HEAD's first parent is 14c643b29, an earlier merge of main, so there are two merge commits.

`origin/main` moved to 3eefa09a0 (react-redux bump, #1611) after the merge. It changes only `frontend/package.json` and
its lock file, and merges without conflict. It was not tested here.

### Phase 1: Spec Review — PASS
Issues: none from the merge. Both sides of `CONTRIBUTING.md`, `e2e/README.md`, `ci.yml` and
`ResourceTagMigrationSpec` are present. One older mismatch between the HEL-2305 spec text and the check is under
Non-blocking Suggestions, item 1.

- **`CONTRIBUTING.md`:** the test rules, "Jest doesn't check types" and the copied-database text cover different things.
  The hook text says five checks and the hook runs five.
- **`e2e/README.md`:** the slow-lane text describes today's weekly run. The test rules speak of a nightly run and say it
  isn't built yet (HEL-2306). No contradiction.
- **`ci.yml`:** `fetch-depth: 2`, `check:test-rules` and its self-test sit next to main's changes and upload-artifact v7.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Backend** (one `testOnly` run: 11 suites, 186 tests, 0 failed, 0 ignored, 0 canceled): SqlTlsTokenEditRaceSpec,
SqlTlsTokenEditRoutesSpec, SqlTlsModeProtectionSpec, ResourceTagMigrationSpec, DataSourceRepositorySpec,
EmptyClusterGuardSpec, ExistenceNotLeakedRoutesSpec, PatchSetStaleWidenedFingerprintRoutesSpec,
PatchSetUndoCombinedConnectorWiringSpec, PatchSetUndoDatasetLaterWorkSpec, WebhookIncrementalSwitchSpec.

- The two new route specs start their database through `ApiTokenAuthSupport` with the default `start`, and stage no
  migration.
- `ResourceTagMigrationSpec` stages V72 and then V93. It now uses main's `startEmpty`, is listed in `EmptyClusterList`,
  and keeps the branch's new assertions.

**The `frontend` CI job:** all of its npm steps were run locally and exit 0, including lint, typecheck, format, the
build, `check:test-rules` with its self-test, and the CI-only checks. `scripts/type-check-coverage.test.js` passes (8 tests).
Not run: the full jest suite (it passed in the hook on this commit, 14223 tests), the full backend suite and the browser
suite. CI runs those.

**`check:test-rules` on the merged tree:** OK against `origin/main`, with one note: DataSourceRepositorySpec
"update returns None for unknown id" is paired with "update returns NotFound for unknown id". The pairing is right.

**Replay of main's commits, each against its parent:**

| Commit | Result | Verdict |
| --- | --- | --- |
| cc598434d | OK, 147 files | Right. Its `removed-tests.json` answers its removals, and its new tests have labels. Four notes name files that only call a shared suite, a documented limit. |
| 0ad269da6 | 3 findings | One right, two false (below). |
| cdbba711b | OK, 0 test files | Right. |

- **Right:** removed jest test "publishes the bar's measured height as the body's bottom-clearance variable"
  (`PipelineMobileLayout.floatingRun.test.tsx:86`). HEL-2308 removed that mechanism, so an entry is due.
- **False, two findings with one cause:** `e2e/hel2288-billed-samples-on-request.spec.ts` is reported as one new test
  without a label and one removed test. It is the same test, extended and retitled. See item 1.

### Phase 3: UI Review — N/A
The caller excluded servers. The merge resolution changes no UI file, and the branch changes no `frontend/` file.

### Overall: PASS

### Non-blocking Suggestions

1. **BUG, Medium (HEL-2305, `scripts/check-test-rules/similar.mjs:20-28`): extending a test and retitling it is reported
   as a removal plus a new test.**
   - In the hel2288 test all 24 old lines are kept and 15 are added. `share()` divides by the lines of both versions, so
     it scores 0.76, under the 0.85 limit. The titles share 0.76 of their words, under 0.8.
   - `CONTRIBUTING.md` and `openspec/specs/test-rules-check/spec.md` ("Test retitled and edited in place") say the test
     pairs when "it keeps at least 85% of its lines". This one keeps 100%. The code follows design.md D4, so the design
     and the published text disagree.
   - It hits what rule 4 asks for: extend an existing test.
   - It doesn't block this merge. It isn't caused by the merge, it fails loudly instead of hiding a removal, and an
     author can answer it by adding a label and naming the extended test as the survivor.
   - Possible fix: also pair when the lines in common are at least 85% of the old test's lines (bodies over three lines),
     with a self-test case built from hel2288. The replay in `evidence/replay.md` must be repeated, because this pairs more.

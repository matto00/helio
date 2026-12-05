## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `5678d35bdede8d1079558590166a8adf99c448b4`. The base was resolved live with `resolve-review-base.sh`: `f1c6e869ab658bbb36ca76f451335521143bea3f` (origin/main, already merged into the branch).

Since the evaluator's head `31fc87cde`, only change-dir files have changed: evaluation-1/2.md, delivery-readiness.txt and tasks.md.

### What I verified (with evidence)

**Diff scope.** `git diff --name-only f1c6e869a HEAD` outside the change dir lists only:
- the 15 `services/sources/*.scala` files: 3 originals and 12 new;
- `services/sources/README.md`;
- `docs/live-draft-preview.md`.

`git diff f1c6e869a HEAD -- backend/src/test` is empty, so no test or call-site source changed.

**Verbatim move: my own check, independent of check_split.py.** I compared the sorted line multisets of the 3 base files (`git show f1c6e869a:`) against the 15 after files.
- Lines only in base: imports, the three constructor/implicit headers, and `private` modifiers.
- Lines only in after: the narrower import lines, package lines, trait headers with self-types, `extends`/`with` lines, closing braces, and the same declarations with `private` changed to `private[sources]`.
- No body line, string literal or message text was added, removed or changed.

**Initialization order.** I listed the member vals in base and after for each class or object:
- ContentSourceSupport: `log`, `fetchSizeLimitBytes`, the three `sys.env` `*MaxBytes`, `hostCharsetPattern`, then the three `*Extensions`.
- DataSourceService: `log`, `staticMaxRows`, `connectorCleanup`.
- SourceService: `log`, `lazy configEdit`.

Every val is still in its original body, in its original relative order; only modifiers widened. A grep for member-level `val`/`var`/`lazy`/`implicit`/`object`/`class`/`type` in the 10 `*Ops` trait files returns nothing, so the traits hold only defs and their `$init$` is empty.

**Logger identity.**
- `getLogger(getClass)` is still evaluated in the DataSourceService class body and in the ContentSourceSupport object body.
- `getLogger(classOf[SourceService])` is unchanged.
- `DataSourceDeleteAutoConnectorSpec` passed in my targeted run.

**Bytecode, reproduced myself.**
- Setup: fresh detached scratch worktrees at f1c6e869a and 5678d35bd. Each ran `sbt -J-Xmx3g compile` with rc 0.
- I ran the executor's `bytecode_compare.py` after reading it:
  - Its explain rules are narrow. A self-type `checkcast` is explained. A constructor-parameter accessor is explained only at count ≤ 1. A capturing default-argument lambda is explained only when it is paired with the same non-capturing twin.
  - An ExecutionContext swap, for example `system.executionContext`, would show as an unexplained external reference.
  - Result: every base method is present in the after group; TOTAL UNEXPLAINED 0 (raw 317).
  - SourceService refs are 1769/1821. The evaluator's records show 1767/1819; HEL-1963's merge moved the base too, and the extra count is the same 52.
- `classdiff.py`: 4669 classes before, 4679 after. Outside the split groups, 4626 are byte-identical and 0 differ. So every call site in main is unchanged at the class-file level.
- The ContentSourceSupport difference is 5+5 default-argument lambdas that now capture the trait `this`. That `this` is the singleton module. Same target, same arguments, no behaviour change.

**Tests.**
- I recounted the JUnit XML under `scratch/HEL-1985/runs/{before,after}-s0..7` with my own script, not `summarize.py`. The (suite, test, outcome) multisets are equal: 11825 = 11825, all passed in the XML, plus the 5 identical CANCELED HELIO_MEASURE tests.
- The after run's tree (017578322) is identical to HEAD under `services/sources`.
- Targeted run at HEAD (lane DB exported in the same command):
  - Command: `testOnly com.helio.services.sources.* *DataSourceRoutes* *DataSourceDeleteAutoConnector* *ContentSourceSupportSpec *AuditMutationInstrumentation*`.
  - Result: 55 suites; 658 succeeded, 0 failed, 3 canceled; "All tests passed".
  - It includes `RestSourceConstructionSiteSpec`, `ContentSourceSupportSpec` and `DataSourceDeleteAutoConnectorSpec`.
  - Log: `scratch/HEL-1985/sk-targeted.log`.
- I did not re-run the full testFull, for three reasons:
  - before and after are equal on the identical sources tree;
  - main's HEL-1963 merge shares no file with this split;
  - every class outside the split groups is byte-identical at HEAD.

**Gates (rc 0, run myself).**
- `check:scala-quality`: clean, 379 soft warnings. The over-250 warnings on the new files are informational.
- `check:schemas`: in sync.
- `check:openspec`: clean.

**Line counts.**
- Largest files under `services/sources`: SourceService 324, DataSourceService 307, DataSourceRefreshOps 302, ContentSourceSupport 288. All are ≤ 400.
- Re-measured with `git ls-files 'backend/src/main/**/*.scala' | xargs wc -l`: 9 files are still over 400, from InProcessPipelineEngine 1010 down to InsightRenderService 401. None is a sources file; all are 5c scope.
- So the PR must NOT close HEL-1949 by keyword. No closing keyword for HEL-1949 appears in the branch's commit messages or in the change dir.

**Doc pointers.** I checked each one against the file:
- `DataSourceService.scala:77,300`: line 77 is `staticMaxRows`, line 300 is `DatasetMaxRows = 500`.
- `SourceRefreshPreviewOps.scala:80,93`: these are `previewSql` and `previewRest`.
- `DataSourcePreviewOps.scala:14-26`: this is `preview` with its 500 clamp.

**UI.** None: there is no `frontend/**` change. The e2e smoke was not re-run, because the route classes and every class outside `services/sources` are byte-identical. It passed in cycle 1 on the same sources tree.

**Hygiene.** Scratch worktrees were removed with `git worktree remove`. No server was started, and the sbt batch runs exited. No `.env` file was read.

### Verdict: CONFIRM

### Non-blocking notes
- `frontend/src/features/sources/state/datasetRowsThunks.ts:33,48` still say `patchRow`/`deleteRow` are in `DataSourceService.scala`. They now live in `DataSourceRowWriteOps.scala`, mixed into the class. Design D6 deliberately leaves frontend comments untouched, and the member is still on the class type. Mention it alongside the 5b stale pointers in the PR body.
- I could not run the parent-epic-id grep: I do not hold the id. The orchestrator re-runs it at the final head, per delivery-readiness.txt 4.3.
- PR body: say that HEL-1949 closes after 5c (HEL-1984). Do not use a closing keyword for it.

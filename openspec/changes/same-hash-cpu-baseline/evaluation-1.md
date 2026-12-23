## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `3a3cb7b6df86adcaa28692279c834eeaa3a675e9`, base `4f50199c2b88e85197c31e4825711aa8fe3b555a`. I resolved the base live with
`resolve-review-base.sh`, and it equals `origin/main` after a fresh fetch. The branch is up to date with main.

### Phase 1: Spec Review — PASS

- **AC1 (DraftSave probe red on the pre-HEL-2221 code, passes reliably on CI).** It is red on c7a0af5c9 at ratio 18.40
  (`r1-blocked-DraftSaveSameHashSpec.txt:281`). That run uses the temporary copy, because the unmodified spec's new warm-up is
  not refused there. The unmodified spec is also red there (`r1-DraftSaveSameHashSpec.txt:564`). With mutation MA it is red at
  2.83 (`r2-MA.txt:1640-1641`). "Reliably on CI" cannot be shown before a PR exists. Task 2.13 stays open for it, which is correct.
- **AC2 (the other four specs, 11 probes, each changed assertion red by a mutation before and after).** All 12 probes print a ratio
  and go red under R2, and they are green without the mutation (see the table below). The probes are 1 + 2 + 1 + 4 + 4.
- **AC3 (no production limit or refusal change, no migration).** `git diff 4f50199c2...HEAD -- backend/src/main` is empty
  (0 bytes), and no migration was added.
- **Design D1.** `RequestCpu.belowHashedMap` (`RequestCpu.scala:45-62`) meets each part of D1:
  - It uses one meter, `cpuOf` with process CPU, for both sides.
  - It runs three back-to-back pairs (baseline, then request) with nothing between them.
  - The baseline is consumed through a volatile write.
  - It asserts `min(req) <= 0.8 * min(base)`.
  - It prints the `MEASURED ... ratio` line before it rethrows the request's own failure, so a red run carries its figures. The
    static R1 run confirms this: the ratio line comes first, then "201 Created was not equal to 400 Bad Request",
    `r1-blocked-SourceSameHashRequestRoutesSpec.txt:348-350`.
- **D2.** One fraction of 0.8 applies to all twelve probes. No probe overrides it: no `fraction =` appears at any call site.
- **D4.** The draft-save warm-up was added (`DraftSaveSameHashSpec.scala:65`).
- **No call site has a request between its baseline and its request.** Each probe makes its own `belowHashedMap` call, and the
  warm-ups come before the helper.
- **D5 exception (static dataset create).** `mutations.md` ("The static dataset create probe: R1 does not apply") says plainly
  that the old-code proof does not apply to that probe. It says the old-code red is the status assertion (201 instead of 400) and
  that the CPU assertion is proved by R2 only (MA 1.43 and 1.36). This matches the driver ruling `keep-with-r2-only` recorded in
  `workflow-state.md` (`RESOLVED_ESCALATION_1`).
- **Tasks.** 2.13 is the only open task, and it is post-PR by design. Every other checked task matches the diff.
- **Scope.** The diff touches six test files plus the change dir. It changes no specs, schemas or API contracts.
- **CONSTRAINTS.** `CONSTRAINTS: []` in `workflow-state.md`, so there is nothing to honour.

Issues: none.

### Phase 2: Code Review — PASS

**Gates (my own fresh runs, in WORKTREE_PATH; raw output in the main checkout's `.concertino/scratch/HEL-2248/eval1/`):**

- **Backend specs.** I ran `HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly <the five specs> com.helio.domain.engine.RequestNameLimitsSpec"`:
  38 succeeded, 0 failed, exit 0 (`green-eval.txt`). That covers every user of `RequestCpu` (`git grep -l RequestCpu -- backend/src`
  lists exactly these six specs plus the helper), and the run compiled the whole test tree. I did not run a full
  `sbt testFull`. The change touches only test sources whose sole consumers are those six specs, and the machine is shared under
  C4/C5, so I judged that proportionate.
- **Green ratios from my run.** Every ratio is at most 0.6. The largest is 0.34.

  | Probe | Ratio |
  | -- | -- |
  | draft save | 0.26 |
  | analyze-proposal | 0.09 |
  | preview step config | 0.34 |
  | preview frame row | 0.20 |
  | rename keys | 0.07 |
  | rename targets | 0.09 |
  | pipeline create | 0.07 |
  | stored-config GET | 0.07 |
  | source headers | 0.19 |
  | source parameters | 0.22 |
  | static columns | 0.21 |
  | schema edit | 0.17 |

- **Frontend gates.** None of them apply (no `frontend/**` change). For the hook check (driver point 6), see below.

**Driver points:**

1. **D1/D2 implemented as designed.** See Phase 1.
2. **Red evidence is runner output, and all 12 probes have a recorded red.**
   - Every R1 file starts with `c7a0af5c916a3242480075663b67e55d9300f3de`, followed by raw sbt output.
   - The R1 ratios, all at least 1.6, are:

     | Probe | R1 ratio | Source |
     | -- | -- | -- |
     | step config | 2.77 | unmodified spec |
     | step config | 2.97 | temporary copy |
     | frame row | 4.24 | temporary copy |
     | rename keys | 7.42 / 7.04 | |
     | rename targets | 3.29 | temporary copy |
     | pipeline create | 5.20 / 5.08 | |
     | stored GET | 2.91 / 3.07 | |
     | analyze-proposal | 5.39 | |
     | headers | 3.83 / 3.94 | |
     | parameters | 4.58 | temporary copy |
     | schema edit | 6.53 | temporary copy |
     | draft save | 18.40 | temporary copy |

   - The static probe has R1 0.55 plus the status red, and its R2 is 1.43 / 1.36.
   - The temporary-copy edits are only `Try` wrappers around the earlier blocking assertions (`r1-temp-copy.diff.txt`, 62 lines).
   - The mutations.md table matches the raw `MEASURED` lines in every row I checked.
3. **MA, a single change in `RequestNameLimits.problem`.** I read the call graph. Every probe claimed for MA reaches
   `problem`:
   - draft save: `DraftCallerNames.check`, `DraftCallerNames.scala:23`
   - analyze-proposal: `ProposalClientIds.scala:16`
   - preview step config: `DraftPreviewStepDecoder.scala:21`, then `jsonProblem`, then `problem`
   - frame row: `DraftPreviewRequestDecoder.scala:112` (per row) and `:54`
   - rename keys and targets: `PipelineStep.rawConfigProblem`, then `rawProblem`, then `jsonProblem`, then `problem` (`PipelineStep.scala:333`)
   - pipeline create: `PipelineCreatePreflight.scala:35`
   - source headers and parameters: `RestApiConfigPayload.namesProblem`, `SourceConfigPayloads.scala:183`
   - static columns: `DataSourceService.scala:267`
   - schema edit: `DataSourceRowReadOps.scala:110`

   Stored-config GET is claimed for M3 only. It does not reach `problem`, and correctly so: under MA it stays at 0.08.

   The runs agree with the reading. Every MA-claimed probe goes red with the helper's own failure text: for example
   `r2-MA.txt:1187`, "the request cost 840 ms ... ratio 1.75 ... allowed 0.80 (RequestCpu.scala:60)". For a probe whose path calls
   `problem` over more than the 16,000 names, the mutation builds more than one baseline's worth of map. Draft save is one:
   `DraftCallerNames.names` is `raw ++ raw.map(_.trim)`, 32,000 strings, which explains its 2.83. That makes the R2 stronger than
   "one map", never weaker, so it is not a defect.

   **analyze-proposal at 1.20 is not a weak guard.** D2's prediction of >= 1.32 assumed the old g of 0.32-0.40. The measured g
   with the new specs is 0.08-0.09, so "one map more" predicts about 1.09, and the measured 1.20 is consistent with that.

   **The headers red under M2 shows only a ratio line.** The temporary `Try` hides the failure text there
   (`r2-M2-M3.txt:342`, ratio 1.63 against the 0.8 bar). The same probe's unwrapped MA run shows the full CPU-assertion failure
   (`r2-MA.txt:1186-1187`), so the assertion itself is proven red.
4. **No production code change.** `git diff "$BASE_SHA"...HEAD -- backend/src/main` is empty, and the worktree has no
   uncommitted changes.
5. **HEL-2249 is verified as pre-existing.** I created a detached worktree of `origin/main` 4f50199c2, which contains none of
   this change, and ran `testOnly com.helio.api.routes.sources.*` there. The result was 321 succeeded and 1 failed:
   `DataSourceRoutesRowsAppendSpec` "should apply display name overrides to the committed DataType", "None was not equal to
   Some("Identifier") (DataSourceRoutesRowsAppendSpec.scala:79)" (`eval1/main-pkg-sources.txt`). This is identical to the
   executor's run on this branch. I removed the worktree afterwards, and `git worktree list` shows no eval1 entry.
6. **`git commit -n` is disclosed in both commit messages.** Commit 53b05b104 says jest was not run for that commit. It is an
   evidence-only commit with no frontend change. I ran every other pre-commit step by hand on HEAD, 35 scripts from
   `.husky/pre-commit` (repo-integrity through e2e-shard selftest), and all passed. `npm run lint` fails with 34 errors, all in
   the 9 rendered `scripts/concertino/**` files (CON-313), and in none of this diff's files. The diff has no JS/TS, so jest is
   not affected by it.
7. **File lengths stay under the limit.** `RequestCpu.scala` is 72 lines and the largest spec is 129 (Source), so all are well
   under 400.

**Code quality:** `check:scala-quality` passes. There are no inline FQNs in changed lines, no dead code, and no TODOs. The removed
`BudgetMs`, `best` and `millis` have no remaining users. Error handling is sound: `NonFatal` is caught in `cpuOf`, and the
request's failure is rethrown after the figures are printed. Type safety is fine.

Issues: none blocking.

### Phase 3: UI Review — N/A

Backend test-only change. No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed, so I started no
servers.

### Overall: PASS

### Non-blocking Suggestions

- `RequestCpu.scala:26`: the doc comment says "read here so building the map cannot be optimised away", but nothing reads
  `consumed`. The volatile write is what prevents elision. Reword it to "written here", or similar.
- `ProposalSameHashRoutesSpec.scala:114-116`: `SameHashNames.sameHash(RequestCpu.Probe)` is computed twice. Bind it once,
  for example `val ids = ...`, and use `ids` for both `steps` and the helper's `names`.
- `mutations.md`: the MA, M2 and M3 patches are described in prose only. A committed `r2-mutations.diff.txt` with the exact
  temporary production edits would make R2 reproducible, the way `r1-temp-copy.diff.txt` does for R1.
- `mutations.md` could state the reason for the analyze-proposal gap: the D2 prediction used the stale g of 0.32-0.40, and the
  measured g is 0.08-0.09, so about 1.09 is expected. As written, it says the gap was not investigated.
- The loaded run (D6) used `nice -n 19` busy loops rather than a second JVM. That is disclosed and weak by the executor's own
  account. Task 2.13's CI ratios are the real check, and any CI ratio above 0.6 must still escalate before merge.

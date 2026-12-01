## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 1a551240cbd479aae38c297a1feeeb7ad42b16f7. The diff base was resolved live: 85774540b741208c0e7cfe500d2043851d4ae485.

### Phase 1: Spec Review — FAIL

- AC1 (root cause confirmed by probe): PASS. `probe-1.1-replay.txt` and the committed fixture
  `backend/src/test/resources/insights/er1-overlapping-ci-prompt-run-46598503208.txt` show that render 1 read {10, 20}. I parsed
  the fixture independently: its `amount` citations are exactly 10.0 and 20.0, and `222` occurs only in Output id
  `c6f9c15c-...-9222-...`. `probe-1.2` reproduced the failure locally twice in 34 runs, both times on a UUID collision.
  No production race was found.
- AC2 (deterministic without weakening): PASS on substance. All four whole-prompt digit checks (old :222, :288, :298, :318)
  are now exact-set checks on parsed `amount` values (`InsightRenderServiceSpec.scala:262, 328, 338, 358`). Random ids and
  timestamps are no longer inputs to any assertion. The `amountsRead` helper fails loudly when tags or citations are missing,
  and the test at :84-87 covers that case.
- AC3 (known-flake list): this list is held in the driver brief, so the lane reports the removal. That is in scope as planned.
- Task items: all are marked done and match the diff. No scope creep: test code, one test resource and evidence only.
- CONSTRAINTS C1-C5: honoured in the diff. Evidence is committed as `.txt` in the change directory.
- **Issue (design Decision 4 divergence):** `mutations.txt` cites red lines that do not match the committed file. Decision 4
  requires each evidence `.txt` to name the file:line that went red.
  - Mutant (b) is production-only, so the test file is unchanged. Its red must therefore land at the committed file's line.
    I re-ran it on HEAD and the red is at `InsightRenderServiceSpec.scala:337` (`model.sends shouldBe 2`). `mutations.txt`
    says `:335`, which in the committed file is `isolate(fx)`.
  - Mutant (a) cites `:327`. In the committed file the target assertion is at `:328`, and `:327` is `model.sends shouldBe 1`.
    My own (a) mutant (one inserted line) went red at `:329`, which is the expected 328 + 1.
  - The failure messages match my reruns (`Set(111.0, 222.0) was not equal to Set(10.0, 20.0)`; `1 was not equal to 2`), so
    the substance holds. The cited lines suggest the evidence was captured on an earlier revision of the spec file.

### Phase 2: Code Review — PASS

Gates were run fresh in WORKTREE_PATH (CLEAN_WORKTREE not set), with ANTHROPIC_API_KEY empty and `nice -n 19 sbt -J-Xmx3g`:
- Full spec file `testOnly com.helio.services.insights.InsightRenderServiceSpec`, 3 consecutive runs: each reported
  `Tests: succeeded 37, failed 0`, and sbt exited 0.
- Mutation (a), test-side: run 2 was given `InsightRunTrigger.NoOp`, with `commitGate.success(()); awaitDb(run2)` placed before
  `releaseRender1.success(())`. RED: `Set(111.0, 222.0) was not equal to Set(10.0, 20.0) (InsightRenderServiceSpec.scala:329)`,
  failed 1 of 37. Reverted with `git checkout`.
- Mutation (b), production: in `InsightSchedule.scala:40`, `att.minus(overlapGrace)` was changed to `att`. RED:
  `1 was not equal to 2 (InsightRenderServiceSpec.scala:337)`, failed 1 of 37. Reverted. `git diff HEAD` is empty afterwards.
- `npm run check:scala-quality` is clean (exit 0; soft warnings only). `check:openspec`, `check:test-temp-dir-hygiene`,
  `check:no-credential-leak` and `format:check` are also clean. The repo has no scalafmt config.
- EmbeddedPostgres verified: the spec's `startHarness()` is `OutputHistoryApiHarness.scala:67-69`, which calls
  `VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder()...)`. No lane DB is touched.
- Code: the helper uses the production `InsightPrompts.OpenTag`/`CloseTag` constants. It is typed, not over-engineered, has no
  dead code and no inline FQNs in added lines. I did not re-run the 70-run determinism batch. The determinism argument rests on
  removing the random input from the assertion, and I verified that by reading the code.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes.

### Overall: FAIL

### Change Requests
1. `openspec/changes/deterministic-insight-er1-test/mutations.txt`: correct the cited red lines so they match the committed
   `InsightRenderServiceSpec.scala`. For (b), change `:335` to `:337` (`model.sends shouldBe 2`) in both the heading line and
   the pasted output, or re-run (b) on HEAD and paste that output. For (a), state the line the target assertion has in the
   committed file (`:328`) and the line it went red at in the mutant as actually applied. The cleanest way is to re-run (a)
   on HEAD and paste its output verbatim. Also re-check that (c)'s `line 80`/`line 81` refer to the mutant as inserted into
   the committed file. No test or production code change is needed.

### Non-blocking Suggestions
- `InsightRenderServiceSpec.scala:81` (`should not be Set(111.0, 222.0)`) is implied by :80's exact equality. Consider dropping it.
- The spec file grew from 599 to 640 lines (soft budget 250; CONTRIBUTING says to propose a split rather than add once a file
  passes ~400). Consider moving `amountsRead` plus the two helper tests into `InsightRenderFixture` or a small
  `InsightPromptDataSpec`, or propose the split in the PR description.
- `proposal.md`, `design.md`, `ticket.md`, `skeptic-design-*.md` and `.openspec.yaml` in the change directory are still
  untracked. Make sure they are committed before archive.

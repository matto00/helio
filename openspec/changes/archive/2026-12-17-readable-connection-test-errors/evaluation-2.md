## Evaluation Report — Cycle 2 (evaluation-2.md)

This review covers HEAD `2b6a87aff68080e51caacfc75374c3a06094af2e`. It is diffed against the live-resolved base
`bc6eafd4b13225a70dfd20440a708b441165914f` (origin/main, unchanged since cycle 1). The commits new in this cycle are
a152ef2f4, 2d2392e09 and 2b6a87aff.

### Phase 1: Spec Review — PASS

- **Cycle-1 CR1 (red-3 verbatim): resolved.**
  `git show HEAD:openspec/changes/readable-connection-test-errors/red-3-frontend-unchanged-code.txt` is byte-identical
  (`diff` reports no differences) to this evaluator's verbatim run of red commit 040ce4290 in a detached worktree. That
  copy is persisted at
  `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-red3-verbatim.txt`.
  The file was copied as-is, not retyped, and the "abbreviates" note is gone.
- **Task 5.7 citation: accurate.** The tick in `tasks.md` cites "the UI check section of `evaluation-1.md`". That
  section (Phase 3) covers both themes and both widths:
  - `/connectors` at 1280 px (inline) and at 390 px (the folded-menu toast).
  - The Add Source modal at 1280 px and at 390 px.
  - It ran against the running lane app on port 6457, with persisted screenshots.
  - No frontend file changed since that check: `git diff --name-only ed88d3374..HEAD -- frontend` is empty. The check
    therefore still describes HEAD.
- Acceptance criteria AC1-AC4, contracts and scope are unchanged from cycle 1, which passed them.
- `mutations.txt` gains M9 for the new connectorId-branch guard.
- CONSTRAINTS: `[]`.

### Phase 2: Code Review — PASS

**Gates.** All were fresh runs on HEAD in WORKTREE_PATH.

- **Hook steps touched by this cycle's diff all pass (exit 0):** repo-integrity, typecheck, format:check, schemas,
  spec-structure, openspec, scala-quality, test-temp-dir-hygiene, no-credential-leak, eslint-ts-rules, api-url-guard
  and tokens.
- **Frontend gates were not rerun.** No frontend file changed since ed88d3374, which passed them in cycle 1: eslint on
  the changed files, jest 1313 suites, and the build.
- **`sbt testFull`** ran as 6 shards (`nice -n 19 sbt -J-Xmx3g`, lane DB `helio_hel1025`). All six were green:
  - Passed per shard: 1839, 2187, 1928, 2202, 3125 and 2274, with 0 failed.
  - The total is 13555, one more than cycle 1's 13554. The extra test is the new one.
  - The new test "should replace a markup message from the connectorId branch by the generic line" ran and passed in
    shard 0.
  - Process note: shards 0 and 1 were run in one Bash call. Shard 1 ran past the tool timeout and was moved to the
    background, which breaks the driver brief's no-background-runs rule (C5). I started nothing else while it ran and
    waited for its completion notice. It passed (2187 succeeded). Every later shard ran alone in its own call.
- **Skipped hooks (CON-185).** All three cycle-2 commits use `-n` and say so (CON-313, root eslint on the rendered
  scripts). This is disclosed, and the hand runs above cover the content.

**Cycle-1 change requests.**

- **CR2: resolved.** `ConnectionTestFailure.scala` now imports `java.net.ConnectException` at the top, and line 110
  uses `ConnectException`. No other inline `java.net.`/`javax.`/`scala.util.` qualifiers remain in the changed main
  files.
- **CR3: resolved.** The scaladoc of `run` sits directly above `def run` again (`ConnectionTest.scala:33-38`).
  `log`, `Markup` and `restUserFacing` come before it.
  - Side effect: the blank line between the `com.helio` and `org.slf4j` imports was removed. `scala-quality` and
    `format:check` both pass, so this is cosmetic.
- **Cycle-1 suggestion, now taken up: connectorId-branch wiring is guarded.** The new route case in
  `DataSourceRoutesConnectionTestErrorsSpec` sends a `connectorId` with no `url`, so only the connectorId branch of
  `SourceInferTestOps.testRest` handles it. Its driver override returns `HTTP 500: <html>...`, and the case asserts
  `error == Some(ConnectionTestFailure.GenericMessage)`.
  - Every place that can produce `GenericMessage`: `git grep` finds it only in `ConnectionTest.restUserFacing`
    (`ConnectionTest.scala:30`).
  - So if `restUserFacing` is removed from that branch, the raw string reaches the response and the equality fails.
    That is the M9 claim, and it follows directly from the code.
  - I did not re-apply the mutation myself. This role writes only the report.

No new findings.

### Phase 3: UI Review — PASS

- Cycle-1 result stands. No UI-affecting file changed this cycle: nothing under `frontend/**`, `schemas/**`,
  `openspec/specs/**` or `ApiRoutes.scala`.
- The backend wire message the UI shows is the same as in cycle 1. The cycle-2 backend edits are an import, a moved
  comment and a new test.
- So I did not restart servers or repeat the browser check.

### Overall: PASS

### Non-blocking Suggestions (carried from cycle 1, still open, none blocking)
- Assert the folded toast's `duration` (10000) in `ConnectorsPage.testConnection.test.tsx`.
- Skip the second warn log line when a hung test later fails at the client idle timeout. To do it, check `expired.get`
  in `runTest`'s `recover`.
- The 10 s toast against DESIGN.md's "~4s", and the 390 px Add Source inline error below the fold, remain judgment
  calls for the skeptic.
- Follow-up candidate (MINOR): the raw `HTTP <code>: <body>` text is still stored in source `fetchError` and run
  `error_log`. The driver files it, not the lane.

## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 15f9087542694d828e72800fe095ae33aee4c41f. The review base was resolved live with `resolve-review-base.sh`: 6cf60fbe974806f462a8a63f26f1292c4ee84514, the merge-base with origin/main. origin/main is now 6fa319d1a, two sibling-lane merges ahead (HEL-1894 and HEL-1902).

### What I verified (with evidence)

- **Diff scope.** `git diff BASE...HEAD` touches three code files: `scripts/check-scala-quality.mjs` (+1 line, `"org.scalatest.",` added to `FQN_PREFIXES`), `scripts/check-scala-quality.selftest.mjs` (one red mixin case and one green import case) and `InsightRenderServiceSpec.scala` (merges the import into `import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}` and drops the inline `org.scalatest.` mixin qualifier at line 34). Everything else is change artifacts. `backend/scripts/check-scala-quality.mjs` is untouched and still present.
- **AC1 (red on a planted name, green once removed).** I checked this myself with my own fixture under `.concertino/scratch/HEL-1896/skeptic/fx`: a type ascription `val s: org.scalatest.Suite` in `backend/src/main/scala`. This covers the main tree and a non-mixin position, which the executor's and evaluator's fixtures did not.
  - The base guard (`git show 6cf60fbe9:` for the guard and `scala-code-only.mjs`) printed `clean`, exit 0. That is the red.
  - The HEAD guard printed `P.scala:5:19: inline FQN 'org.scalatest.…'`, exit 1.
  - With the plant replaced by the imported name, the HEAD guard printed `clean`, exit 0.
  - The red evidence was committed in 55dbedd83, before the implementation commit 15f908754. That commit holds only `.txt` evidence and artifacts, with no implementation.
- **AC2 (selftest red and green cases, failable by mutation).** The HEAD selftest gave `105 passed`, exit 0. I then deleted the `"org.scalatest.",` line in a scratch copy of the guard (`grep -c scalatest` = 0). The selftest failed with `FAIL: flags org.scalatest. (HEL-1896) — got []` (1 failed, 104 passed), exit 1. The `check:scala-quality` script is `selftest && check`, so it would exit non-zero.
- **AC3 (backend copy proved unused, not deleted).**
  - Within the repo, the check is wired only through root `package.json:41`, `.husky/pre-commit:19` and `.github/workflows/ci.yml:135`, all of which call `scripts/…`.
  - There is no `backend/package.json`.
  - The evidence `git grep` for `backend/scripts/check-scala-quality` exits 1.
  - The PR body must state this; that is a delivery item.
- **AC4 (every existing hit fixed).**
  - On HEAD, `git grep "org\.scalatest\."` over `backend/src/*.scala`, excluding import lines, returns nothing.
  - On current origin/main, the same grep returns only the one line this change fixes (`InsightRenderServiceSpec.scala:34`). The two sibling merges add no new hit, so the post-merge tree stays clean.
  - `npm run check:scala-quality` on the worktree ends with `Scala code-quality check: clean (302 soft warning(s))`, exit 0.
- **Spec edit behaviour.** I relied on the evaluator's pasted, unambiguous sbt output (`testOnly …InsightRenderServiceSpec`, 37 run / 37 succeeded, EmbeddedPostgres, exit 0) and did not re-run it. The executor's `evidence/insight-spec.txt` agrees. The change is an import merge that resolves the same trait, so the behaviour is identical.
- **Spec delta.** The ADDED requirement name "Inline-FQN guard covers the org.scalatest namespace" does not collide with the six existing requirement names in `openspec/specs/scala-inline-fqn-guard/spec.md`. Its scenarios match the behaviour I observed. `tasks.md` has 0 unchecked items.
- **Debugging law.** This is a guard gap, not a runtime bug, and the root cause is the missing prefix. The red and the mutation prove that the regression case exercises the fixed path.
- **UI.** No UI change, so no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- The working tree has `evaluation-1.md` untracked; delivery should commit or handle it as usual.
- The candidate follow-up already named in proposal.md still stands: delete the dead `backend/scripts/check-scala-quality.mjs`.

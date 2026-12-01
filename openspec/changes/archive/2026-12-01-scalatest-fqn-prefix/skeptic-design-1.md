## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6cf60fbe974806f462a8a63f26f1292c4ee84514 (branch task/scalatest-fqn-quality-check/HEL-1896; only the untracked change dir differs from main).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/scalatest-fqn-quality-check/HEL-1896`.
- **Live guard wiring (design.md Context):** `.husky/pre-commit` runs `npm run check:scala-quality`. Root `package.json:41` is `node scripts/check-scala-quality.selftest.mjs && node scripts/check-scala-quality.mjs`. `.github/workflows/ci.yml:135` runs the same npm script. All three citations are accurate.
- **The backend copy has no caller:** `git grep -n check-scala-quality` over the tracked tree, excluding `.env*` and archived changes, returns only the root script, its selftest, `package.json:41-42`, prose comments, a parity-selftest fixture string (`scripts/check-precommit-ci-parity.selftest.mjs:17`, which names the root script), and a spec. Nothing references `backend/scripts/check-scala-quality.mjs`. `backend/package.json` does not exist. A grep of the untracked rendered dirs (`.claude`, `.concertino`, `scripts/concertino`, excluding env files) for `backend/scripts/check-scala` found nothing. The file was last touched by HEL-851 (`e14be4d0d`). The "stale fork, unused" claim holds.
- **Exactly one existing hit:** `grep -rnE "org\.scalatest\.\w"` over `backend/src/{main,test}/scala` found one non-import/package line, `InsightRenderServiceSpec.scala:34` (`... with BeforeAndAfterAll with org.scalatest.BeforeAndAfterEach with InsightRenderFixture {`). This grep finds a superset of what the guard can flag, because it also counts strings and comments. The file already imports `org.scalatest.BeforeAndAfterAll` (line 16), so design Decision 2's import placement is concrete and preserves behaviour.
- **The defect is real today:** `node scripts/check-scala-quality.mjs` on the unchanged tree printed `clean (302 soft warning(s))` and exited 0, even with that inline name present. The existing `scala.` prefix does not match it, because `org.scalatest.` has no `scala.` substring.
- **False positives (e.g. `org.scalatestplus.`):** `fqnLineRegex` is `(prefixes...)\w`, so `org.scalatest.` requires a literal `.` right after `scalatest`. `org.scalatestplus.mockito...` cannot match. There are also no `scalatestplus` references in `backend/src`. The non-goal is stated correctly. The prefix ends in `.`, so `assertPrefixesEndInDot` accepts it.
- **The CLI root argument exists:** `main()` reads `process.argv[2]` as the repo root and scans `<root>/backend/src/{main,test}/scala`. The planted-fixture plan in Decision 3a and tasks 1.1/3.1 can be carried out.
- **Selftest mechanics:** red cases assert `hardErrors.length === 1` per line and green cases assert 0. A new `org.scalatest.` red case fails against the unchanged guard and fails again after the mutation in task 3.3. That makes the proof falsifiable, as AC2 requires.
- **Spec delta:** the `scala-inline-fqn-guard` capability exists (`openspec/specs/scala-inline-fqn-guard/spec.md`). Listing it under "Modified Capabilities" with an `## ADDED Requirements` delta is consistent. The new requirement does not collide with an existing requirement name. Its three scenarios map onto AC1 (red/green), AC2 (exempt import, selftest mutation) and AC4 (tree clean).
- **AC coverage:** AC1 -> tasks 1.1, 3.1, 3.2. AC2 -> tasks 1.2, 3.3. AC3 -> task 2.3, plus the proposal's PR statement. AC4 -> tasks 2.2, 3.2, 3.4. Nothing is out of scope: the backend copy is explicitly not deleted, and no extra prefixes are added.
- **No placeholders or contradictions:** no TODO/TBD. The proposal, design and tasks agree on which file changes and which is left alone.

### Verdict: CONFIRM

### Non-blocking notes

- **Task 1.3:** committing the red selftest case will be refused by the pre-commit hook, because `check:scala-quality` runs the selftest and that case fails. The task already allows for this ("keep the .txt evidence"). The executor should commit only the evidence `.txt` files at that step, or use `-n` and call it out per CLAUDE.md. Do not stage the failing selftest edit and then drop it silently.
- **Tasks 1.1 and 3.1:** the planted file must sit under `<fixtureRoot>/backend/src/test/scala/...` (or `main/scala`). The CLI walks only those two roots, so a file placed anywhere else gives exit 0 both before and after the fix. That would make the "red" meaningless, although the green run in 3.1 would expose it.
- **The green import case (`import org.scalatest.BeforeAndAfterEach`)** passes whether or not the prefix exists. It documents the exemption but cannot detect a missing prefix. That is fine as long as the red case and the mutation in task 3.3 carry the falsifiability, as planned.
- **Untracked change dir:** the change dir is currently untracked. Make sure `ticket.md` and `workflow-state.md` are handled as the workflow intends when committing.

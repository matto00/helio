## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 35977bf253442b2ff7df917942d29461479cc0fd (worktree clean apart from the untracked change dir).

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/test-joinurl-slash-handling/HEL-1921`.
- Read ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (`skip_specs: true`).
- Design claim "joinUrl at RestRequestComposer.scala:17, four branches": confirmed. Lines 17-22 are empty endpoint -> base, both slashes -> `stripPrefix("/")`, neither -> insert `/`, else concatenate.
- Claim "object is `private[connectors]`": confirmed (line 12). The new spec in package `com.helio.domain.connectors` can reach it.
- Claim "public delegate `RestApiConnectorDriver.joinUrl` at line 102": confirmed. `RestSourceConnectorMigration.scala:72` references it, in a scaladoc.
- Claim "no spec references joinUrl": `grep -rn joinUrl backend/src` returns only main-code hits, none in `backend/src/test`. Confirmed.
- Style reference `RemoteErrorTextSpec` exists in the same test package (`AnyWordSpec with Matchers`, pure). Confirmed.
- The new file name `RestRequestComposerJoinUrlSpec.scala` does not collide with any existing file in `backend/src/test/scala/com/helio/domain/connectors/`, so C16 (new file only) holds.
- Mutation soundness, traced by hand against the source:
  - M1 (drop `.stripPrefix("/")`): `.../v1/` + `/items` gives `.../v1//items`, so the both-slash case goes red. This covers the AC.
  - M2 (drop `"/" +`): `.../v1` + `items` gives `.../v1items`, so the neither-slash case goes red.
  - M3 (drop the empty branch): `.../v1` + `""` falls to the insert branch and gives `.../v1/`, so it goes red. `.../v1/` + `""` falls to the concatenate branch and stays `.../v1/`, so that case stays GREEN under M3. design.md's parenthetical already says this. The run as a whole is still red.
- AC coverage: AC1 (2x2 matrix plus empty endpoint) is covered by Decision 3 / task 1.1. AC2 (the stripPrefix mutation goes red) is covered by M1 / task 1.2. Driver additions (evidence committed, mutation never committed, test-only, new spec file) are covered by tasks 1.2-1.4 and C12/C15/C16.
- Precedent for committing `.txt` evidence in change dirs: archived changes contain it (for example `2026-11-25-public-viewer-layout-content/mutation-evidence.txt`, and the `evidence/` dir in `2026-12-01-split-rest-request-composer`). So the hygiene hook should not object to the layout.
- No API or schema change, so skipping the spec delta is correct.
- No placeholders, TODO or TBD found. Proposal, design and tasks are mutually consistent.

### Verdict: CONFIRM

### Non-blocking notes
- design.md Decision 4 M3 says "expect the empty-endpoint cases red". Only the base-without-slash empty case goes red. The base-with-slash empty case stays green because it falls through to plain concatenation. The executor/evaluator should judge M3 as "the run is red and the `.../v1` + `""` case is the failing one", not expect both empty cases to fail.
- `evidence/*.txt` paths in tasks.md are relative. Per proposal Impact they belong under the change directory (`openspec/changes/test-joinurl-slash-handling/evidence/`), not the worktree root or `.concertino/runs`. The executor should place them there.
- Task 1.4's base-diff check uses the hard-coded `35977bf25`. That matches HEAD now, but if the branch is reconciled with main mid-run, use the live review base instead.
- Run the spec scoped (`sbt -J-Xmx3g "testOnly com.helio.domain.connectors.RestRequestComposerJoinUrlSpec"` under `nice -n 19`) per C4/C5. Use `testOnly`, not bare `sbt test`: sbt 2 can cache bare `test` into a zero-test run, which would make a "red" or "green" evidence file meaningless. The evaluator should check each evidence `.txt` shows a non-zero test count.

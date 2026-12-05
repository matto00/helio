## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 2492ed11313a54fdbf7530c1aceae836ef9a14cf. Review base resolved live with `resolve-review-base.sh`
(main/origin): af2a9bbeaa4202f63c9ce7df8748910acccf4d63, which equals `origin/main` right now. There is nothing to
merge from main. All scripts and outputs I used are under
`/home/matt/Development/helio/.concertino/scratch/HEL-1982/skeptic/` (`linediff.py`, `chunks.py`, `dis.sh`,
`refs.py`, `refs2.py`, `dis-base/`, `dis-c1/`, `dis-head/`, `sig-*.txt`). I built my own checks and did not reuse
the executor's or evaluator's.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-persistence-repositories/HEL-1982`.

**AC1: line counts.** I ran `wc -l` on every file in the branch diff outside the evidence directory.
- The largest code file is `NodeSnapshotRepository.scala` at 346 lines. The six originals are 346, 338, 332, 306,
  296 and 275 lines. The 21 trait files run from 75 to 289 lines.
- `scripts/check-node-root-encoding.mjs` grew from 284 to 286 lines.
- `docs/live-draft-preview.md` is 802 lines at both base and HEAD. It was already over the limit, and this PR edits
  5 lines in place without growing it.
- Every file this PR creates or grows is at or under 400 lines.

**AC2: structure only, source level.** I wrote two checks of my own.

1. A line multiset check (`linediff.py`). It compares the six base files against the six originals plus every
   added `.scala` file in those packages.
   - Removed lines: only the D2 modifier lines (`private` became `private[pipelines]` or `private[sources]`), the
     class headers and constructor parameter lines, and file-level import lines that were split up or pruned.
   - Added lines: only trait headers, `extends`/`with` clauses, imports (including one class-body import per
     trait), `package` lines, blank lines and closing `}` lines.
   - No line of a method body, SQL literal, DBIO chain, `withUserContext`/`withSystemContext` call,
     `.transactionally` or `forUpdate` was added, removed or edited.
2. An ordered contiguity check (`chunks.py`). I split every file at blank lines and normalized the
   `private[pkg]` modifier back to `private`. All 337 member chunks are contiguous spans of the base file, with 0
   failures. Code was therefore moved verbatim and never re-spliced between methods. So the pool or session
   context each statement runs on is unchanged per member, not only in total.

Other source-level checks:
- The trait files declare no `val`, `var`, `lazy val`, `object`, `type` or `implicit`. The only `implicit` text
  is the word "implicitly" in a comment in `PipelineRunCapOps.scala:121`.
- The class-level vals appear in the same order as in base in all six classes (6, 4, 7, 6, 1 and 3 vals). Scala
  initializes trait bodies before the class body, and these traits have no initializers, so construction order
  is unchanged.

**AC2: structure only, bytecode level.** I compiled base (af2a9bbea) and HEAD with `sbt -J-Xmx3g compile`, each
successful, and disassembled every class in `persistence/{pipelines,sources}` with `javap -c -p` (291 classes at
base, 312 at HEAD). `refs2.py` compares, per repository group, every cross-owner Method, Field, String-constant and
InvokeDynamic reference: the calls into `DbContext`, Slick, spray and the companion objects, plus every SQL string.
- Missing at HEAD: 0 references in every group, apart from the 5 PipelineStep lambdas described below.
- Extra at HEAD: only `checkcast` class references to the group's own class and traits (self-type casts), one
  `lambdaDeserialize` bootstrap per trait, and 5 PipelineStep lambdas that now capture `this`.
- These match the evaluator's 29 residuals. No implicit resolution, overload choice, pool call or SQL text changed.

**Public API.** No public or protected method on any of the six classes disappeared: 0 missing per class once the
compiler's static `$anonfun$` lambda bodies are excluded (`sig-base-*.txt` against `sig-head-*.txt`). Trait methods
reach the classes through Scala's forwarders.

**Override interception and name capture.**
- Mixins keep `this` as the same object, and the moved methods are called virtually, so a test override still
  intercepts the calls it intercepted before.
- Widening `ctx`, `ec`, `locks`, `table` and other members to package-private could change name resolution inside
  an anonymous subclass declared in the same package. I checked every `new XRepository(...) { ... }` and
  `extends XRepository(...)` body under `backend/src` for these names:
  - The only subclass in the same package is `DataSourceReferenceGuardDeleteSpec.scala:258`, which overrides only
    `findReferences`.
  - The one hit for a widened name is `ec` in `DraftPreviewBoundFixture.scala:63`. That fixture is in
    `com.helio.testsupport`, where the member is not accessible, and it is the same object passed to the
    constructor anyway.
  - The `ctx` hits in `DraftPreviewApiFixture` are inside an anonymous `DbContext`, not a repository.
- No behaviour can change through name capture.

**AC3: call sites.** `git diff --stat af2a9bbea...HEAD -- backend/src/test frontend e2e backend/project` is empty.
The companion objects are byte-identical: none of their lines appear in the removed set.

**Pinned members.**
- `rowToDomain` and its `RestSource(` construction stay in `DataSourceRepository.scala` (lines 57 and 78).
- In `NodeSnapshotRepository.scala`:
  - `nodeFilterFragment` stays at :194 as `private def`.
  - `listRows` stays at :157.
  - `overwriteRowsActionRendering` stays at :108 as `private[persistence]`.
- `TARGET_FILES` in the node-root-encoding guard gained `OutputWriteOps.scala` and `NodeSnapshotOverwriteOps.scala`.

**Does the evidence cover the final HEAD?** I reproduced this myself; I did not take the evaluator's word for it.
- I compiled 259d77687, the tree the evaluator's cycle-1 `sbt testFull` measured, and HEAD.
- The full `javap -c -p` disassembly of all 312 classes in both packages is identical, after stripping
  constant-pool indices and mapping `PipelineRunStateOps` to `PipelineLastRunOps`: `diff -rq` reports nothing.
- Between 259d77687 and HEAD, no main or test source outside those two packages changed. The only other changes
  are documentation and openspec files.
- The bytecode the suite runs against is therefore instruction-for-instruction the bytecode that passed it. I agree
  with the evaluator that a second full `testFull` would measure nothing new.

What bytecode cannot cover is tests that read source text.
- I enumerated every test that reads `src/main/scala`. There are 9 files: 8 specs plus the support file
  `ExistenceNotLeakedRows`.
- `ExistenceNotLeakedRows` scans for access-helper calls and `ServiceError.Forbidden(`. None of the persistence
  files contain either (`grep` rc=1).
- I ran the 8 specs fresh at HEAD with lane DB `helio_hel1982`: "Run completed in 5 seconds", 8 suites, 66 tests,
  all passed.

**The test runs actually ran the split code.** This is self-authenticating, not inferred from file times.
- The evaluator's shard logs contain stack frames from the split trait files: `PipelineLookupOps.findByIdInternal`
  and `DataSourceAppendOps.$anonfun$appendBuiltRowAction$21`.
- The executor's after-shard logs contain `PipelineRunReadOps.scala:88` and `DataSourceAppendOps.scala:202`.
- So both runs measured the split tree, even though the executor's logs predate the split commit's timestamp.
- The committed `tests-before-outcomes.txt` and `tests-after-outcomes.txt` are byte-identical (`cmp`): 11758
  tests, all passed.
- The base logs name `wt-base` as their build path; the after logs name the lane worktree.

**Gates at HEAD (fresh):**
- `check:node-root-encoding`: "clean (6 file(s) scanned)", exit 0.
- Its selftest: all cases passed, exit 0.
- `check:scala-quality`: clean, exit 0. The 379 soft warnings are informational.
- `check:schemas`: in sync, exit 0.
- `check:openspec`: clean, exit 0.

**e2e smoke.** The PR changes no UI, so the design-judgment step does not apply. The evaluator's HEAD-time smoke
log (`eval1/c2-e2e.log`) ends "26 passed (2.0m)" over 10 pipeline and data-source specs. Because the bytecode is
identical, I accepted that log rather than re-running it.

**Epic-id hygiene.** I searched for the parent epic's identifier (fetched from Linear, not written here) in four
places:
- the full branch diff: 0 hits
- commit messages since base: 0 hits
- the change directory, including the untracked `evaluation-2.md`: 0 hits
- the branch name: 0 hits

**Gate-defect audit (CON-160).** This verdict rests on no mtime-ordering claim. Where file times disagreed (the
executor's after logs predate the split commit), I used the stack-frame content instead.

### Verdict: CONFIRM

### Non-blocking notes
- `tasks.md` items 4.1 to 4.3 are still unchecked. For 4.1, `origin/main` equals the base, so the merge is a
  no-op. For 4.2, my search found zero hits. For 4.3, the evidence directory does not yet name the e2e spec files;
  `evaluation-2.md` lists them. The orchestrator should tick these items or record them before delivery.
- `evidence/modifier-changes.txt:12` still names `PipelineRunStateOps.scala`. This is evidence text only.
- `PipelineRunReadOps` holds `insertAssertions`, which is a write. The grouping name is cosmetic.
- Moved `private` members widened to package-private now compile to public, virtual JVM methods. A future
  subclass outside the package that declares a method with the same signature would override them at runtime.
  No such subclass exists today; I checked every subclass.

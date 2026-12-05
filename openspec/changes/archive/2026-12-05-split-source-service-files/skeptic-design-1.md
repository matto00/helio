## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `1c0faea99256b358fc9abff0b34faad441dd9b58` (branch `task/split-source-service-files/HEL-1985`; the
change dir is the only untracked content). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio
branch=task/split-source-service-files/HEL-1985`.

### What I verified (with evidence)

**Factual claims in design.md Context, checked against the base files**
- Line counts: `wc -l` gives 1531 / 505 / 438 (total 2474). Matches.
- `DataSourceService`: the class runs from line 57 to 1403. The constructor is exactly as quoted, including
  `(implicit ec: ExecutionContext, @annotation.unused mat: Materializer, system: ActorSystem[_])` at line 72. The class
  vals are `log = LoggerFactory.getLogger(getClass)` (74), `staticMaxRows` (76) and `connectorCleanup` (78). The
  companion is at 1404-1486, and the top-level `RowWriteRow`/`RowWriteResult`/`RowListResult`/`RowMutationResult`
  types are at 1488-1531. Matches.
- `SourceService`: the constructor and `(implicit ec: ExecutionContext)` match. `log = getLogger(classOf[SourceService])`
  is at line 60, `lazy val configEdit` at 62, and the companion's `RestCreatePlan`/`InlineDryRunSchema` match. (`private
  def audit` at 52 comes before `log`. It is a def, so it has no init-order effect.)
- `ContentSourceSupport`: `EgressCheck` is at 17-27 (doc plus 21-27). The object has `log` (38), `fetchSizeLimitBytes`
  (74), the three `sys.env` size vals (83-88), `hostCharsetPattern` (238) and the `*Extensions` sets (404-410).
  `fetchUrl`/`fetchUrlWithLimit` hold local `implicit val ec`/`mat` (339-340, 392). Matches. `git grep -oE
  'ContentSourceSupport\.[a-zA-Z]+' -- backend/src` gives 276 hits, so "~260 sites" is accurate.
- No member-level `import` exists in any of the three bodies, and there are no class-level `implicit val/def` (grep
  `^\s+import` / `implicit (val|def|object|lazy)`). The design therefore correctly treats file-level imports and
  constructor implicits as the only implicit sources.
- No nested types (class/object/trait/type) exist in the `DataSourceService`, `SourceService` or `ContentSourceSupport`
  class/object bodies. The only nested type is `StaticChecked`, in the companion, which stays.
- There are no overloaded method names in `DataSourceService` (71 defs, all unique), and no `@tailrec`, `final def`,
  `override` or `this` use in any of the three files. Moving a def into a non-final trait therefore cannot trip a
  `@tailrec`-on-overridable error or an overload or default-argument conflict.

**Mechanism soundness**
- Self-type on an object's singleton type (`trait X { self: ContentSourceSupport.type => }` mixed into that object) has
  no precedent in the repo (5a/5b only self-type classes). I compiled a probe with scalac 2.13.15 (the repo's
  `scalaVersion`) in `/home/matt/Development/helio/.concertino/scratch/HEL-1985/skeptic-design-probe/Probe.scala`. It
  covers `trait T { self: O.type => def viaT() = helper() + base }; object O extends T { private[probe] val ...;
  private[probe] def ... }` and `trait C2Ops { self: C2 => def run() = Future(1).map(_ + 1) }; final class C2(implicit
  private[probe] val ec: ExecutionContext) extends C2Ops`. It compiled cleanly (exit 0; `O$.class`, `T.class`,
  `C2Ops.class` emitted). This confirms two things: the object self-type is legal, and an implicit val reached only
  through the self-type is found by implicit search in the trait body. Both D1 and D2 depend on that.
- A public class mixing `private[pkg] trait`s, with public trait methods called from outside the package, has an
  existing precedent: `PipelineRepository extends PipelineLookupOps with PipelineWriteOps with PipelineLastRunOps`.
- Logger identity: `DataSourceDeleteAutoConnectorSpec.scala:121` attaches an appender to
  `LoggerFactory.getLogger(classOf[DataSourceService])`, so a logger-name drift would also be caught by D5.5. D1 keeps
  every `log` val in its original body, which is correct.
- Init order: D1 keeps every val, lazy val and `sys.env` read in the original body, and traits hold only defs (an empty
  `$init$`). That is sound for both the classes and the object.

**Path-bound guards (D4a)**
- `git grep` of the three file paths across `scripts .github backend/src/test frontend e2e package.json backend/build.sbt
  backend/project` gives three hits:
  - `RestSourceConstructionSiteSpec.scala:117` (pins the one non-excluded `RestSource(` site to `SourceService.scala`).
    D4/D4a/C8 already pin `createRestWithConfig`.
  - A stale test comment (`SourceServiceBareUrlQueryParamsSpec.scala:33`).
  - `frontend/.../datasetRowsThunks.ts:33,48` comments. D6 already leaves these untouched.
- Every `backend/src/main`-scanning guard was checked for sensitivity to these files: `CuratedDecodeGuardSpec`
  (scans for `deserializationError`/`curatedDecodeError`, with 0 occurrences in the three files),
  `SqlEgressSocketFactoriesSpec` (with 0 occurrences of `PgEgressSocketFactory`/`MysqlEgressSocketFactory`/
  `EgressConnectGuard`), `CredentialSurfaceEnumerationSpec` (other packages), `check-node-root-encoding.mjs`
  (persistence files only) and `check-schema-drift/paths.mjs` (proposals). None of them is affected by this split.
- `docs/live-draft-preview.md:51,55,57` cites `DataSourceService.scala:74,1427`, `SourceService.scala:423,461` and
  `DataSourceService.scala:1349-1358`, exactly as D6 says. `backend/src/main/.../services/sources/README.md` lists
  `ContentSourceSupport`/`DataSourceService`/`SourceService` in "Holds:" by type name, not file. It stays correct, and it
  is already non-exhaustive.

**Scope and AC coverage**
- AC1 (≤400) is covered by D4 and tasks 3.4.
- AC2 (structure only: EC, logger, init order, messages, signatures) is covered by D1, D2 and D5.1-D5.3.
- AC3 (no call-site change) is covered by D1/D3 (mixins, unchanged FQNs) and D5.5 (empty test diff).
- AC4 (sbt testFull shards before/after, scala quality, schema drift, e2e smoke) is covered by D5.5/D5.6 and tasks
  1.4/3.3/3.5/3.6.
- AC5 (defects become follow-ups) is covered by the Non-goals and C1.
- AC6 (closing keywords, HEL-1949 conditional) is covered by D7, tasks 4.2 and C7.
- There is no scope drift, and the out-of-scope 5c/HEL-1963 files and the 5b stale pointers are excluded.

**Tooling claims**
- `backend/build.sbt` has no `scalacOptions`, no `-Wunused`, and no fatal-warnings flag (`grep -nE
  'scalacOptions|unused|fatal|Werror' backend/build.sbt` matches only an unrelated comment at line 91).
- `scripts/check-scala-quality.mjs` enforces inline-FQN and file-size rules only. It has no unused-import detection
  (grep `unused|import` gives only FQN-rule hits).
- The 5a precedent `evidence/bytecode-refs-script.txt` compares at group level (class + companion + all its traits), not
  per method. It also `continue`s past every ref whose owner normalises to `SELF`, which drops field and accessor refs
  to `ec`, `system`, `log` and the constructor-parameter fields.

### Verdict: REFUTE

Overall the design is sound and close. The mechanism is verified by compile probe, and the factual claims match the
code. Two cheap textual corrections to the proof and tooling plan are needed before an executor can follow it without
guessing.

### Change Requests

1. **D5.3 contradicts itself on granularity and overstates what the precedent script proves** (design.md D5.3; tasks
   C5/3.2).
   - D5.3 asks for the external-reference multiset "per moved method", to be produced by "5a's
     `bytecode-refs-script`". That script compares per group, and per method is not what it does. Moved lambdas also
     land as synthetic methods in a different class file, so per-method attribution needs its own mapping. An executor
     can read this two ways, and the evaluator can then flag whichever reading was chosen.
   - Separately, the sentence "so no implicit, overload or ExecutionContext resolution changed" is not what that script
     shows: it discards every `SELF` ref, which includes the `ec`/`system`/`log` field and accessor refs.

   Required revision:
   - (a) State the granularity explicitly, either per group as in 5a or per method with a stated lambda-attribution
     rule.
   - (b) Either keep SELF member refs under a normalisation that maps base `getfield Owner.x` and after
     `invokevirtual/invokeinterface Owner.x()` to the same key, with owners normalised, so that which self members
     (`ec`, `system`, `log`, constructor fields) each group reads is compared. Or reword the claim to say that
     ExecutionContext and logger identity are proven by D1/D2 together with D5.1's no-new-`implicit` rule and D5.2's
     per-member counts, and that D5.3 shows only that external refs are unchanged.
   - (c) Add one D5.4 mutation that targets whatever D5.3 claims, for example a moved method's `Future(...)` reading a
     different `ExecutionContext` such as `system.executionContext`, and show it go red.

2. **D1 cites unused-import tooling that does not exist in this build** (design.md D1 "Imports" rule: "Unused imports
   are pruned from originals and new files (Scala quality check / `-Wunused`)").
   - Neither mechanism exists: `backend/build.sbt` sets no `scalacOptions`, and `check-scala-quality.mjs` has no
     unused-import check.
   - As written, the executor has no defined way to decide what is unused, so pruning becomes judgment.

   Required revision: name the actual method. Either:
   - a one-off, uncommitted compile with `-Wunused:imports` (for example `set ThisBuild / scalacOptions +=
     "-Wunused:imports"` on the sbt command line), with its output committed as evidence; or
   - a textual rule (prune a named, non-implicit selector only when its simple name has zero occurrences in the file's
     non-import text, and never prune wildcards); or
   - make pruning optional, since unused imports produce no warning or failure here.

   Keep the existing rule that wildcard and implicit-bearing imports are never pruned from a file whose moved text
   could use them.

### Non-blocking notes

- D1 "Traits contain only `def`s (and nested types if needed)": none of the three bodies contains a nested type.
  Moving one into a trait would also change its binary name (`DataSourceService$X` to `...Ops$X`), so the clause is
  best removed or turned into "no nested types move".
- D5.5 could name `DataSourceDeleteAutoConnectorSpec` as the existing test that pins the `DataSourceService` logger
  name (line 121). It is direct evidence for the logger-identity AC.
- D5.6 leaves the e2e smoke as "a small set of existing ... specs, named in evidence". Naming them now (for example the
  data-source CRUD, dataset rows and text/URL content-source specs) would remove a choice point. The 5a precedent left
  it open too, so this is non-blocking.
- After the split, `services/sources/README.md` "Holds:" could gain `EgressCheck` and the row-result types if they
  move to their own files. The list is already non-exhaustive, so this is optional.
- My scalac probe lives in `/home/matt/Development/helio/.concertino/scratch/HEL-1985/skeptic-design-probe/` and can be
  deleted by the orchestrator. It contains only `Probe.scala` and its class files.

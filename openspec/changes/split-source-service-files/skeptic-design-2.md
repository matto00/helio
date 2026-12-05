## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `1c0faea99256b358fc9abff0b34faad441dd9b58` (origin/main is the same commit; `git log
1c0faea99..origin/main -- backend/src/main/scala/com/helio/services/sources/` is empty, so the base has not moved). The
change dir is the only untracked content. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio
branch=task/split-source-service-files/HEL-1985`.

### What I verified (with evidence)

**Round-1 Change Request 1 (D5.3 granularity, SELF refs, EC mutation): addressed**
- (a) Granularity: D5.3(b) now says "compared PER GROUP (granularity stated explicitly)". It defines a group as the
  original class/object plus its companion and every trait split from it, synthetic lambda methods included. There is
  no longer a per-method reading.
- (b) SELF refs are now KEPT, under the normalisation I asked for: base `getfield SELF.x` and after
  `invokevirtual/invokeinterface SELF.x()` map to `SELF.x`. Only forwarder and `$init$` plumbing is dropped. The claim
  is scoped correctly: "at group level", with per-member EC/logger attribution credited to D1/D2, D5.1 and D5.2.
- (c) D5.4 adds a mutation that makes a moved method's `Future(...)`/`map` run on `system.executionContext`, and it
  must go red in D5.3(b). That mutation removes a `SELF.ec` read and adds `SELF.system` plus
  `ActorSystem.executionContext()` refs, so the stated check really would catch it.

**Round-1 Change Request 2 (D1 unused-import tooling): addressed**
- D1 now states that the build has no `scalacOptions`/`-Wunused` and `check-scala-quality.mjs` has no unused-import
  check. It replaces the tooling claim with a mechanical textual rule:
  - prune a named, non-implicit selector only when its simple name has zero whole-word occurrences in the file's
    non-import text;
  - never prune wildcards or implicit-bearing names.
- The rule applies to new files (starting from the original's import lines) and to the original after the move.
  D5.4 also includes a pruned-implicit-import mutation.

**Round-1 non-blocking notes: also taken up**
- D1 now says "no nested type moves". D5.3(c) names `DataSourceDeleteAutoConnectorSpec` as the logger-name pin. D5.6
  names four e2e specs.

**Fresh review against the code**
- All three loggers are `private val log` (`ContentSourceSupport.scala:38`, `SourceService.scala:60`,
  `DataSourceService.scala:74`). D1 keeps each in its original body, and D2 widens it to `private[sources]` only if a
  trait reads it. Logger name and count are unchanged, and D5.3(c) checks the count.
- There are no anonymous or inner classes in the three files (grep `new X {` returns 0 hits). So scalac's
  `pkg$Owner$$member` name expansion for private members accessed from inner classes cannot occur, and the D5.3
  name-based normalisation is not undermined by widening.
- No test reflects on or mocks these classes. `getDeclaredMethod/Field` and `mock[DataSourceService|SourceService]`
  over `backend/src/test` give no hits for the three types, so the extra public accessors and trait interfaces from
  D2/D1 cannot break a test by reflection.
- `services/sources/README.md` "Holds:" lists type names and is not enforced by any script (`git grep -l
  'README|Holds' -- scripts` hits only unrelated agent/MCP/openspec checks). New files cannot trip a README guard.
- Round-1 facts (line counts 1531/505/438, constructor shapes, val positions, no member-level imports, no overloads,
  no `@tailrec`/`override`/`final def`, and a scalac 2.13.15 compile probe of an object self-type plus implicit-via-
  self-type) still hold at this unchanged base. The design text that relies on them is unchanged except for the
  revisions above.
- AC coverage is unchanged from round 1 and complete:
  - AC1: D4 and task 3.4.
  - AC2: D1/D2/D5.1-5.3.
  - AC3: D1/D3/D5.5.
  - AC4: D5.5/D5.6 and tasks 1.4/3.3/3.5/3.6.
  - AC5: Non-goals and C1.
  - AC6: D7, task 4.2 and C7.
- There is no placeholder or TBD, and nothing contradicts across proposal, design and tasks.

### Verdict: CONFIRM

### Non-blocking notes
- D5.3(b) spells out the getfield-to-accessor normalisation for fields only. Widening a `private def` to
  `private[sources]`, and calling a class-kept def from a trait, can change the invoke opcode
  (`invokespecial`/`invokevirtual`/`invokeinterface`) for the same `SELF.name`. The checker's SELF key should therefore
  ignore the opcode for method refs too, as it already does for fields. Otherwise the green post-split run will show
  spurious diffs that the executor then has to explain.
- D1's textual pruning rule leaves the executor to judge whether a named import is "implicit-bearing". In practice,
  keeping every named import whose target is an implicit def/val/object is the safe default, and D5.3 plus a compile
  failure back it up. Recording each pruned selector in `modifier-changes.txt` (or a sibling file) would make that
  judgment reviewable at the final gate.
- The round-1 probe directory `/home/matt/Development/helio/.concertino/scratch/HEL-1985/skeptic-design-probe/` can
  still be removed by the orchestrator.

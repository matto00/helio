## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `acdc0c3188f67aa367beb06ac86ba5fecbd35568`. This cycle's diff is `6d1aa6be6..acdc0c318`, one commit: "Narrow the parse hooks, fix a doc link, assert refused requests read no list".

My cycle-1 review of `4f50199c2...6d1aa6be6` still covers everything else (evaluation-1.md). Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2238/evidence/.concertino/scratch/HEL-2238/eval2/` (called `EV2/` below).

### Phase 1: Spec Review — PASS

**The diff changes nothing beyond the four items and two doc additions.** It touches six files:
- `DataSourceRepository.scala`:
  - the scaladoc link now points to `DataSourceStoredSchemaOps.readStoredSchemaProjectedOwned`, which exists;
  - `SchemaParseCounters` is now `private[helio]`.
- `StoredRootClaimSpec.scala`: the busy and too-wide examples now take a `listReads` snapshot (full parses, projected reads) and assert it is unchanged after the request. The two hooks are installed in `beforeAll` and reset in `afterAll`.
- `StoredRootHoldAndWaitSpec.scala`: the empty `try … finally ()` is removed. The awaited expression is the same.
- `files-modified.md` gains a "For the PR body" section with two items:
  - the `-n` commits and the hook steps run by hand;
  - DataSourceRoutesRowsAppendSpec fails on main in its package group.

  This matches what I verified in cycle 1. That run was on 4f50199c2; the executor's own evidence is from 44937da21. Both show the failure on main.
- `red-evidence/t34-mutation-drop-claim-strengthened-claimspec.txt`: new.
- `evaluation-1.md`: committed byte-identical to my persisted copy (`cmp` passed).

No production behaviour changed. The scope narrowing changes visibility only.

C1–C4 are unaffected: no product path changed, so the cycle-1 heap figures stand.

### Phase 2: Code Review — PASS

**Compile.** `Test/compile` at HEAD succeeds (`nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, `SBT_OPTS=-J-Xmx3g`). That compile is the proof that the `private[helio]` narrowing breaks no spec anywhere in the tree. Every user of `SchemaParseCounters` (`git grep`) is in a `com.helio.*` package: `infrastructure.persistence.sources` (main), `api.routes.pipelines` and `api.routes.firstrun` (tests).

**Fresh runs, lane DATABASE_URL exported:**
- **All of `com.helio.api.routes.pipelines`** (both cycle-1 halves): 778 + 483 = 1,261 succeeded, 0 failed. This covers both changed specs' homes and the other two spec users of `SchemaParseCounters`.
- **Run alongside it:** `FirstRunStoredRootReadsSpec`, `StoredRootHoldAndWaitSpec`, and all 15 `infrastructure.persistence.sources` suites (the package of the changed main file), included in the second count. Logs: `EV2/shard-A00.txt`, `EV2/shard-A01-plus.txt` (615 succeeded, 0 failed, 3 env-gated canceled). StoredRootClaimSpec passes 21 of 21, and HoldAndWait passes.

**t34 is real raw runner output**, not retyped:
- it starts with the sbt banner and the worktree's project path;
- it shows "compiling 1 Scala source" for the mutated file;
- it carries 260 interleaved WARN/INFO log lines with timestamps and ScalaTest's "Run completed" line;
- it reports 7 succeeded, 14 failed.

**The new assertion has to be able to fail.** In t34 (drop the claim), the busy examples fail on the status line (`200 OK was not equal to 503`) before they reach the new assertion. So t34 alone does not show the new `listReads` assertion can fail. I ran my own mutation in a throwaway detached worktree at HEAD (removed afterwards): on busy, read the lists and then refuse (`StoredRootSchemas.scala:63`). All 7 busy examples go red exactly on the new assertion, for example `(0, 1) was not equal to (0, 0) (StoredRootClaimSpec.scala:108)` (`EV2/mut-read-then-refuse.txt`). The assertion can catch a refusal that reads a list.

**Other checks:**
- `check:scala-quality` clean; `check:openspec` clean; prettier clean on the change's md files.
- File length: `StoredRootClaimSpec.scala` is 137 lines; `DataSourceRepository.scala` stays at 355.

**Skipped hook (CON-185).** acdc0c318 was committed with `-n`, and its message says so and why, naming the steps run by hand. My fresh run covers the content.

Issues: none.

### Phase 3: UI Review — N/A

No changed file matches a UI trigger.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- The too-wide examples' new `listReads` check is not tied to any mutation yet. A mutation that moves the too-wide check after `readAll` would pin it. This is optional: the too-wide branch returns before any hold is created (`StoredRootSchemas.scala:58`), so the code guarantees it by structure.

## Evaluation Report — Cycle 4 (evaluation-4.md)

This is a narrow re-review of HEAD `d1e24fe7964ddf35991c458053b8440cfe97a53b` (PR #1569). My last PASS was for ce44e15e3. Since then the branch was squashed (3668e35fb), archived (26034dceb, 7b4967c95), given a probe record (e7e316de6), merged with origin/main 3d483a317 (23f54fd0c), and fixed (d1e24fe79).

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2238/evidence/.concertino/scratch/HEL-2238/eval4/` (called `EV4/` below). Every run used `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g` and `SBT_OPTS=-J-Xmx3g`. Runs that compared commits used a throwaway detached worktree, now removed.

### Phase 1: Spec Review — PASS

**The squash, merge and archive change no reviewed code.**
- The backend patch-id of `4f50199c2..ce44e15e3` (what I passed in cycle 3) equals that of `3d483a317..23f54fd0c`: `c61ad8be…` both. So after the merge, the branch's backend change is byte-for-byte the change I reviewed.
- `git diff ce44e15e3 3668e35fb -- backend` is empty.
- The archive moved the change under `openspec/changes/archive/2026-12-23-charge-create-root-schema-reads/` and merged the ADDED requirement into `openspec/specs/source-read-limits/spec.md:876`. It removed `files-modified.md`, and there is none in the archive dir.
- `evaluation-1..3.md` there are byte-identical to my persisted copies.
- `check:openspec` and `check:scala-quality` are clean.

**The fix diff is exactly what was claimed.** `23f54fd0c..d1e24fe79` touches three files:
- `FeatureFlagSheetsRoutesSpec.scala`: one line, `responseAs[String]` inside the `POST /api/sources` `check` at :179.
- `SchemaUnitSqlRefreshSpec.scala`: `before = shared.inUse` is captured, the fill size is computed from it, and the `finally` asserts `inUse shouldBe before` instead of 0.
- `red-evidence/t52-…txt`: the probe record.

There are no main-code changes, and C1–C4 are unaffected.

### Phase 2: Code Review — PASS

**Root cause, reproduced.** Every run below uses one `testOnly FeatureFlagSheetsRoutesSpec SchemaUnitSqlRefreshSpec`.

| Tree | Concurrency | Result | Evidence |
| --- | --- | --- | --- |
| 23f54fd0c (pre-fix) | default 1 | red, 15/1: `1677576 was not equal to 0 (SchemaUnitSqlRefreshSpec.scala:66)` | `EV4/pair-pre-fix.txt` |
| 23f54fd0c (pre-fix) | `HEL924_TEST_GROUP_CONCURRENCY=2` | red, same message | `EV4/pair-pre-fix-c2.txt` |
| origin/main 3d483a317 | default 1 | red, same message | `EV4/pair-main.txt` |
| d1e24fe79 (HEAD) | 1 | green, 16/0 | `EV4/pair-head-c1.txt` |
| d1e24fe79 (HEAD) | 2 | green, 16/0 | `EV4/pair-head-c2.txt` |
| HEAD, drain kept, `before` change reverted | default 1 | green | `EV4/pair-head-drain-only.txt` |
| HEAD, drain removed, `before` kept | default 1 | green | `EV4/pair-head-undrained.txt` |

- **The failure exists on main and is not caused by this change.** It reproduces on origin/main 3d483a317 with main's own code. Local grouping (`floorMod(name.hashCode, 8)`) puts both specs in group 4, so they share a JVM and `SourceRowsPool.shared`. This PR's new suites change CI's LPT shard packing, which plausibly first brought the pair together there. This is an inference; I did not re-run the CI shard.
- **The drain alone fixes it.** With only the drain, the pair is green. That confirms the root cause: the undrained chunked source-create response kept that request's `SchemaUnit` open, holding `SchemaClaimBytes` = 1,677,576 on the shared pool.

**Can the captured `before` mask a real leak by this change's own code?** No.
- `SchemaUnitSqlRefreshSpec` exercises a SQL refresh, not the create, apply or patch-set path this change touched.
- It captures `before` ahead of its own fill. Any bytes its own refresh leaked would leave `inUse` above `before` and still fail.
- Only bytes another suite already held at the moment of capture are excluded. That is a neighbour's state, not this test's.
- This change's own specs still assert their own pools return to zero:
  - `StoredRootClaimSpec`: `eventually(pool.inUse shouldBe 0L)` on its private `RecordingRowsPool`, in every busy, granted and too-wide example.
  - `StoredRootHoldAndWaitSpec`: `pool.inUse shouldBe 0L` on its private pool.
- In cycle 1 the drop-release mutation turned those red (20 red).
- With the drain removed, the relaxed assertion turns the pair green. So the drain, not the relaxation, is the fix for this neighbour. The relaxation only stops a third suite's open unit from failing this one.

**The drained example still asserts what it meant to.** "create it for the tier the flag is on for, then refuse a source create on it for an owner whose flag is off" keeps all of its checks:
- the `FEATURE_OFF` refusal on `offRoutes`;
- the unchanged `data_sources` count;
- `status should not be StatusCodes.Forbidden` on `ownerOnlyRoutes`.

The added line only reads the body inside `check`, which completes the chunked response; it asserts nothing new and removes nothing. No other `POST /api/sources` in the file is undrained. The other `Post`s there go to `/api/connectors` and `/api/google-sheets/oauth/*`, and their bodies are already read or are not source creates.

**Re-run at HEAD with `HEL924_TEST_GROUP_CONCURRENCY=2`: 174 succeeded, 0 failed, 1 canceled by an env gate** (`EV4/targets-head-c2.txt`). The 34 suites were:
- all `com.helio.api.routes.googlesheets` suites;
- all 15 `SchemaUnit*Spec` suites, in `api.routes.pipelines` and elsewhere;
- the 4 `StoredRoot*Spec` suites, `StoredSchemaProjectedReadSpec` and `FirstRunStoredRootReadsSpec`.

**Skipped hooks (CON-185).** Every new non-merge commit discloses its skipped hook and why (the eslint failure in the rendered CON-313 scripts): the squash 3668e35fb (`HUSKY=0`), and 26034dceb, 7b4967c95, e7e316de6 and d1e24fe79 (`-n`). My fresh runs cover the content.

Issues: none blocking.

### Phase 3: UI Review — N/A

No changed file matches a UI trigger.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- **`t52-…undrained-chunked-response.txt` is a condensed record.** It holds excerpted `PROBE-DBG` lines and summary lines from three runs, not each runner's whole output. The owner's red-evidence rule (2026-12-14) asks for raw runner output. My raw runs above (`EV4/pair-*.txt`) cover the same claims; the PR body can cite those, or label t52 as a probe summary.
- **`SchemaUnitSqlRefreshSpec` still has a narrower flake surface.** `inUse shouldBe before` can fail if another suite's claim, held when `before` was captured, is released during the test. One example is another unit closing at MaxOpen. The drain removes the known source. If this recurs, `inUse should be <= before` would tolerate a neighbour's release while still catching this test's own leak in the common case.

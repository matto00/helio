## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `ce44e15e3b74b7120178195656b628df4d6b7e38`. The cycle diff is `acdc0c318..ce44e15e3`: commit a67b6c205 (red) and commit ce44e15e3 (fix). Cycles 1 and 2 (evaluation-1.md, evaluation-2.md) still cover everything earlier. Evidence for this cycle is under
`/home/matt/Development/helio/.concertino/runs/HEL-2238/evidence/.concertino/scratch/HEL-2238/eval3/` (called `EV3/` below).

### Phase 1: Spec Review — PASS

**Nothing else changed.** The cycle diff touches only these files:
- **`DataSourceStoredSchemaOps.scala`.** This is the only main-code change. It is the precount's `nameChars` expression plus its scaladoc. `git diff a67b6c205..ce44e15e3 -- backend` shows only this file.
- **Tests.** `StoredSchemaProjectedReadSpec` gains one astral example. `StoredRootAstralNameSpec` is new.
- **Evidence.** `red-evidence/t41-*` and `red-evidence/t42-*` are new.
- **Docs.**
  - `skeptic-final-1.md`.
  - `evaluation-2.md`, byte-identical to my persisted copy.
  - `files-modified.md`, with the CR1 section and the reworded C4 provenance.
  - `measurements.md` and `tasks.md`, with the reworded C4 provenance.

No HEL-2215 limit changed, and no product path other than the precount changed. So C1, C3 and the cycle-1 heap figures still hold.

**Skeptic CR1 is answered.** Both sides of the precount/read comparison now count UTF-16 units. That is also the unit `heldBytes` sizes memory in, so the estimate stays aligned with what the JVM holds.

**C4 wording.** f127f1 is now described as "the driver's self-approved overnight ruling, owner asleep, recorded as self-approved / agent-default; not an owner decision", in `tasks.md` C4, `measurements.md` and `files-modified.md`'s PR-body lines. The synthetic-row statement is unchanged.

The skeptic asked that the wording follow the log. `events.jsonl:22` records `role=orchestrator`, `resolution_channel=self-approved`, `answer_source=agent-default`. `workflow-state.md` records `"by":"driver (self-approved overnight)"`. The new text matches the log's channel and source, and it no longer suggests an owner decision. The "driver" attribution rests on `workflow-state.md`, not on the event's `role` field. That is noted below as non-blocking.

### Phase 2: Code Review — PASS

**The SQL expression equals Java's UTF-16 length.**
- The new expression is `2 * length(name) - length(regexp_replace(name, '[\U00010000-\U0010FFFF]', '', 'g'))`. That is code points plus one for each code point above U+FFFF, which is exactly Java's `String.length`.
- I ran it on a UTF8 server (PostgreSQL 18.6) over 12 names (`EV3/utf16-sql.txt`). The names are:
  - empty, ASCII, precomposed Latin-1, CJK, U+FFFF;
  - combining `e`+U+0301;
  - U+10000, U+10FFFF, `score 😀`;
  - a ZWJ family emoji, a flag pair, and a mixed BMP/astral string.
- A plain `java Utf16.java` printed `String.length` for the same 12 strings (`EV3/java-utf16.txt`). `diff` of the two outputs is empty, so every row matches.
- The combining sequence stays 2 on both sides: it is two BMP code points. Each astral code point counts 2 on both sides.

**The estimate cannot undercount.**
- `nameChars` is now exactly the Java `String.length` of every name, and the read compares the same quantity (`name.length`). An unchanged list can no longer be reported as grown, and the read cannot hold more characters than were claimed for.
- The per-character cost in `heldBytes` (`8 * chars`) is applied to the exact UTF-16 count. The executor's expression change cannot reduce the count for any input: the stripped length is at most `length`, so the result is always at least `length`.
- jsonb rejects lone surrogates and NUL, so no stored name falls outside the regex's model.
- The spec's embedded Postgres also counted 13 for `score 😀plain`; that is the assertion at `StoredSchemaProjectedReadSpec.scala:58`, green at HEAD.

**The red file is real and red at acdc0c318.**
- `t41-astral-red-at-head.txt` and `t42-mutation-revert-astral-fix.txt` are raw sbt output: banner, worktree path, about 526 timestamped log lines, ScalaTest "Run completed".
- Each shows two failures: `12 was not equal to 13 (StoredSchemaProjectedReadSpec.scala:58)`, and `503 Service Unavailable was not equal to 201 Created` with the busy message.
- I reproduced this myself in a throwaway detached worktree at a67b6c205. That commit is acdc0c318's main code plus the two new specs, which is also exactly HEAD with the fix reverted. The result was the same two failures with the same messages, 6 passed and 2 failed (`EV3/red-at-a67b6c205.txt`). That one run confirms both the red at the old HEAD and the revert mutation (t42).

**The regression is real, and the route spec pins the behaviour of main.**
- I ran `StoredRootAstralNameSpec` on origin/main 4f50199c2, with only the spec and its base class's seed helper checked out onto main. It passes: 201 (`EV3/astral-on-main.txt`).
- So main answers 201, the old HEAD answered 503, and HEAD answers 201.
- The throwaway worktree has been removed (`git worktree list` shows no stragglers).

**Fresh runs at HEAD** (`nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, `SBT_OPTS=-J-Xmx3g`, lane DATABASE_URL exported):
- **All 137 `com.helio.api.routes.pipelines` suites.** They cover the create, apply-proposal and validate routes and both touched specs. Result: 779 + 484 = 1,263 succeeded, 0 failed, 3 canceled by env gates (`EV3/shard-P00.txt`, `EV3/shard-P01.txt`). The astral examples pass in both specs.
- **A third shard, 423 succeeded, 0 failed** (`EV3/shard-X.txt`). It holds:
  - all of `com.helio.api.routes.patchsets`, `api.routes.proposals` and `api.routes.firstrun`;
  - all 15 `infrastructure.persistence.sources` suites;
  - `StoredRootHoldAndWaitSpec`.

**Checks.**
- `check:scala-quality`, `check:openspec` and prettier are clean.
- File lengths: `DataSourceStoredSchemaOps.scala` is 115 lines, `StoredSchemaProjectedReadSpec.scala` 94 and `StoredRootAstralNameSpec.scala` 38.

**Hook resets.** `StoredRootReadCountsSpec`, `StoredRootClaimSpec` and `FirstRunStoredRootReadsSpec` each reset the hooks they set in `afterAll`, before `super.afterAll()`. These resets were already there at acdc0c318; this cycle only documents them.

**Skipped hooks (CON-185).** Both new commits were made with `-n` and say so and why in their messages. My fresh runs cover the content.

Issues: none.

### Phase 3: UI Review — N/A

No changed file matches a UI trigger.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- **PR body, f127f1.** Cite the event as the log records it: "escalation.answered by role=orchestrator, resolution_channel=self-approved, answer_source=agent-default, 25 s after it was raised". The driver attribution comes from `workflow-state.md` (`"by":"driver (self-approved overnight)"`), not from the event. Name that source, or cite a driver confirmation if there is one.
- **Leftover from skeptic-final-1.** `StepReferenceChecks:98` is an ownership-only full parse of a join's secondary source, and it could take `findByIdOwnedWithoutSchema`. It is already in the `files-modified.md` leftover list. It is a candidate follow-up, not filed.

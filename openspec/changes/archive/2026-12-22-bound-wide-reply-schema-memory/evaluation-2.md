## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `9a40589b9ae8a11ebe0631319a638dc485617a99`. The live base from `resolve-review-base.sh <worktree> main origin` (exit 0) is `37ae812dc7c066be93fc1502b2c7308bc816a81d`, and the branch now contains `origin/main`.

The cycle-2 delta since evaluation-1 (`a73c09df6`) has three commits:
- the red, `12cffe8d8`;
- the fix, `24e3f52da`;
- the merge of `origin/main`, `9a40589b9`.

There is still no file under `frontend/`, `schemas/` or `e2e/` in the diff against the base.

### Gates (my own runs, at HEAD 9a40589b9, after the merge)

- **Hook checks.** Run with TMPDIR in the scratchpad, all exit 0:
  - `check:repo-integrity`
  - `check:schemas`
  - `check:spec-structure`
  - `check:openspec` and `check:openspec:selftest`
  - `check:scala-quality` (clean, soft warnings only)
  - `check:test-temp-dir-hygiene`
  - `check:no-credential-leak`

  Prettier `--check` passes on every md file changed since evaluation-1. The only pattern error was a `notes/` file that main deleted (HEL-2231).
- **Backend suite.** The merge compiles. I ran 9 non-overlapping shards, each with `timeout 580 nice -n 19 sbt -J-Xmx3g "testOnly ..."`, `HELIO_TEST_JVM_XMX=2g` and `SBT_OPTS=-J-Xmx3g` on the lane DB `helio_hel2215`. Every shard exited 0, and the hel1468 guard reported `failed=0 aborted=0` for each. There were no flakes and no reruns.

  | Shard | Scope | Tests |
  | -- | -- | -- |
  | A | domain | 5,024 |
  | B | infrastructure, services agents..insights | 2,430 |
  | C | services.pipelines | 988 |
  | D | the other services packages | 1,879 |
  | E | api.routes.pipelines | 1,197 |
  | F | routes proposals, assistant and patchsets, plus the routes-root specs | 410 |
  | G | routes sources, dashboards and panels | 906 |
  | H | the other 14 route packages | 503 |
  | I | api root, http, protocols, eval, logging, spark, testkit, testsupport | 1,090 |
  | **Total** | | **14,427, 0 failed** |

  - Shards ran 166-391 s each.
  - The canceled tests are the env-gated harnesses.
  - The new specs ran green: `SipHash24Spec` (the Guava cross-check RAN, not canceled), `JsonValueScanAdversarialSpec`, `SchemaUnitsLateOpenSpec`, `SchemaUnitSqlRefreshSpec`, `SchemaHoldCreateSpec`, and the assistant combined run-claim cases.
  - Raw output: `.concertino/scratch/HEL-2215/eval2-shard-{A..I}.txt` in the main checkout.
- **File lengths.** No file this PR creates or grows is over 400 lines. `AssistantToolExecutor` is now 394.

### Phase 1: Spec Review — PASS

Evaluation-1 change requests, each checked against the tree:

1. **CR1: the up-front wait counts from the request's start.** RESOLVED.
   - What changed:
     - New `RequestWindow(startNanos, timeout)` (`SchemaUnit.scala`). The unit computes `elapsed` from `window.startNanos`.
     - `SchemaUnits.open`, `scoped` and `scopedIn` take the window.
     - `RefinementService.refine` captures `RequestWindow.starting(requestTimeout)` at entry and threads it through `runAttempt`, `parseAndValidate` and `runRepair` to the late preview unit.
     - `AssistantToolExecutor` captures one window per converse request against `SchemaUnit.ConverseRequestTimeout` (270 s). `AssistantConversationRoutes.DefaultConverseRequestTimeout` now reads that same constant.
   - Spec: `SchemaUnitsLateOpenSpec`.
     - Within 15 s of a 20 s request it refuses in 3-5.5 s.
     - At 19.5 s it refuses at once.
     - On a converse call 60 s into its 270 s timeout it still waits.
   - Red: `red-evidence/d9r3-cr1-lateopen-mutation-window-ignored.txt`, 3 failed (10,004 ms).
   - **Admitted gap, judged non-blocking.** The red is a mutation, not compile-red-first, and there is no RefinementService-level spec.
     - I read every hop of the RefinementService wiring, and the window reaches the preview unit.
     - But `scoped`/`open` default `window = RequestWindow.starting()`, so a future call site that forgets the window compiles and silently regresses. That one is a suggestion below.
2. **CR2: the missing task 3.5 specs.** RESOLVED. Each has a recorded mutation red:
   - (a) assistant COMBINED apply run-claim: `SchemaUnitAssistantRunClaimSpec:74-108`, `d9r3-cr2a-*`, 2 refusal cases red.
   - (b) SQL refresh takes no schema claim, and waits for its own read claim: `SchemaUnitSqlRefreshSpec`, `d9r3-cr2b-*`.
   - (c) a slow client on create keeps the saved source, is dropped at the deadline, and the pool comes back full: `SchemaHoldCreateSpec`, `d9r3-cr2c-*`.
3. **CR3: one final PR-notes block, and SKILL.md.** RESOLVED.
   - `files-modified.md` now ends in one "PR NOTES (FINAL ...)" block with the final formula. The round-1 and stage-6 note blocks are removed, and the round-2 entry is marked superseded.
   - SKILL.md's "Bounded schema reads" line now states `240 B x max(keys of the widest single object, distinct keys summed over all nesting depths)`. Its streamed shapes are "infer, refresh, create, config edit and the two apply bodies", with no source list.
4. **CR4 / task 5.5: the double parse stated plainly.** RESOLVED. The FINAL block says:
   - `PipelineCreateWrites.scala:104` and `:174` at HEAD (`:103/:171` at base), both `findByIdOwned`, parse each root schema twice, uncharged.
   - "A real Sleeper-sized apply can therefore still peak above the 352 MB pool through that path (about 389.8 MiB measured)".

   I confirmed `:104/:174` at HEAD after the merge. Task 5.5 is ticked.
5. **CR5: the Sleeper-sized apply scenario.** RESOLVED.
   - `specs/source-read-limits/spec.md`, the "A Sleeper-sized apply" scenario, now says the unit admits the dry run, create and save, and that the run is refused 422 by the unchanged row limit, with nothing created.
   - Task 4.2 and the PR notes state that the Sleeper SHA rows compare two copies of that refusal.

MUST_CHECK_EXPLICITLY. Re-checked; the code paths are unchanged since evaluation-1 except where noted.
- **D3e: sibling converse units never wait.** PASS. The executor still shares one `SchemaSiblings`, and now also one window. `SchemaUnitsConverseSiblingsSpec` is green.
- **Run-claim reds only on proposal, combined, and assistant pipeline and combined apply.** PASS. Assistant combined is now present.
- **Random per-response splice marker, once-check, token-shaped spec, nested combined array, both envelope arrays.** PASS. Unchanged and green.
- **Corrected D3a citations.** PASS. Unchanged.
- **An unparseable stored schema still fails a run.** PASS. Unchanged, `RunRootReadAndBaselineSpec` green.
- **The D8 unknown-type WARN restored without a parse.** PASS. Unchanged and green.
- **The PR notes state the `PipelineCreateWrites` uncharged double parse and its consequence.** PASS (CR4 above).

Ticket done-when holds:
- On the real path at 1,536 MiB the ticket's cases and the new nested-wide cases are refused or wait, with no out-of-memory (`red-evidence/d9r3-after-*`).
- One shared budget.
- No field name in any refusal.
- Ordinary bodies are byte-identical. The streaming code is unchanged since the 12/12 SHA proof.

### Phase 2: Code Review — PASS

**S1: attacker-computable collisions (`SipHash24.scala`, `JsonValueScan.scala`).**
- **Algorithm.** I checked it line by line against SipHash-2-4:
  - the four init constants (`somepseudorandomlygeneratedbytes`);
  - the SipRound rotations 13/32/16/21/17/32;
  - compression (`v3 ^= m`, 2 rounds, `v0 ^= m`);
  - the final block `(len & 0xff) << 56 | tail`;
  - `v2 ^= 0xff` and 4 rounds;
  - output `v0 ^ v1 ^ v2 ^ v3`.

  All match.
- **Vectors.** The 9 vectors in `SipHash24Spec` (lengths 0-8, key 00..0f) match the reference `vectors.h` as little-endian 64-bit words. I checked each of 0x726fdb47dd0e0e31 .. 0x93f5f5799a932462. The Guava `Hashing.sipHash24` cross-check over lengths 0-70 ran and passed in my shard A; Guava is on the test classpath, so it was not canceled.
- **64 bits are kept until the bit index.** `finish()` returns the full `Long`. The depth is mixed as `^ (s + 1) * 0x9e3779b97f4a7c15L` on all 64 bits, and only then masked to the set size.
- **Key handling.** `ProcessKey` is a `lazy val` of two `SecureRandom.nextLong()`. It is never logged or exposed. The explicit-key `scanWide` overload is `private[connectors]` and is used only by specs.
- **Crafted-collision red.** `JsonValueScanAdversarialSpec` builds 65,536 distinct keys sharing one FNV-1a hash (the spec checks this). Against the round-2 code the width was 1 of 65,536 (`d9r3-s1s2-adversarial-spec-red.runner.txt`). Green now. "Counted right under any SipHash key" also passes.
- **Bit set sized to the body.** The set is the next power of two at or above the body size in bits, clamped to 2^16..2^23. A body of N bytes holds at most about N/4 keys, so the load stays at or under 0.25 and linear counting stays accurate. This also resolves my evaluation-1 suggestion: a small reply now allocates 8 KiB, not 1 MiB.
- **Remaining cost.** A SipHash update on every in-string byte (keys and values). That is linear and small next to the parse it gates.

**S2: one level priced while several are live.**
- **The liveness claim holds.** In `JsonFlattener.detectColumns`, `classify` builds its level's `entries` (`JLinkedHashMap` of `LevelEntry` with `ArrayBuffer`s) and recurses into `classify(presentRows, ...)` from INSIDE the loop over those entries. So every ancestor level's entries stay reachable while a descendant level is built.
- **The new width is a safe bound.** Distinct `(depth, key)` pairs summed over all depths is an upper bound of the levels on any one recursion path, because each path's level at depth d is a subset of the distinct keys at d. It can only over-state.
- **Depth slots.** Depths past 64 share a slot, but `classify` stops at `MaxDepth = 10`, so that merge never touches built levels.
- **Formula.** `82*values + 82*keys + 4.25*body + 240*max(widestObject, summed distinct)` (`SourceReadLimits.estimateParseBytes`, `WideCounts.width`).
- **Ordinary replies.** I compared `red-evidence/d9r3-estimates-before.txt` and `-after.txt` line by line.
  - S5a, S5b, S5d, S5e, S5g, S1, S2, R1-R4, flat and nested are unchanged to 0.1 MiB.
  - Sleeper 169.3 -> 169.4, X1 307.0 -> 306.9.
  - The only shapes that move are the nested-wide ones (nw: 137.2 -> 257.3 and 161.5 -> 309.8) and dj100000x9 387.9 -> 388.0, which was already refused.
  - Nothing ordinary crosses the 384 MiB budget. The claim "nothing ordinary newly refused" holds.
- **Fit.** `ParseEstimateFitSpec` holds 1.10x of the measured live set on the two new nw rows, and its widest-object-only mutation is red with 6 failures.
- **Admitted gap, judged acceptable.** S2's red is a measurement (0.76x and 0.82x of live) plus a spec, not an out-of-memory. On the real path the old estimate did not run out of memory either: before 3/16 and 1/16 completed, after 16/16 and 5/16, 0 out-of-memory each time. The estimate is fit to measured live sets (C2), and a measured under-pricing is the defect the owner's refit ruling targets. The heap high-water of 1,527-1,533 of 1,536 MiB is observed used heap including garbage, and the PR notes now say not to read it as slack.

**Other.**
- **Hook bypass.** Commits use `git commit -n` (CON-313, disclosed, with the hook steps run by hand). My own hook-check run is clean.
- **The `cat >>` heredoc into `measurements.md`.**
  - It is a process deviation from the brief's "Write/Edit only, no output redirected into the change dir".
  - The appended text is intact (its backticks were not executed, so the heredoc was quoted) and matches the raw evidence.
  - No content defect. Recorded here for the orchestrator.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**` or `openspec/specs/**` change. The trigger path `backend/src/main/scala/routes/ApiRoutes.scala` is not in the diff. Cycle 2 touched `AssistantConversationRoutes.scala` only to source its 270 s constant from `SchemaUnit.ConverseRequestTimeout`, with the same value. No wire shape changed.

### Overall: PASS

### Non-blocking Suggestions

- Make the `RequestWindow` parameter of `SchemaUnits.scoped`, `scopedIn` and `open` REQUIRED (no default). The compiler would then list every opener, so a late opener cannot silently count from its own creation. Also add a RefinementService-level case (a stubbed slow model call, then a preview on a full pool) that fails if `parseAndValidate` stops passing the window.
- `JsonValueScan.count` (the opt-in value cap at `RestRequestIssuer.scala:176`, and `ObjectFormatParser.scala:49`) still runs SipHash and allocates the bit set without using the width. A no-width pass would save the per-byte hashing on those paths.
- The run-claim specs still hold down `SourceRowsPool.shared` rather than an injected pool (see evaluation-1). This is fragile only if an earlier suite leaks a hold.
- `evaluation-1.md` is untracked in the worktree (its durable copy is persisted under `.concertino/runs/HEL-2215/evidence/`). Commit it with this report if the change dir is meant to carry both.

## Skeptic Report — final gate (round 1, skeptic-final-1.md)

I reviewed HEAD `833e579d67d0dd4bd0ab37ee5ebf64d102140a8e`, captured before I read the diff and unchanged through the review.

The diff base came live from `scripts/concertino/resolve-review-base.sh <worktree> main origin`. It exited 0 and returned `37ae812dc7c066be93fc1502b2c7308bc816a81d`. The branch contains it through merge `9a40589b9`, and the only commit after that merge (`833e579d6`) adds evaluation-1.md and evaluation-2.md. There is no frontend, schema or e2e file in the diff, so step 4 (UI) does not apply and I started no servers.

Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bound-wide-reply-memory/HEL-2215`.

### What I verified (with evidence)

**My own test runs.** Both used `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, `SBT_OPTS=-J-Xmx3g` and the lane DB `helio_hel2215`, one JVM job at a time.
- **Green at HEAD.** 15 suites, 125 passed, 0 failed, and 1 canceled: the Sleeper test of `RunRootReadAndBaselineSpec`, which is gated on an environment variable. Hel1468 guard `failed=0`. The suites:
  - `SchemaUnitsConverseSiblingsSpec`, `SchemaUnitSpec`, `SchemaUnitsLateOpenSpec`
  - `SchemaJsonStreamSpec`, `SchemaHoldMarkerLogSpec`
  - `RunRootReadAndBaselineSpec`
  - `JsonValueScanAdversarialSpec`, `ParseEstimateFitSpec`, `SipHash24Spec`, `JsonValueScanSpec`, `ReplyColumnCapSpec`
  - `SchemaRefusalNoFieldNameSpec`
  - `SchemaUnitRunClaimRouteSpec`, `SchemaUnitCombinedRunClaimSpec`, `SchemaUnitAssistantRunClaimSpec`

  Raw: `/home/matt/Development/helio/.concertino/runs/HEL-2215/evidence/.concertino/scratch/HEL-2215/skeptic-final-green.txt`.
- **My own mutations.** I applied five mutations in a detached scratch worktree at the same SHA (`git worktree add --detach`, removed afterwards) and ran the target specs. Every mutation went red for the right reason: 12 failures. Raw: `/home/matt/Development/helio/.concertino/runs/HEL-2215/evidence/.concertino/scratch/HEL-2215/skeptic-final-mutations.txt`.

  | Mutation | Spec that went red | Failure |
  | -- | -- | -- |
  | M1 `SchemaUnit.scala:131` `if (first)` -> `if (true)` (every sibling may wait) | `SchemaUnitsConverseSiblingsSpec` | "the second sibling took 10004 ms ... not less than 2000" |
  | M2 `DataSourceReadOps.scala:88` the `Some(false)` branch reads the projection instead of the full row | `RunRootReadAndBaselineSpec` "still fail as today", all 4 parse-failure shapes | `Success.failed` (the read no longer fails) |
  | M3 `ProposalCreateOps.scala:95` `claimBudget = None` (the run claim waits) | `SchemaUnitRunClaimRouteSpec` refusal | "refused after 10394343227 nanoseconds ... not less than 4 seconds" |
  | M4 both once-checks removed (`SchemaShells.scala:26`, `SchemaJsonStream.scala:27`) | `SchemaJsonStreamSpec`, 2 tests | "Expected IllegalStateException ... no exception was thrown" |
  | M5 `SourceReadLimits` width coefficient 240 -> 0 | `ParseEstimateFitSpec`, 4 tests | e.g. "nested100k: estimate 19.29 MiB, live 34.5 MiB: not >= 37.95" |

**MUST_CHECK_EXPLICITLY (owner-required), each checked by name.**
1. **D3e: sibling converse units never wait.** PASS.
   - `SchemaSiblings.enter()` is atomic. A unit that is not first gets `wait = Duration.Zero` (`SchemaUnit.scala:124-131`).
   - `AssistantToolExecutor` holds ONE `siblings` and ONE `window` per instance (`:106-108`). All three tool paths pass both through `scopedIn` (`:315`, `:339`, `:372`).
   - The instance is built per `converse` call (`AssistantService.scala:68`).
   - Spec green, and red under my M1.
2. **Run-claim reds only on proposal, combined, and assistant pipeline/combined apply.** PASS.
   - Run-claim specs exist only for proposal (`SchemaUnitRunClaimRouteSpec`), combined (`SchemaUnitCombinedRunClaimSpec`) and assistant pipeline + combined (`SchemaUnitAssistantRunClaimSpec`, 4 tests).
   - `git grep` finds no run-claim spec for patch-set apply.
   - Plumbing: `ProposalCreateOps:95` `claimBudget = Some(unit.runClaimBudget())` -> `PipelineRunService.submit` -> `PipelineRunExecutor` `TruncationSink(claimBudget.getOrElse(...))`. Runs started outside a request are unchanged (`None`).
   - Red under my M3.
3. **Random per-response splice marker asserted once, token-shaped spec, combined nested array, both create/edit arrays.** PASS.
   - The marker is `helio-schema-` + a UUID per array (`SchemaShells.scala:124`). It is checked twice: as tree occurrences, keys included (`SchemaShell.checked`), and as text occurrences in the printed shell (`SchemaJsonStream:23-29`).
   - `SchemaJsonStreamSpec` covers:
     - a marker-shaped source name stays byte-identical in both the strict and the chunked shapes;
     - a fixed-marker builder with a colliding name is refused;
     - combined apply's `pipeline.sources[]` against `CompactPrinter(writer.write(value))`;
     - create/config edit with both `source.inferredSchema` and `inferredSchema.fields`.
   - Red under my M4.
   - Real-route proof (task 4.2): I diffed `stage6-4.2-sha-before.evidence.txt` and `-after.txt` with `ms=` stripped. They are IDENTICAL on 12 of 12 rows: ordinary infer, create, refresh, config edit, proposal apply and combined apply (201), and Sleeper infer, create and edit (64.7 MB and 129.6 MB bodies).
   - That proof was taken at `49483f801`. I checked `git diff --stat 49483f801 HEAD -- backend/src/main`: no streaming, shell, route or marshalling file changed since. The only changes are the D9 scan, the window, and main-merge files.
4. **Corrected D3a citations.** PASS. I read every terminal in the D3a table at `a7a4c4c5d`, the SHA the table is stated against. All 16 rows, plus the nested `PatchSetApplyForward:87` and `ProposalCreateOps:22`, land on the cited call. Row 12 is `:42` apply / `:51` preview.
5. **An unparseable stored schema still fails a run.** PASS.
   - `findByIdForRunInternal` evaluates the format's shape condition in SQL. When it is false, it falls back to the full read and `rowToDomain`, which throws as `findByIdInternal` does.
   - Spec: 4 shapes, with the same exception class and message as today.
   - Red under my M2.
6. **The D8 unknown-type WARN restored without a parse.** PASS.
   - `StoredSchemaTypeWarnings.offenders` returns only the name and raw type of each offender. `PipelineAnalyzeService.warnUnrecognizedType` logs the same line.
   - The spec compares the captured WARN list before and after (6 lines = 3 offenders x 2 reads) and passed in my run.
7. **The PR notes state the uncharged double parse plainly.** PASS. The FINAL block says: "`PipelineCreateWrites.scala:104` and `:174` ... still parse each root's stored schema twice inside every apply ..., uncharged. A real Sleeper-sized apply can therefore still peak above the 352 MB pool through that path (about 389.8 MiB measured, probe 8)". `:104` and `:174` are both `dataSourceRepo.findByIdOwned` at HEAD.

**Ticket done-when, traced.**
- **The cases are refused or wait, and the backend stays up.** I read the raw real-path evidence (`RestRequestIssuer.issuePage`, production pools, -Xmx1536m, 256 MiB of other live data).

  | Case | BASE (`stage6-task43-realpath-base-*`) | AFTER (`d9r3-after-*`) |
  | -- | -- | -- |
  | flat3 | 1 OOM of 3 | 3 refused "too dense", 0 OOM, peak 586 MiB |
  | flat4 | 2 OOM of 4 | 4 refused, 0 OOM, peak 598 MiB |
  | nested197k4 | 2 OOM of 4 | 1 completed, 3 busy, 0 OOM |
  | nested100k16 | JVM exited (`OutOfMemoryError`, "Forked test process exited with code 255") | 4 completed, 12 busy, 0 OOM, peak 1457 MiB |

  Base matches the ticket's table.
- **One shared budget until released.** `SchemaUnit` is a `RowsHold` on `SourceRowsPool.shared`. The `schemaHold` directive closes it only from `watchTermination` of the streamed entity, from a failure or rejection, or from the 80 s backstop.
  - `RowsHold.giveBack` is a no-op after close, and close returns everything held, so nothing is released twice.
  - Every `SchemaResponse(`/`SchemaResponse.chunked` call site is inside `schemaHold` (git grep: 6 routes), so no attribute-carried body can leave the directive empty.
- **No field name in refusals.** The new messages are constants (`SchemaReadLimits.scala:11-18`).
  - `SchemaRefusalNoFieldNameSpec` has a positive control: the capture sees a marker at DEBUG and inside a throwable. It then finds 0 marker lines for the column-cap, too-wide and busy refusals.
  - `SchemaHoldMarkerLogSpec` covers the send-deadline abort. Both are green in my run.
  - The flat cases are now refused by the existing HEL-1961 "too dense" text, which quotes only a value count and MiB.
- **Ordinary wide replies still work.** The 4.2 before/after bytes are identical (above). Sleeper infer, create and edit succeed with identical bytes. Sleeper apply is a 422 from the pre-existing 2,000,000-character row limit both before and after, and the PR notes say so.

**D9: correct, bounded in cost, no ordinary reply newly refused.**
- **Correct.** The formula is `82v + 82k + 4.25B + 240*max(widestObject, distinct (depth,key) pairs summed over depths)` (`SourceReadLimits.estimateParseBytes`, `WideCounts.width`).
  - SipHash under a per-process `SecureRandom` key (`JsonValueScan.ProcessKey`), with the depth mixed into all 64 bits before masking.
  - `distinct` and `seenSet` move together, so `correctedDistinct` is plain linear counting, `-m*ln(1-load)`.
  - Sizing the set to the next power of two at or above the body's bits keeps the load at or under about 0.25.
  - The width term only adds, so no estimate falls below HEL-1961's.
  - `SipHash24Spec` ran in my run, including the Guava cross-check (not canceled). `JsonValueScanAdversarialSpec` (65,536 FNV-colliding keys) is green.
- **Bounded cost.** One pass. The fixed buffer is 8 KiB, plus 64 depth counters, plus the bit set (8 KiB to 1 MiB, at most 1/8 of the body's size). SipHash work is linear in the in-string bytes.
- **No ordinary reply newly refused.**
  - Independent bound: a distinct key costs at least about 9 body bytes per pair. Width only reaches the 384 MiB budget at about 900,000 distinct keys in 8 MiB, which is 20% above the 750,000-column cap.
  - The before/after estimate table (S1, S2, R1-R4, S5a-g, flat, nested) is unchanged to 0.1 MiB.
  - Sleeper (14 MiB) is an opt-in read and never reaches this default-limit estimate.
  - The only newly refused replies are the dense wide ones the PR notes list, with numbers.
- **Mutation.** Red under my M5.

**Within the owner's rulings.**
- D9 rounds 2-3 (distinct per level, then summed over depths, SipHash) only change the width input of `estimateParseBytes`. That is the knob ruling b1c80b authorised ("raise estimateParseBytes ... PR states exactly how the HEL-1961 read limits change"). The PR notes state the exact before/after formula, what is newly refused and what waits longer.
- `RequestWindow` implements design D3's "counted from the request's start".
- I found nothing else in the diff outside D1-D9 and the rulings. The connector-types list, ConnectorRoutes and AuthProtocol are untouched. There is no migration.
- No file created or grown by this PR is over 400 lines: the largest is `PipelineRunService` at exactly 400, and `RestApiConnectorDriver` shrank from 400 to 391.
- No forbidden ticket id appears in commits or the change dir.

**Evidence hygiene I checked.** The committed `red-evidence/` holds two credential-shaped strings:
- `helio_pat_` appears only as the bare 10-character prefix.
- The one `password=` value, in five shard logs, is the `SqlConnectorGuardSpec` wrong-password fixture. Its value occurs in that tracked spec on `origin/main` (matched by `git grep -F`, value not printed).

No secret was found.

### Verdict: CONFIRM

The ticket's done-when is met on the real path, with base reds and fixed greens read from the raw output. All seven owner-named checks pass on the tree. Five independent mutations of my own each turn a named spec red for the right reason.

### Non-blocking notes

1. **Evidence size (recommend fixing before the auditor merges; mechanical, no behaviour change).** `red-evidence/` is 127.5 MB, and 124.9 MB of that is GREEN full-suite shard logs (`stage4-shard*`, `stage6-final-shard-*`, `b1c80b-shard-*`, `d9r2-shard-*`, `d9r3-shard-*`; the largest are 27.6 MB and 24.5 MB). For comparison, `origin/main`'s whole tree is 301 MB, and the largest archived change to date is 22 MB.
   - A squash merge makes this permanent in every clone and every lane worktree.
   - The brief requires the RED runs to be committed, not green shards.
   - Suggest `git rm` of the green `*shard*` logs, keeping their durable copies under `.concertino/runs/HEL-2215/evidence/`, with a one-line pointer in `files-modified.md`.
2. **Sibling race in D3e, bounded.** If two tool calls construct their units together, the one that `enter()`s first is "first" and may wait for its claim while the sibling that entered second has already claimed zero-wait and holds.
   - This cannot deadlock: the holder never waits, and its call completes independently. The wait is also bounded at 10 s.
   - Strictly, though, it is a wait while the request holds capacity.
   - A follow-up could make "first" mean "first to claim" (for example, decide under one request-level lock).
3. **`SchemaReadLimits.TooWideMessage` hard-codes "352 MB".** Its doc comment says the pool's size is "not quoted", and `charge` compares against the injected pool's capacity. The comment is wrong, but the text is correct in production (`SourceRowsPoolMb = 352` is a constant).
4. **The evaluator's suggestion stands.** `SchemaUnits.open`/`scoped` still default `window = RequestWindow.starting()`, so a future late opener compiles and silently counts from its own start. `SchemaUnitsConverseSiblingsSpec` exercises `SchemaUnits` directly, not `AssistantToolExecutor`, so a regression that gave each tool call its own registry would not be caught.
5. **The SQL create branch now also streams under `schemaHold`.** It gets the 60 s send deadline, its unit is never opened, and its bytes are identical. This is harmless, but it is a behaviour difference worth one line in the PR.
6. **No regression for some opt-in paths.** `JsonValueScan.count` (opt-in value cap, `ObjectFormatParser`) now pays for SipHash and the bit set without using the width (evaluation-2's note).

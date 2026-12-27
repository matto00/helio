## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `3fa136146d2d649d2278b1e14f6f14b05f824100`, base `3e0b4692131e9624c038ee9f9f299818d8b43a07` (resolved live).
Nothing was sent to Snowflake: every UI and API call used input the server refuses, or an answer mocked in the browser.
The backend log of my run holds no `snowflakecomputing` line.

### Gates (my own runs)

| Gate | Result |
| --- | --- |
| `sbt testFull`, 7 shards | exit 0 on all; 16,013 passed, 0 failed |
| `npm test` (root and frontend) | exit 0; 1,427 and 14,007 passed |
| lint, format:check, typecheck, e2e types, frontend build | exit 0 |
| schemas, spec-structure, openspec, scala-quality, no-credential-leak, tokens, api-url-guard, e2e checks, repo-integrity | exit 0 |
| e2e `hel542`, `hel2181`, `hel2216`, `hel568` | 7 passed |
| `testOnly *Snowflake*` on 2 CPU cores | **101 passed, 1 failed** (change request 1) |

### Phase 1: Spec Review — PASS

- Every restated acceptance criterion is implemented, and `tasks.md` matches the diff.
- The checkpoint decisions are honoured: REST API, key pair only, automatic reads kept with the cost text, no MCP create tool.
- The order holds. A test sends only `EXPLAIN`, a schema read sends only `LIMIT 0`, and a run sends `EXPLAIN` before the query. Nothing
  follows a refusal.
- `s3` sites were compared with a fresh `git grep`. What has no `snowflake` arm is object-storage only, tests, or prose.
- V175 is V170's list plus `snowflake`. It must be copied again before the merge, as the change already records.
- `docs/feature-flags.md` names HEL-2288 as the condition for turning the flag on. The docs say plainly that nothing ran on a real account.
- All `CONSTRAINTS` are honoured in the diff.

### Phase 2: Code Review — FAIL

Issues: change requests 1 to 4.

What I checked and accept:

- **Red evidence.** The red run is a compile failure, so the mutations carry the proof. I read each one. Two files are masked in part:
  - In `mut-cancel-finished-and-hold-leak.txt` every failure comes from the leaked hold. The cancel half is proven by
    `mut-cancel-after-finished.txt`, in its "not be cancelled ... for each ending" failure.
  - `mut-host-jwt-scrub-flag.txt` fails on the token lifetime. The scrub and the flag are proven by `mut-token-scrub.txt` and
    `mut-scrub-and-flag.txt`.
  - The other failure in `mut-cancel-after-finished.txt`, "1 was not equal to 2", is not caused by its mutation. It is change request 1.
- **Committed tokens.** Acceptable. They were valid for five minutes, name a placeholder account, and were signed with keys generated in the
  test and thrown away. No private key body is committed.
- **Key and token handling.** `toString` is redacted, the payload is declared in `HasSecrets`, and decode errors do not quote input (a key sent
  as an array gives a fixed message). Remote text is scrubbed before it is capped. The audit event holds ids only.
- **Limits once the columns are known.** 256 MiB after expansion, 192 MB kept and 4,000,000 characters a cell all hold, in pieces of 64 KiB.
- **Endings.** The slot, reservation, rows and connection are given back on every ending, a refused or silent cancel included.
- **File lengths.** No file created or grown passes 400 lines.

### Phase 3: UI Review — PASS

- The form was checked in both themes at 1440, 1100, 768, 390 and 320 px: no sideways scroll, and the cost text is under the query.
- The tile is absent and the API answers `403 FEATURE_OFF` without the flag, before the key is parsed.
- The key stays after a test or an inference and is cleared after a save, whether it worked or was refused. Focus moves to the error.
- The list, detail, preview error, refresh and config-edit refusal work for a stored source. Nothing loads until Preview is pressed.
- The only console errors were the browser's lines for the refused 400 and 422 requests.

### Overall: FAIL

### Change Requests

1. **`backend/src/test/scala/com/helio/domain/connectors/SnowflakeDeadlineSpec.scala:40` fails on a slow machine.**
   `submits.head.body.fields("timeout").toString.toInt shouldBe 2` needs the submit to be built within 200 ms of the read's start, because
   the read lasts 1,200 ms and the value is rounded up. It is the first test of the suite, so class loading and the lazy 2,048-bit key
   generation (`SnowflakeTestKeys.pair`) fall inside that time.
   - It failed in all three of my runs on limited CPU (cores 0-1, core 0, and the whole Snowflake set on cores 0-1). It passed 6 of 6 cold
     runs on all cores. The committed `mut-cancel-after-finished.txt` shows the same failure.
   - Fix: assert the rule, not the speed. For example, accept 1 or 2 here, and prove the rounding up with a longer deadline or a direct check
     of the seconds sent. Create the key before the clock starts. Then run the spec with `taskset -c 0,1`.

2. **`backend/src/main/scala/com/helio/domain/connectors/SnowflakeReplyReader.scala`, `data` and `row`: rows that arrive before their columns
   are not really limited to 8 MiB.** D2 and `EarlyRowsMessage` say they are. Only cells are counted, as `8 + length`, so a row with no cells
   costs nothing and the objects around each cell are ignored. None of it is charged to the rows pool. I measured the reader directly, with
   the default limits:
   - rows of `[]`: 240 MiB fed, no refusal, 392 MiB of heap held;
   - rows of `["1"]`: refused after 5.4 MiB, with 103 MiB of heap held;
   - rows of `[null]`: refused after 7.1 MiB, with 65 MiB held.

   Fix: count every early row when it opens and every early cell at its heap price (`RowBase`, `FieldEntry` and `stringHeap` are already
   shared for this). Add a red-first test with many `[]` rows and one with many one-character cells.

3. **`backend/src/main/scala/com/helio/domain/connectors/SnowflakeHttp.scala`: `SnowflakeAnswer.errorHandle` is dead code.** `refusal` sets it
   and nothing reads it. Remove the field and its argument.

4. **Formatting damage to lines this change did not need to touch.** Restore the spaces:
   - `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala:57` and `:85`
     (`webhookSourceConfigPayloadFormat:RootJsonFormat`, `webhookSourceResponseFormat:RootJsonFormat`);
   - `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala:123` (`isLimitError(e) ||e.startsWith`).

   Also move `import scala.concurrent.duration.FiniteDuration` in `ApiRoutesPipelineWiring.scala` out from between the two `java.` imports.

### Non-blocking Suggestions

- The form drops a row cap such as `1.5` or `-5` without a word and sends none, so the run uses the default. The S3 form does the same, so a
  fix belongs to both.
- `SnowflakeSourceServiceSpec`, "decrypting no key", asserts only that no request was sent. The driver spec does count key loads, so the rule
  is covered; the service test's name says more than it checks.
- For the skeptic: with a long connection-test error the four footer buttons break onto three lines at 1440 px. On the sources list at 390 px
  the kind chip overlaps the location text. That table is shared by all kinds and is not changed here.

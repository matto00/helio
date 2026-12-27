## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `8861bca8adde28e477855fd5089d5794874f9491`, base `3e0b4692131e9624c038ee9f9f299818d8b43a07` (resolved live; still the tip of
`origin/main`). This round covers the diff since `3fa136146` and checks for regressions in what I accepted before. Nothing was sent to
Snowflake.

### Gates (my own runs)

| Gate | Result |
| --- | --- |
| `testOnly *Snowflake*` on cores 0-1, then on core 0 alone | 106 passed, 0 failed, both times |
| `SnowflakeDeadlineSpec`, three cold runs on core 0 | 8 of 8 each time |
| `domain.connectors` (BigQuery specs included) | 2,147 passed |
| `domain.engine` and `api.protocols` | 2,526 passed |
| `api.routes.sources` | 496 passed |
| `services.sources` | 926 passed |
| `npm test` (root and frontend) | 1,427 and 14,008 passed |
| lint, format:check, typecheck, frontend build | exit 0 |
| schemas, spec-structure, openspec, scala-quality, no-credential-leak, tokens, temp-dir, evidence-paths | exit 0 |
| e2e `hel542` | 2 passed |

The complete backend suite was not repeated: it passed on the previous commit, and only the areas above changed.

One earlier run of `services.sources`, `api.routes.sources`, `api.protocols` and `domain.engine` together failed (21 tests, 16 suites
aborted). Every failed test was the embedded Postgres being refused disk space on `/tmp` ("Disk quota exceeded", "could not extend file").
The space was free again when I looked. The last four backend rows above are the re-run of all four areas, with no failure and no aborted
suite.

### Phase 1: Spec Review — PASS

Issues: none. The early-row limit now does what D2 and D3 say. `first-real-test.md` gained a line asking the owner to report a reply that
sends its rows first, which is the one case the stricter price could affect.

### Phase 2: Code Review — PASS

The four change requests are resolved:

1. **Deadline spec.** The rounding is now proven by a direct table on `timeoutSeconds`. The read itself only checks a range, and a warm-up read
   and an early key keep start-up out of the short deadline. It passes on one core.
2. **Early rows.** Each row and cell is priced as heap, charged to the rows pool, and given back when the kept rows replace it. I repeated my
   direct measurement with the default limits. Rows of `[]`, `["1"]`, `[null]` and a non-Latin text are all refused within 0.4 MiB of input,
   with 21 to 23 MiB of heap in use in total. Before, 240 MiB of `[]` was accepted and 392 MiB was held. The red run fails for the reason
   claimed.
3. **`errorHandle`** is gone.
4. **Formatting** is restored.

`CountedRows.release` is new in shared code. Only the Snowflake reader calls it, it does nothing after a close, and the BigQuery specs are
unedited and green.

### Phase 3: UI Review — PASS

- A row cap of `1.5`, `-5`, `0`, `25001`, `1e` or `lots` is refused in both themes at 390 px by all three buttons, with nothing sent. The
  error is tied to the field and clears on editing. `500` is sent as a number.
- The earlier checks pass again: no sideways scroll in both themes at 1440, 1100, 768, 390 and 320 px, key clearing, focus on a refusal, the
  flag-off answers, the refusals of bad input, and the list and detail pages.
- The only console errors were the browser's lines for the refused 400 and 422 requests.

### Overall: PASS

### Non-blocking Suggestions

- The S3 form still drops a bad row cap silently. That is existing behaviour outside this change (MINOR).
- Still to do at merge, as the change records: copy the V175 list again from the newest migration on `origin/main`.

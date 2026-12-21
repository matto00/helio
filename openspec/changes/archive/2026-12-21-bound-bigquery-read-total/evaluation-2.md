## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed: `fae281248c281b9423347ef3991e81c45e9c4647` against base `c3779558dd7fe3600fa52e060d63a01947b594fb` (resolved live from `origin/main`).

### Phase 1: Spec Review — PASS

Issues: none. All six change requests of cycle 1 are done:

| Request                             | Result                                                                                                                                                           |
| ----------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1. Task 3.5 as written              | Done. `BigQuerySourceServiceSpec` drives preview, refresh and infer (`422`), create (`fetchError`) and a busy preview (`503`). The task's first wording is back. |
| 2. Claim test observes the driver   | Done. It reads the rows pool when the first request arrives, at the default cap and at 25,000.                                                                   |
| 3. 10 s wait cap tested             | Done, through a `private[connectors]` view of `requestPools`.                                                                                                    |
| 4. 2 s poll tested                  | Done, for the first call and for a poll.                                                                                                                         |
| 5. Direct `BigQueryHeldRows` spec   | Done: a closed holder refuses and charges nothing; the total limit wins over busy; busy alone is busy.                                                           |
| 6. Mutations recorded, with changes | Done: `mutations.md`, 13 rows, each with file, line, before, after and a raw run file.                                                                           |

The non-blocking notes were taken too (heap ratios behind `HELIO_MEASURE=1`, README reference, brace, timestamp constant).

**Merge of `origin/main` (HEL-2205):** the only conflict was one line of the api-contract skill. Against main, that line now differs by this ticket's
paragraph and the two reworded busy messages, and nothing of HEL-2205 is lost. `SourceReadLimits.isLimitError` holds both `NestedNamesTooLongMessage` and
`BigQueryTotalPrefix`. `EngineSourceLoadOps` equals main's version, and its BigQuery branch still classifies limit errors. No old busy text is left.

Constraints C1 to C5 hold. The largest production file touched is 371 lines.

### Phase 2: Code Review — PASS

Issues: none.

**Production change since cycle 1:** `requestPools` visibility, one brace, one named constant with the same value (32). No behaviour change, so ordinary
reads are unchanged; the multi-page order, truncation and page-count tests pass in both modes.

**Gates, run by me on this HEAD** (`testSelected`, executed and not cached):

| Shard                                                                | Suites | Passed | Failed |
| -------------------------------------------------------------------- | ------ | ------ | ------ |
| domain (BigQuery, `SourceReadLimits`, rows pool, engine source load) | 276    | 4828   | 0      |
| services: pipelines, sources, root specs                             | 200    | 1619   | 0      |
| api: sources routes, protocols, source-busy, config edit             | 59     | 662    | 0      |

I did not re-run the remaining shards. The executor's seven post-merge logs (`c2-shard1..7.log`) show 1260 suites, 14,081 passed, 0 failed, and I ran every
shard myself in cycle 1. `check:repo-integrity`, `format:check`, `check:spec-structure`, `check:openspec`, `check:scala-quality`, `check:schemas`,
`check:test-temp-dir-hygiene` and `check:no-credential-leak` pass.

**Skipped hooks (CON-185):** disclosed in each commit. Root eslint still reports 24 errors, all under the gitignored `scripts/concertino/`.

**Mutations:** the run files for rows 7 to 12 each show the named test failing for the stated reason. I repeated rows 8, 10 and 12 myself: each fails exactly
one test, the intended one. All were restored.

**Row 13 (`reads.extracting` replaced by `Some`) survives: accepted.** `withReader` calls `held.close()` before `reads.finish()`, and `close()` waits for the
lock that `useSchema` and `addOne` hold while they count and build. So `finish()` can only run once the current row is done, and the next row is refused.
What `extracting` still protects is the time to parse a page's schema and the few instructions around the loop, during which the parse reservation could
be returned early. Nothing leaks, and no result changes. The guard is worth keeping and a test for it is not worth a hook in the reader.

### Phase 3: UI Review — N/A

No file in the diff matches a UI trigger. No servers were started.

### Overall: PASS

### Non-blocking Suggestions

- `mutations.md`, row 13: "equivalent mutation" is slightly too strong, and the reason given leaves out the main point, the order `held.close()` then
  `reads.finish()`. A short comment at that line in `BigQueryConnectorDriver.withReader` saying the order matters would protect it from a later swap.

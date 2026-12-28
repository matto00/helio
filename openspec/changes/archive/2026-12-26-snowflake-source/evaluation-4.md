## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed: b4d9fc45544ebb95183b035fd09e666f34c28274 (code 36fbe3a05), against main 6c2a8d73f.
Scope: HEL-542, HEL-2288 and HEL-2298 combined in one PR.

### Phase 1: Spec Review — PASS

Issues: none that block. Suggestion 1 is a wording left over in the Snowflake spec.

| Ticket | Requirements on the combined code |
|---|---|
| HEL-542 | All met. V175 is the only migration. Flag off for every tier. Key pair only. No MCP create tool. |
| HEL-2288 | All met, for Snowflake too, as a root and as a joined source. Tasks 6 and 7 are done here. |
| HEL-2298 | All met. The one full backend suite it still owed ran on 36fbe3a05. |

**The merges.** main, c110d5049, 81747a7f8 and 00c723f01 are all ancestors of the head. I read the remerge diff of the last
three merges with hand edits. Nothing is lost.

- `useSavedOutputRows.ts` is main's file, byte for byte.
- `LiveOutputColumn.tsx`: a node that is not billed behaves as on main. A billed node keeps HEL-2288's text and offer.
- `SourceConfigEditService`: the Snowflake refusal and main's webhook edit are both there.
- `SourceLocationLine.tsx` holds the four location texts that stood in `SourceDetailPanel`, unchanged.
- The merge of HEL-2298 into the batch needed no hand edit.

**V175.** Its kind list is V171's plus `snowflake`. V171 is the newest migration on main that sets it. V172 to V174 are in
order, and the lane database shows all five applied with the expected constraint.

**Spec deltas.** I compared every MODIFIED requirement of the two open changes with today's specs. Only intended text goes.
Both changes pass `openspec validate --strict`.

**Permissions, agent guard, recording of answers: no.**

- The rules on who may load a sample, run or edit are the same. The 409 comes after the access checks and is the same for
  every role. A viewer loses step previews of billed nodes, but so does the owner.
- The commit hook that changed is the repository's own, not the agent guard. No file about answers changed.
- HEL-2298 moves permission tests to other specs. It changes no permission code.

So this point does not keep the PR open for the owner.

### Phase 2: Code Review — PASS

Issues: none that block.

**Gate records.** Every log's SHA-256 matches its record. The code key at the head is c14ee75c, the same as in the records.
I read the logs and did not repeat the suites.

| Gate at 36fbe3a05 | Log |
|---|---|
| Backend, 7 shards | 16,617 passed, 0 failed, 26 cancelled |
| Jest, root and frontend | 1,432 and 14,194 passed |
| Browser, five spec files | 13 passed |
| Lint, types, format, schemas, Scala quality, OpenSpec, build, hook parity and the self-tests | exit 0 |

Seven checks had no record, so I ran them once: the backend self-test leg guard and its self-test, the credential check,
`ci-complete` needs, helio-mcp types, the OpenSpec self-test and the ESLint rules check. All green. `check:tokens` too.

Two full backend suites ran: one on HEL-542 with HEL-2288, one after HEL-2298 joined.

**My spot check.** Four backend specs again: 43 of 43 passed. In them each `load=true` and each run is exactly one Snowflake
query, and every other request sends Snowflake nothing.

**No unasked read.** The engine's load has five callers.

| Caller | Billed source |
|---|---|
| Step and Output preview | 409 before any read |
| Backfill after an Output is created or edited | skipped |
| Run | reads, because someone asked. Automatic runs are denied for a billed root or joined source |
| Sample | 409 without `load=true` |
| Draft preview | never reads a source |

`billedPerRead` is true for `bigquery` and `snowflake` and false for the other eleven kinds, `twitch` included.

**HEL-2298.**

- The credential check itself has no diff; only its self-test changed.
- The hook runs every code check unless all files are reports. Its known gap (amending a code commit with a report) is
  stated in the hook, in CONTRIBUTING.md and in the PR notes.
- The 16 removed classes are exactly the approved ones.
- The price code that Snowflake now shares with BigQuery is still guarded: the always-run margin spec goes red when it is
  lowered, although the heap spec now measures only on request.

**HEL-2288's reworked tests.**

- The CSV count in jest was measured on main's page code and is red on a mutation. The 390 px check is red when the text
  does not wrap. The BigQuery walk was red on the old code.
- The walk needs a browser (pages, real server, timing), and so does the width check (layout). The count did not.
- New browser time: 34.2 s for HEL-2288 and 14.2 s for HEL-542. Both are under 45 s.

**My two deliberate faults** in the hand-merged part of `LiveOutputColumn.tsx`: one turned 3 tests red, the other turned
none (suggestion 2).

No file that this PR creates or grows passes 400 lines.

### Phase 3: UI Review — PASS

Checked in the running app with Snowflake sources whose key does not exist, so nothing could leave Helio.

- Snowflake root and Snowflake joined to a dataset, dark and light, 1280 and 390 px, as owner and in part as viewer. Opening,
  selecting steps, editing, discarding and opening the Output editor sent no preview. The only sample request was the free
  dataset's.
- The server's own answers: all four previews and the sample without `load=true` gave 409, for the root and the join.
- A double click on "Read a sample" sent one request. The server's message ("The stored Snowflake private key is missing;
  recreate the source") showed at each button, announced once. A second press loaded the rows, and step changes reused them.
- A viewer sees why there are no rows and no button. A joined source is not named to them.
- The form at 1280, 1100, 768, 390 and 320 px in both themes: no sideways scroll. The cost note says what the code does.
- Console: only the expected 502 and the usual 404 for a pipeline without a schedule.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-542/evidence/.concertino/scratch/HEL-542/eval4/`.

All servers and test users I started are gone.

### Overall: PASS

### Non-blocking Suggestions

1. "Step preview" is still named as a Snowflake read with a 30 s limit, but the server now refuses it. Drop the words in
   `openspec/specs/snowflake-connector/spec.md:103`, `docs/snowflake-sources.md` ("Time limits and cancelling"), the Snowflake
   entry of `.claude/skills/helio-api-contract/SKILL.md`, and the comment at `SnowflakeConnectorDriver.scala:39`.
2. `LiveOutputColumn.tsx:262`, `(!neverSaved || billed)`: with `!neverSaved` alone, all 114 related tests stay green. A billed
   Output that never ran would then lose the text on why its rows need a run. By reading, the code is right. One
   more expectation in the "more than 1,000 rows" test of `PipelineDetailPage.billedJoin.test.tsx`, with `materialized: false`,
   would hold it.
3. The jest CSV count covers opening, selecting and the Output editor. The old browser walk also covered rename, save, undo
   and a new Output, and it passed on this combination (2593daa32) before it was removed. Say so in HEL-2288's design, D8.4.
4. The draft PR text in the scratch folder is out of date: it says HEL-2288 must come first, that opening a pipeline costs
   credits, and it has old test counts. Rewrite it for the three tickets before the push.

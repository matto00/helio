## Evaluation Report — EVAL_CYCLES=2 (evaluation-6.md)

Reviewed: `403a648da6bf2ce0e6295ff1a316ea3f619eadb1` against live base `eafddcf19` (origin/main). New since evaluation-5: the merge `0f3cc3e43`, which brings
HEL-595, and the commit `403a648da`. I compared the merge's parents, `4750618ae` and `eafddcf19`, from their common base `9a5696e64`.

### Phase 1: Spec Review — PASS

- **The merge is clean.** It had no conflicts and adds nothing of its own. Both sides changed four files: the pipeline wiring, the connectors README, the
  API contract file and the `connector-spi` spec. In each, main's change arrived unaltered. Every other file HEL-595 touches equals main's.
- **HEL-595 against our specs.** It changes the sign-in vocabulary in `connector-spi`; we change the sync-marker requirement of the same spec. The two do
  not meet. Its other specs concern Connectors, which a webhook source has none of. No statement of ours became untrue.
- **The new spec paragraph is true.** The switch checks the source's columns and nested paths, refuses with `422`, and writes nothing. The words "it would
  write back" match evaluation-5, where a bad name outside both was accepted because it is never written.
- **Migration.** `origin/main` still ends at V171, so V172 is free.

### Phase 2: Code Review — PASS

- **HEL-595 against this feature's code.** It widens `SourceReadLimits.isLimitError` and `isBusyError` by its own fixed texts. The webhook refusals carry their
  own `busy` value, so their `422` and `503` stay as they were. It adds no parse of stored webhook data and no change to the engine, the store or the ingest.
- **The text commit.** The name refusal now has its own message and log line. The checks run in the same order as before, and the limit refusal keeps its
  message. The spec asserts the whole message; the executor's red run fails on exactly that case.

**Gates, run fresh by the evaluator on this head:**

| Gate | Result |
| --- | --- |
| Backend specs: webhook, stored JSON, config edit, RLS guard, V172, HEL-595's client credentials and sign-in, read limits | 65 suites, 683 passed, 0 failed |
| `npm test` (root and helio-mcp, then frontend) | 141 suites, 1,431 passed; 1,408 suites, 14,049 passed |
| lint, typecheck, format:check, frontend build | pass |
| schema drift, openspec hygiene, spec structure, migration versions, helio-mcp types | pass |
| `hel606-incremental-sync` and `hel604-webhook-source` in the browser | 6 passed |

I did not repeat the full backend suite. The executor's ten shards record this head, each exits 0, and each log ends with `failed 0, aborted 0`.

### Phase 3: UI Review — PASS

Own probe on the running app; output in
`/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/.concertino/scratch/HEL-606/eval6/probe.txt`.

- A stored nested name with U+0000 refuses the switch with the new text. Config, price and state row are untouched.
- The page shows the message in its error box; no sideways scroll at 1440 or 390 px and no page error.
- The message's advice works: after one more delivery the switch is accepted, the next delivery adds its row, and the preview shows both.
- A source past the name limit still gets the limit message.
- With a client-credentials Connector created beside it, the webhook source still takes deliveries.

Both servers are stopped. The user I made and what it owned are deleted by id.

### Overall: PASS

### Non-blocking Suggestions

- The API contract file gives one reason for the switch's `422`, rows "already past what can be added to". It could name the unstorable field name too. MINOR.

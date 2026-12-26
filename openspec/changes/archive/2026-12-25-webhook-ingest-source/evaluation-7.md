## Evaluation Report — EVAL_CYCLES=1 (evaluation-7.md)

Reviewed `8828f3c612ad016ac0475d4f1091a605c0e01f9c` (PR #1584) against live base `d398d6561446ca3c7d00fd19c2314d32dede6811`. Scope: what changed
since the PASS of evaluation-6 on `8762640df`.

### Phase 1: Spec Review — FAIL
The number defect is fixed. But this round added a promise the code does not keep: "A delivery answered `200` SHALL always be readable back by
preview **and by a pipeline run**" (live spec; the api-contract skill says "a `200` delivery can always be read back"). A delivery whose
flattened row is wider than a run may write is answered `200`, replaces the good rows, previews, and then fails every run (Change Request 1).

### Phase 2: Code Review — PASS apart from Change Request 1

**What I sent.** 146 bodies to the live server. Each accepted one was followed through preview, a real run and a table Output, and compared with
what was sent: numbers as doubles in cells, and digit for digit inside array cells. 128 were accepted and 18 refused with the earlier rows kept.
- **Numbers: no failure.** Lengths 1 to 100, exponents to both ends of what the parser takes (`1e2147483648`, `1e-2147483647`, 89 digits with
  `e2147483647`), `-0`, `0e999999999`, trailing zeros, padded exponents, and 60 rows of 200 random numbers each: all exact. One past each edge is a `400`.
- **Shapes: no failure.** Numeric names, duplicate keys, a 100,000-character name, nested arrays and arrays of objects as cells, 64 levels in five
  forms, 1,000 columns, 10,000 rows (also over 1,000 sparse columns), a 2 MiB body, and a `rootSelector` at a nested array, at an array of arrays (`422`) and at 64 levels.
- **Wide rows: nine failures,** all the same cause, all in Change Request 1.

**The digest compares what it claims.** Keys are sorted, so key order does not matter; a number is its exact scale and digits, so `1` and `1.0`
differ; strings and containers carry their length. Duplicate keys are gone before it: the parser keeps the last one, so both trees already agree.
**A harmless difference cannot refuse a good delivery:** Java prints a `BigDecimal` so that parsing it gives the same digits and scale, `-0` is already `0`
when parsed, and the text is printed from the tree it is compared with. No body reached the `Unreadable` answer in my run.

**The `p + 14` bound is right.** Sign, digits, point, `E`, sign, and at most 10 exponent digits (the largest possible is about 2,147,483,747). A number with an
exponent cannot have 100 digits, so the setting has a little room to spare.

**The reservation.** The number price is counted without allocating and skips strings. The bound for any 2 MiB body (319.5 MiB) is under both the
384 MiB budget and the pool, so the densest delivery can always be granted; alone, it was stored. 42 densest deliveries, six at a time, were
all `200`, and an ordinary one right after was too. The new `Unreadable` answer takes the same return path as the others, so it releases. I did not
measure the heap peaks again; the figures in `measurements.md` are the executor's.

**The merge with HEL-2265.** No file is shared and there was no conflict. I deleted a pipeline while twelve deliveries to its source were arriving: the
delete was `204`, all twelve were `200`, no debounce row or saved rows of that pipeline were left, the source's other pipeline stayed armed, and
the delivery was marked armed. The delete locks the pipeline row first and arming takes no lock on it while holding its own, so I see no deadlock.

| Gate, run by me on this commit | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `*Webhook*`, `api.routes.sources`, `services.sources` | 1,321 passed |
| `services.pipelines`, `infrastructure.persistence.pipelines` | 1,431 passed |
| `domain.engine` | 2,168 passed |
| e2e `hel604-webhook-source` | 4 passed |

PR CI on this head: when I finished, one backend leg and most e2e legs were still running and nothing had failed. V170 is still free.

### Phase 3: UI Review — PASS
No frontend file changed. The `hel604` e2e passes. Servers are stopped, test users deleted, and the server log held no token.

### Overall: FAIL

### Change Requests

1. **A row too wide for a run is accepted, and every run then fails.** `RunLimits.MaxRowRenderChars` refuses a finished row over 2,000,000
   characters as JSON. Ingest does not check it. Flattening repeats the parent's name on every column, so the body need not be large:

   | Body | Delivery | Preview | Run |
   | --- | --- | --- | --- |
   | 10,208 bytes: one parent name of 2,210 characters over 900 fields | 200 | 200 | 200 |
   | **10,398 bytes:** the same with 2,400 characters | **200** | 200 | **422** |
   | 2 MiB in one row: one string, or one array of numbers | **200** | 200 | **422** |

   The earlier rows are gone, the Output keeps showing the old ones, and each delivery's auto-run would fail the same way. The skeptic noted the
   2 MiB case in round 3 as minor. It counts now because the spec added since then promises a run, and because 10 KB is enough. In its favour:
   the run's error says clearly what is wrong, nothing leaks, and a name over 2,000 characters is unlikely in practice.

   **Recommended fix, at ingest** (`WebhookPayloadReader`, after `schemaOf`): refuse with a fixed `422` when any row, flattened as the engine does
   it (`PipelineRowJson.jsRowToRow(row, mapPaths)`; `detectColumns` already returns `mapPaths`), gives `RunLimits.rowTooWide(JsonTextLength.ofRow(...))`.
   Check one row at a time so only one flattened row is held, and confirm the reservation still covers the peak for a single 2 MiB row.
   - Tests, red first: the 10 KB body above and one 2 MiB string are `422` with the earlier rows still previewing; a row just under the limit is `200`
     and runs.
   - Name the limit in the spec's bounds list and in the api-contract skill.

   **Smaller alternative:** keep the behaviour and correct the text in the spec, design and skill, to say that a run may still refuse a row wider than
   2,000,000 characters, as it does for every source kind. That makes the promise true but leaves this member of the class open, so it is the
   owner's or driver's choice, not mine.

### Non-blocking Suggestions
None.

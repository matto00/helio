## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed `8762640dfd44b832bf049fd45d7fa17282b51b05` (PR #1584) against live base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034`, still the tip of
`origin/main`. V170 is still free there.

The U+FFFF fix is right. One more defect of the same class remains: a long number is accepted, replaces the good rows, and cannot be read back.

### The defect: a number that is stored longer than it was sent

`compactPrint` writes a number in canonical form, which can be longer than the text sent: `111...1e9` (97 characters) becomes `1.11...1E+103` (101).
spray refuses any number over 100 characters. `WebhookPayloadReader.parse` applies that to the text sent, but the engine applies it
again to the stored text (`EnginePreReadOps.scala`, `parsePre`, `JsonParser(_)` with default settings).

Sent to a source that held one good row, with a pipeline and a table Output on it:

| Body | Delivery | Preview | Run |
| --- | --- | --- | --- |
| 95 digits, no exponent (control) | 200 | 200 | 200 |
| `[{"v":<95 digits>e9}]` | 200, the earlier row is gone | 500 "Internal server error" | 422 "Pipeline execution failed" |
| `[{"v":<95 digits>e-99}]` | 200 | 500 | 422 |
| the same number nested in an array inside an object, beside a good row | 200 | 500 | 422 |
| the next good delivery | 200 | 200 | 200 |

- **Reproduced** in three separate runs, on three sources. The server log names the cause: `Number too long: ... had 101 characters which is more than
  the allowed limit maxNumberCharacters = 100`.
- **How likely.** It takes a number with about 90 or more significant digits AND an exponent. That is rare, but the sender is a system the
  owner does not control, and one such number makes every row unreadable until the next delivery.
- **The only number fault I found.** 2.6 million random numbers of up to 100 characters, including exponents near the 32-bit limit, went through the same
  print-and-parse (`BigDecimal`, on its own): 12,429 came out over 100 characters, and nothing else failed.
- It breaks the same two spec lines as U+FFFF did: "replaces the rows whole or changes nothing", and "preview and a pipeline run read exactly the one row".
- **The repo already knows this trap.** `NodeSnapshotRepository.listRowsJsonParserSettings` reads its stored rows with `withMaxNumberCharacters(400)`.

Evidence (main checkout, `.concertino/runs/HEL-604/evidence/.concertino-sk3/`): `longnum-repro.py.txt`, `longnum-repro.txt`, `longnum-dark.png`, `longnum-light.png`.

### What I verified (with evidence)

Live server on 6036/8943, database `helio_hel604`, `webhookSource=owner` for my run only. Scripts and raw output are in the lane scratch folder, `skfinal3/`.

**46 bodies taken through delivery, preview, a real run and a table Output.** Apart from the long number and the wide rows in note 1, every
accepted body could be read in all three, and after every refusal preview and run still worked.
- Duplicate keys: the last one wins. `a.b` beside `{"a":{"b":..}}` gives one column, the same one whichever order they are sent in.
- Empty, whitespace, quote and `__proto__` names, empty objects and arrays, all-null, mixed types and emoji all come through.
- Limits. Accepted at the limit: 64 levels (objects and arrays), 10,000 rows, 1,000 columns, 2 MiB. Refused one past it: `400`, `422`, `422`, `413`.
- A 100,000-character column name works end to end. A byte order mark is a `400`.

**Random bodies.** 560 deliveries of random nested rows, previewed and compared with a separate flattener I wrote: 0 differences.

**Dense bodies.** Five shapes built for the most values or keys per byte, at six sizes from 15% to 100% of 2 MiB: all 30 accepted and previewed, so I
found no accepted delivery that is then refused as "busy" for its own size. A seventh, smaller size only hit my test user's preview rate limit and shows nothing.

**The commit since round 2.** Only `WebhookPayloadReader.scala` changed in the product code. The raw check runs before the parser and the escaped one in the
walk of the rows, both as the fixed `422`. The live spec, the design and the api-contract skill name the character.

**UI.** No frontend file changed since round 2. The source page looked right in dark and light at 1280 px. The failed preview shows only
"Internal server error". The other console error is the usual `401` before sign-in.

**Gates I ran.** `testOnly *Webhook* *V170*`: 105 passed, 0 failed, 17 suites. I did not run jest, lint, e2e or the rest of the backend suite. PR CI on this head
had no failure when I looked, but 17 checks were still pending.

I did not repeat the token, password-reset, timing and run-budget work of rounds 1 and 2; nothing in that code changed since round 2. The server log
held no `helio_whk_` text. Servers are stopped, and my 48 test users and their rows are deleted.

### Verdict: REFUTE

### Change Requests
1. **Make every accepted number readable from the stored text.** In `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala`, the
   `WebhookRows` case of `parsePre` should parse with a number limit above anything the reader can store, as
   `NodeSnapshotRepository` does with 400. Define that setting next to the ingest limit it must exceed, so the two cannot drift apart.
   Refusing the number at ingest also works, but turns away data that is valid and readable.
   - Tests, red first: a delivery with `<95 digits>e9`, one with `<95 digits>e-99`, and one with such a number nested in an array, each
     previewed and run.
   - Extend the round-trip test in `WebhookPayloadReaderSpec` to numbers, and have it read the stored text with the engine's own
     settings, not a default parser. That test is what should have caught this.

### Non-blocking notes
1. **MINOR:** one row wider than 2,000,000 characters is accepted and previews, but a run refuses it with a clear `422` ("a finished row would be ...
   characters wide"). It is the run limit every source kind has. Only a single row that nearly fills the 2 MiB, or a long list of numbers that
   grows when stored, can reach it. A line in the docs would do.
2. **MINOR, in code shared with REST sources:** a number too large for a double (`1e400`) shows as null in preview, with no warning. Run numbers are doubles by an existing spec rule.
3. `WebhookIngestBoundsSpec`: the comment evaluation-6 named ("is already a 400") is still wrong; fix it while this file is open.

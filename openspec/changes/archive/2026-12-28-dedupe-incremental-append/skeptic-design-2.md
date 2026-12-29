## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `556bfecd2b75a524dd03349f102b911e203a7db8` (plan uncommitted; `origin/main` is the same commit after a fetch). The owner's three answers are treated as settled.

### What I verified (with evidence)

Read in full: ticket, proposal, design, tasks, five spec deltas, `skeptic-design-1.md` (via `prior-reports.sh`, `READY count=1`), and the code named below.

- **Append and refusals.** `DataSourceWebhookStoreOps.storeWebhookDelivery`: source lock, credential, plan re-check, then write; a refusal goes through `Undo`. An empty delivery is handled before `appendRows`. D5 fits all of it.
- **D7's marker.** Stored rows change only in `replaceRows` and `appendRows`, both of which insert a payload; D6 rewrites only inside an append that inserts one. `last` always keeps at least one incoming row, so the newest payload is
  never the one that disappears, and `lastDelivery` (newest `seq`) stays right.
- **D11's signed rule.** `WebhookCredential.SigningSecret.claim` writes `last_result = 'stored'` and `last_result_at` with the delivery's own time, for an empty delivery too. A repeat goes the same way, so `lastResult.at == lastUnchangedAt` picks out exactly the
  delivery that added nothing. In the order stored, repeat, empty, the third time differs, so the page says "no rows".
- **D11's token rule.** `WebhookDeliverySection` reads only `lastDelivery` (newest payload) and a token source has no result, as the design says.
- **D6's floor.** `WebhookIngestService.held` calls `toParse` before `attempt` reads the plan; `admitted.config` is the stored config text, so the floor can be decided there. A key set later is seen in the plan, or under the lock as `Changed`, which
  goes through `attempt` again; claiming the difference there closes the race.
- **D6's price.** `StoredRowsPrice.heapBytes(text, n) = textClaim(text) + 2 * n`, so `heap_bytes - textClaim(old)` is the repeated-name share, which cannot grow when rows go. NULL falls back to `byteCount * 128`, as said.
- **D7, switch and key together.** `priceStoredDelivery` answers a `shape` with its map paths; `writeWebhookMode` already writes price, shape and config in one transaction under the marker.
- **D8's numbers.** 10,000 / 30 / 60 = 5.56 h; 10,000 / 1,440 = 6.9 days. **D6's load:** 16 MiB x 30 = 480 MiB. **"What it costs today":** 87 MiB of WAL and 441 ms of parsing are in HEL-606 `measurements.md`.
- **V176** is free (last on `origin/main` is V175). Constant defaults, RLS as V170 and V172.
- **Specs.** `openspec validate dedupe-incremental-append --strict` (1.x CLI): valid. All eight MODIFIED requirement titles exist once in the current specs.
- **Existing texts and tests.** `WEBHOOK_REPEAT_NOTE` and the two `repeatNote` texts are the only "added twice" texts in the frontend, plus the README's sync mode paragraph; 4.1 and 5.2 cover them.

### Stated selection criterion

"**D6. Rows are really taken out**, not marked. [...] So the read, the trim, the counts and the preview need no change, and a replaced row uses none of the three limits, exactly." and, for marking, "That writes far less, but the read, the counts, the preview and
the trim must then all know about marks; it is not built unless the measurement asks for it." (D6)
"Hashes sit on the payload row, not in a table of keys: RLS, deletion, the trim and "goes with its rows" then hold without new code, and the check reads what the trim's scan already walks." (D3)

### Prior change requests

- skeptic-design-1.md #1: "D11, D12: for the user's own system the page would promise something false, and the user is never told how to use the setting." Required: "a token-source text for "skip on" that names the header and says what happens to a delivery without it;
  where it is shown (the setting's hint, and the example request while the setting is on); the matching sentence in the "Form and page say what a repeat does" requirement; a jest row in 4.1."
  - text naming the header: RESOLVED (D11 table, row "any | on, own system").
  - where shown: RESOLVED (D11, "The setting's hint for an own system names the header [...] and the example request shows the header while the setting is on").
  - spec sentence: RESOLVED (`incremental-append-dedupe`, "For the user's own system they SHALL say [...]", with a scenario).
  - jest row: RESOLVED (4.1 "every row for the three senders"; 4.3 for hint and example).
- skeptic-design-1.md #2: "D11's "nothing new" rule contradicts the plan's own spec." Required: "for a signed source, "nothing new" when `lastUnchangedAt === lastResult.at`; state the rule for a token source separately [...]; say what is shown once the settings are off again and `dedupe` is no longer sent [...]. Test the T1, T2, T3 order."
  - signed rule: RESOLVED (D11; checked against `claim`). Token rule: RESOLVED (D11). Settings off again: RESOLVED (`dedupe` is still sent while `lastUnchangedAt` is set; also in the spec). Test: RESOLVED (4.3).
- skeptic-design-1.md #3: "D6's load claim and its bar do not fit each other." Required: "correct the sentence with these numbers; add to the bar (a) this ordinary case [...] with a time limit of its own [...], and (b) a stated limit for WAL and table growth per 100 deliveries, past which you also stop and tell the driver [...]; name the worst cases to be measured in 6.1 [...]. If the bar is missed, the alternative to bring back is the one D6 rejects, so say in one line what it would be."
  - sentence: RESOLVED (D6 "Cost", 480 against 60 MiB, "it takes no large upload to cause it"). Ordinary case: RESOLVED (150 ms, a row of its own). WAL and growth limits: RESOLVED (table, "Past any cell: stop and tell the driver").
    Worst cases: RESOLVED (rows 3 and 4; 6.1 "every row"; each batch one statement). Alternative: RESOLVED (D6, marked rows cut late).
- skeptic-design-1.md #4: "D6's memory reservation cannot be taken as written." Required: "say what decides the floor, and close the race. [...] Add the case to 2.4 or 3.1."
  - RESOLVED (D6 "Memory": admission config decides, the difference is claimed without waiting before the write, else busy; 3.1 has the case).
- skeptic-design-1.md #5: "D7 does not cover the switch and the key in one PATCH". Required: "say that in this case the rows are hashed under the shape the switch computes (`priceStoredDelivery`'s facts), written in the same transaction; add a test with a map path as key column. Say too that a switch to `replace` clears `row_keys` and the remembered ids, as removing the settings does."
  - hashing: RESOLVED (D7, last paragraph but one sentence). Test: RESOLVED (3.2). Clearing: RESOLVED (D1; 3.2).
- skeptic-design-1.md #6: "D8's statement about GitHub is wrong." Required: "correct D8, and list in 5.2 that the README's "Replays" paragraph keeps saying that the setting recognises the sender's own repeats, not a replay by someone who captured a GitHub request."
  - D8: RESOLVED ("Who can get PAST the setting"). README: RESOLVED (5.2; the paragraph exists at `connectors/README.md:62`). The spec also forbids any text that presents the setting as such protection.

The round 1 notes (conflict target, confirmation text, "still stored", old-instance edits, NULL `heap_bytes`, unreadable numbers, blanks) are all taken up in D5, D1, D11, Risks, D6, D2 and D12.

### Criterion drift

Unchanged: rows cut rather than marked, because reads, trim, counts and preview then need no change. The former side argument ("marked rows would push live rows out at the size limits") was replaced by the more exact one that all four readers would have to know about marks, and the
alternative is now named with the condition for taking it: `refinement`. Every argument from round 1 is answered under it.

### Verdict: CONFIRM

### Non-blocking notes

- D7 says of a switch with a key "There is no stored shape yet". That is so only for a source without a state row. A source that went `incremental`, `replace`, `incremental` with no delivery in between still has its state and several payloads (`price` skips it when `marker.hasState`): use the stored
  shape there. A case in 3.2 is cheap.
- `repeated_deliveries` and `deliveries_without_id` have no stated restart. After off and on again the page would show the old counts beside a new "recognised since" time. Setting them to 0 when the setting is turned on would match the row counters.
- `rows_without_key` keeps counting after its rows were dropped, so word it as rows received ("3 rows had no key"), not as rows stored.
- D6's worst case still allows 30 s of lock and work a minute for one source on the one production CPU. That is a stated stop line, not a target: if 6.1 comes near it, tell the driver even though no cell is passed.
- `PageHold` has no way to add to a parse claim; the extra claim of D6 must be given back in `releaseAll` too, including when the write throws.

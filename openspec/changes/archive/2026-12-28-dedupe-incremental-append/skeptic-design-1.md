## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `556bfecd2b75a524dd03349f102b911e203a7db8` (plan uncommitted). `prior-reports.sh`: `READY count=0`. The owner's three answers are treated as settled.

### What I verified (with evidence)

Read in full: ticket, proposal, design, tasks, five spec deltas, and the code they rest on.

- **Append transaction.** `DataSourceWebhookStoreOps.storeWebhookDelivery` locks the source row, claims the credential, re-reads the plan, then writes; a refusal goes through `Undo` and rolls everything
  back. So D5's "a later refusal rolls the id back" and "two deliveries at once store one row" hold.
- **Order insert, take out, trim** (D5.3). `trim` counts `row_count - skipped_rows`, `byte_count` and `heap_bytes` of what is stored, so a replaced row really uses no limit and pushes nothing out.
- **D10's deadlock is real.** `markWebhookRunArmed` updates many payload rows with no source lock and no order. Source lock first agrees with the order `users`, source, credential, payloads. A replaced
  payload that is never armed is covered by the newer payload's arming (`p.seq <= armed.seq`) and by `unarmedWebhookDeliveries` (newest unarmed).
- **D7's marker.** The only writers of stored rows are `replaceRows` and `appendRows`, both of which insert a payload; the arming changes `run_armed` only. "Every change of stored rows comes with a new
  newest payload" is true, and overlaying the patch in the same try closes the lost-update case.
- **D2 against the step.** `DedupeStep.dedupeKey` uses `row.getOrElse(k, null)`; `jsValueToAny` gives `Double`, text, boolean, and `compactPrint` for arrays and maps. The two named differences are the ones I find. Probe:
  `stripTrailingZeros` is safe on the exponents that can be read back, and all zeros become `0`.
- **Keep=last keeps its own place**: matches the step (`groupOfRow(idx).last == idx`).
- **V176** is free on `origin/main` (last is V175) and on every local and remote ref. Constant defaults, no rewrite. RLS follows V170.
- **Runs read one statement** (`readStoredWebhookRows`), so a replacement is seen whole or not at all.
- **Acceptance criteria**: 1, 3, 4, 5, 6 have tasks; the "default: cursor column" half of 2 is openly not met and explained.

### Stated selection criterion

"Rows are really taken out, not marked. [...] So the read, the trim, the counts and the preview need no change, and a replaced row uses none of the three limits, exactly." and "A mark with a later clean-up would
write less, but marked rows would push live rows out at the size limits." (D6)
"Hashes sit on the payload row, not in a table of keys: RLS, deletion, the trim and "goes with its rows" then hold without new code, and the check reads what the trim's scan already walks." (D3)

### Verdict: REFUTE

The structure (hash per row, one pure decision, rows cut under the source lock, ids in their own table) is sound. Six points need a change in the artifacts first; none needs a new approach.

### Change Requests

1. **D11, D12: for the user's own system the page would promise something false, and the user is never told how to use the setting.** The row "any | on" says "it is skipped". For a token source that is true only
   when the sender puts an `Idempotency-Key` header on the request; without one the delivery is stored again (or goes by the key). Nothing in D11, D12, the specs or the tasks makes the form or page name that header: it
   appears only in D8 and in the spec's server rule. The example request (`exampleRequest.ts`) does not show it either. Without this AC 4 cannot be used on a token source except by reading the docs.
   Required: a token-source text for "skip on" that names the header and says what happens to a delivery without it; where it is shown (the setting's hint, and the example request while the setting is on); the matching sentence in
   the "Form and page say what a repeat does" requirement; a jest row in 4.1.

2. **D11's "nothing new" rule contradicts the plan's own spec.** Design: shown "when `lastUnchangedAt` is newer than the last stored delivery". Take: stored at T1, repeat at T2, empty delivery at T3. T2 > T1, so the page says "Received,
   nothing new to add" for a delivery that `webhook-ingest-source` says "SHALL be shown as received with no rows". `SignedDeliveryDetails.resultText` already matches exactly (`lastDelivery.receivedAt === lastResult.at`).
   Required: for a signed source, "nothing new" when `lastUnchangedAt === lastResult.at`; state the rule for a token source separately (it has no `lastResult`; say what its "Last delivery" line shows and when); say what
   is shown once the settings are off again and `dedupe` is no longer sent (today's text would then say "no rows"). Test the T1, T2, T3 order.

3. **D6's load claim and its bar do not fit each other.** "One full delivery already writes 2 MiB [...] so this is at most a few times today's worst" compares with a sender that uploads 2 MiB. Here the trigger is a small body: eight
   payloads of 2 MiB (text cap 16 MiB) and a delivery of eight small rows, one key from each, rewrites 16 MiB, and can do so again with the next eight keys. At 30 a minute that is about 480 MiB of text a minute against 60 today, and
   the bar of 1.5 s under the lock allows 45 s of work in each minute of the one production CPU for one source, against about 14 s today (441 ms parse plus 28 ms append, HEL-606 `measurements.md`).
   The ordinary use of the owner's default is the same pattern: load a few thousand orders in one delivery, then one "order updated" event at a time, each rewriting a payload of up to 2 MiB.
   Required: correct the sentence with these numbers; add to the bar (a) this ordinary case, bulk load then single updates, with a time limit of its own ("typical one-event append at most 50 ms" does not say which store it means), and
   (b) a stated limit for WAL and table growth per 100 deliveries, past which you also stop and tell the driver, since only time stops you now; name the worst cases to be measured in 6.1: few large payloads as above, and thousands of two- or three-row
   payloads that are each rewritten (thousands of UPDATEs unless they are sent as one statement). If the bar is missed, the alternative to bring back is the one D6 rejects, so say in one line what it would be.

4. **D6's memory reservation cannot be taken as written.** `WebhookIngestService.held` calls `hold.toParse(estimate)` BEFORE `attempt` reads the plan, and a `Changed` redo runs under the SAME reservation (HEL-606 D3). "A delivery to a source that
   keeps the newest reserves at least 16 MiB" therefore needs a fact that is not known yet, or one from `admitted.config`, which is stale if the key was set after admission; that delivery then does the rewrite with only its small body reserved.
   Required: say what decides the floor, and close the race. The simplest is a floor for every delivery whose admitted config is `incremental`, and, when the plan under which it would write needs the floor and it was not reserved, a `Busy` answer or a fresh claim. Add the case to 2.4 or 3.1.

5. **D7 does not cover the switch and the key in one PATCH**, which D1 allows ("any of `syncMode`, `rowKey`"). A `replace` source with rows has no state row, so "hash one delivery at a time under the stored shape" has no shape to use; with an
   empty one a nested object that the switch's own classification makes a MAP column is read as separate columns, its keys differ from those of later deliveries, and duplicates come in silently.
   Required: say that in this case the rows are hashed under the shape the switch computes (`priceStoredDelivery`'s facts), written in the same transaction; add a test with a map path as key column.
   Say too that a switch to `replace` clears `row_keys` and the remembered ids, as removing the settings does.

6. **D8's statement about GitHub is wrong.** Sending a captured request under another id does not "only matter for a random GUID guessed before GitHub uses it". It also gets past the skip setting: the replay has an id
   the source does not know, so with "newest" it puts the old row back, and with no key it is added again. The risk is not new (README "Replays"), but the plan would record that the setting covers it, and D11 says "To prevent that, turn on Skip repeated deliveries".
   Required: correct D8, and list in 5.2 that the README's "Replays" paragraph keeps saying that the setting recognises the sender's own repeats, not a replay by someone who captured a GitHub request. The page text can stay: it speaks of retries.

### Non-blocking notes

- D5.1: name the conflict target, `ON CONFLICT (data_source_id, id_hash) DO NOTHING`. Without one a clash on `UNIQUE (data_source_id, n)` would also read as "repeat", and a real delivery would be left out.
- The switch to `replace` removes the key and the setting. The confirmation (`confirmText`) speaks only of rows, and none is shown when no row is stored. Say there that the settings go too.
- "its rows are left out, because their keys are already stored" stops being true once the cap has dropped those rows: the retry then comes in as the newest. "If its rows are still stored" would cover it.
- Risks, "An old instance's switch to `replace` leaves the settings in the config": it does not. `WebhookConfigCodec.encode` writes three known keys, so any config PATCH on an old instance removes the settings and leaves `row_keys` and ids. Harmless, since setting a key hashes everything again and the flag is off, but turning the setting on should start from an empty id list.
- D6: say what a rewritten payload with NULL `heap_bytes` gets (leave it NULL; `byte_count * 128` then follows the smaller text).
- 1.2: `BigDecimal("10E2147483647").stripTrailingZeros()` gives a text that cannot be read back. Such a body is refused as `Unreadable` today; compute the hashes so that it still is a `422`, not an exception answered `503`.
- D12: say whether blanks around a line in the column text area are cut; a name may begin or end with one. The count of rows without a key catches the mistake.

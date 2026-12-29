# HEL-609: Dedupe on incremental append

## Description

(The ticket's current text, as the driver fetched it from Linear on 2026-12-28; last updated 2026-12-29T00:50:31Z.)

Incremental append (HEL-606) is at-least-once: a retried sync or an overlapping watermark window (`cursor >= :watermark`) or a webhook redelivery can append
duplicate rows. This ticket adds dedupe on append so the row store doesn't accumulate duplicates. There is already a dedupe pipeline op (HEL-382). It dedupes
downstream at transform time, while this handles dedupe at ingest/append time for the source row store.

HEL-606 shipped incremental mode for webhook sources only. SQL and REST syncing follow in HEL-2279 and HEL-2280.

## Scope

- A dedupe key config on incremental sources: one or more key columns identifying row identity. On append, a row whose key is already stored is left out, or
  replaces the stored one.
- Efficient existence check against the existing row store (index/set on the key), so that append stays bounded, not O(n·m).
- Coordinate with the HEL-382 dedupe pipeline op: document when to dedupe at ingest (this ticket) and when in the pipeline (HEL-382), and keep the key
  semantics consistent so users aren't surprised.
- Handle webhook redelivery (idempotency key from the payload or header) as a dedupe key source where available.

## Owner decisions (2026-12-28)

- Same key: people choose "Keep the newest row" or "Keep the first row". The form starts on newest.
- The same delivery sent twice: a setting, off at first.
- A row with no value in the key column: add it and count it.
- Two acceptance lines moved to HEL-2279 and HEL-2280, because no SQL or REST sync exists yet: a real overlapping re-sync adds no duplicates, and the key
  defaults to the cursor column.

The ticket's one comment, written by the driver agent (2026-12-29T00:50:32Z): the owner answered by form on 2026-12-28: "Yes, move them (Recommended)" = "I
update the three tickets before the PR. HEL-609 can merge now, and the two lines must be met there instead."

## Acceptance Criteria

1. Webhook deliveries whose rows overlap with stored rows do not create duplicates on a source with a key, for both choices. The store parts can be reused by
   HEL-2279 and HEL-2280.
2. The dedupe key is configurable. The first-or-newest semantics are documented and tested.
3. The existence check is bounded (no full rescan per row), verified by a test with a non-trivial row count.
4. Webhook redelivery with the same idempotency key is deduped when the setting is on.
5. Tests for webhook redelivery and key configuration.
6. Backward-compatible: replace-mode sources and non-deduped incremental sources are unaffected.

## Out of Scope

- The incremental fetch/watermark mechanics (HEL-606, HEL-2279, HEL-2280).
- The in-pipeline dedupe transform op itself (HEL-382, only coordination here).

## Dependencies

- Blocked by HEL-606 (incremental sync model). Related to HEL-382 (dedupe pipeline op, the downstream analog).

## Not on the ticket: what the driver added for this run

- Off by default; `replace` mode and sources without a key behave as today. Nothing is left out silently: the user sees how many rows were left out.
- No feature flag change, no change to the 10,000-row cap, migration V176 only.
- With "newest" and the skip setting off, form and page say in one sentence that a repeat can put an older state back and point to the setting, without switching it on
  or blocking the combination. "Added twice" is only said without a key. The page says what happens to deliveries stored before the setting was on. HEL-2271's text about
  Stripe retries stays true in both positions. Two different large numbers are never one key.
- Write cost, a driver ruling of 2026-12-28 (not the owner's), `accept-measured-cost`, on four conditions: (1) the plan's limits are corrected to what was measured, with the
  old ones and the reason beside them; (2) the PR text and the contract docs state the worst case plainly; (3) the memory reservation covers the measured peak plus a named
  margin, and deliveries at the same moment stay within the pool or get the existing busy answer, tested; (4) a source without a key, or with "keep the first row", pays
  none of it, measured.

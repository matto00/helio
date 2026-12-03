# Measurements (HEL-1012 task 1.1, design D4)

Spec: `backend/src/test/scala/com/helio/domain/connectors/LargeReadHeapSpec.scala`, run once with `sbt -J-Xmx3g testOnly ...` (single repeat; JVM peaks swing by tens of MB between runs).
Method: double-GC used-heap reading before anything is built; body ByteString, decoded String, parsed AST and row Vector held by explicit reference; reading = max over a background after-GC sampler running during `utf8String.parseJson` plus one boundary sample, minus the "before" reading. "post-release" holds only what the read returns (rows after `take(25000)`). MB = 1,048,576 bytes.

```
S1 16MiB sleeper-shaped single document          in-permit     82.4 MB  post-release     64.4 MB  body 16 MiB (16777801 B), 12906 rows, kept 12906
S2 16MiB of 25000 flat objects                   in-permit     78.5 MB  post-release     62.5 MB  body 15 MiB (16550001 B), 25000 rows, kept 25000
S5a 16MiB array of tiny objects                  in-permit    429.3 MB  post-release    411.3 MB  body 16 MiB (16777217 B), 2097152 rows, kept 25000
S5b 16MiB array of one-digit numbers             in-permit    649.3 MB  post-release    631.3 MB  body 16 MiB (16777217 B), 8388608 rows, kept 25000
S5a@8MiB array of tiny objects (today)           in-permit    216.7 MB  post-release    206.7 MB  body 8 MiB (8388609 B), 1048576 rows, kept 25000
S5b@8MiB array of one-digit numbers (today)      in-permit    326.7 MB  post-release    316.7 MB  body 8 MiB (8388609 B), 4194304 rows, kept 25000
S3 paged 25000 rows, 8MiB pages                  in-permit    113.9 MB  post-release     90.0 MB  4 pages of ~8 MiB, 25000 rows
S7 paged 25000 rows, 16MiB pages                 in-permit    137.8 MB  post-release     89.9 MB  2 pages of ~16 MiB, 25000 rows
S4 sql 25000 rows x 10 cols                      in-permit     43.4 MB  post-release     43.4 MB  25001 rows x 10 columns x 20 chars
```

## D4 decision rule

inPermit = max(S1, S2, S5@16 MiB, S7) = 649.3 MB (S5b, 16 MiB array of one-digit numbers; S5a tiny objects 429.3 MB), far above 192 MB. The rule says STOP.

- S1 82.4, S2 78.5, S7 137.8 are all within 192 MB, and S3 (113.9) and S4 (43.4) are within it: the row ceiling at the default body limit is safe. Only the maximal-node-density shape S5 breaks it.
- S5 at today's 8 MiB, unpermitted baseline: 216.7 MB (tiny objects) and 326.7 MB (one-digit numbers) already exceed 192 MB. The exposure pre-exists this change; a 16 MiB ceiling roughly doubles it (429 / 649 MB, which against the 768 MB prod heap is 56% / 85%).
- Honest note: S5 is adversarial (a hostile or odd upstream, node density ~2 bytes/node), not the Sleeper case (S1, 82 MB for 16 MiB).
- SQL (S4) per-value width is unbounded today; S4 is a declared representative shape (20-char strings), not a worst case.

---

# Cycle 2: D11 value-count budget and the retained-heap probe (owner ruling 2026-12-02)

## Retained-heap probe (owner item 2)

Question: is the 400-630 MB still held "post-release" in the first run (S5a 411 MB, S5b 631 MB with 25,000 rows kept) a retention defect in
production code or an artefact of the spec?

Probe: the same spec, restructured so the read (body, decoded String, AST, row Vector, accumulator) lives in its own method and only the
`take(25000)` result is returned to the caller, which then samples after a double GC. Everything else identical (same generator, same sampler).

Result: post-release for the same dense reads (S5a@8 MiB / S5b@8 MiB, no scan, 25,000 rows kept) fell from 206.7 / 316.7 MB to 4.7 / 1.8 MB, and the
S5 shapes at the budget to 1.6-4.7 MB. A 25,000-row `take` of tiny values is a few MB: that is what is retained.

Conclusion: ARTEFACT OF THE SPEC. In the first version `held.bytes`/locals of the measuring frame (the `Held` holder, the ByteString and the
generator tuple) were still live in the calling frame at the post-release sample, so the "post-release" figure was really a second in-permit
reading. There is no retention defect in production code: the production read returns `all.take(maxRows)` out of a closure and keeps no other reference
(`RestApiConnectorDriver.fetch`), and `Vector.take` does not hold the dropped elements (4.7 MB measured). The first-run post-release column is superseded;
the in-permit column of the first run was not affected and is reproduced here (S1 82.4 -> 82.5, S5a@8 216.7 -> 216.8, S5b@8 326.7 -> 326.9).
The 90 MB post-release of S3/S7 is the 25,000 retained 1.3 KB Sleeper-shaped rows themselves (about 3.6 KB each live), which the run holds as the
source frame; `RunLimits` prices the source frame by cells (25,000 rows x about 20 cells = 500k live cells of its 2.6M budget).

## The value-count scan (`JsonValueScan`)

A byte scan over the held body through one fixed 8 KiB buffer: no String decode, no AST, O(1) extra heap. An object key is not counted; a string is
counted when the next significant byte is not `:`. The over-budget shapes below were refused by the scan WITHOUT being parsed: their in-permit
reading (18.0 MB) is the held 16 MiB body plus the sampler, i.e. the scan's own heap is about 0.

## Chosen budget: `MaxJsonValues = 750,000`; `LargeReadPermits = 1`

Final run (`HELIO_HEAP_EVIDENCE_PATH` report, `evidence/large-read-heap-final.txt`):

```
S1 16MiB sleeper-shaped single document          in-permit     82.5 MB  post-release     46.4 MB  body 16384 KiB, 12906 elements, values counted 271027, kept 12906
S2 16MiB of 25000 flat objects                   in-permit     78.6 MB  post-release     46.6 MB  body 16162 KiB, 25000 elements, values counted 250001, kept 25000
S5a 16MiB tiny objects (over budget)             in-permit     18.0 MB  post-release      0.0 MB  body 16384 KiB, 2097152 elements, values counted 750001, REFUSED by scan (never parsed)
S5b 16MiB one-digit numbers (over budget)        in-permit     18.0 MB  post-release      0.0 MB  body 16384 KiB, 8388608 elements, values counted 750001, REFUSED by scan (never parsed)
S5a-budget tiny objects at budget                in-permit     78.5 MB  post-release      4.7 MB  body 2929 KiB, 374999 elements, values counted 749999, kept 25000
S5b-budget one-digit numbers at budget           in-permit     59.0 MB  post-release      1.8 MB  body 1464 KiB, 749999 elements, values counted 750000, kept 25000
S5d-budget 4-field objects at budget             in-permit    105.0 MB  post-release     16.2 MB  body 3808 KiB, 149999 elements, values counted 749996, kept 25000
S5e-budget 10-field objects at budget            in-permit    118.6 MB  post-release     39.1 MB  body 4128 KiB, 68181 elements, values counted 749992, kept 25000
S5f-budget short strings at budget               in-permit     57.2 MB  post-release      1.6 MB  body 2929 KiB, 749999 elements, values counted 750000, kept 25000
S5g-budget nested arrays at budget               in-permit     51.7 MB  post-release      3.2 MB  body 1464 KiB, 374999 elements, values counted 749999, kept 25000
S5a@8MiB tiny objects (today, no scan)           in-permit    216.8 MB  post-release      4.7 MB  body 8192 KiB, 1048576 elements, values counted -1, kept 25000
S5b@8MiB one-digit numbers (today, no scan)      in-permit    326.9 MB  post-release      1.8 MB  body 8192 KiB, 4194304 elements, values counted -1, kept 25000
S3 paged 25000 rows, 8MiB pages                  in-permit    105.9 MB  post-release     89.9 MB  4 pages of ~8 MiB, max values/page 135514, 25000 rows, kept 25000
S7 paged 25000 rows, 16MiB pages                 in-permit    121.9 MB  post-release     89.9 MB  2 pages of ~16 MiB, max values/page 271027, 25000 rows, kept 25000
S4 sql 25000 rows x 10 cols                      in-permit     43.4 MB  post-release     43.4 MB  25001 rows x 10 columns x 20 chars
```

- Value counts: S1 (the Sleeper-shaped 16 MiB document, 12,906 rows of about 21 values) = 271,027 values, admitted with 2.8x headroom; S2 = 250,001;
  S7's 16 MiB pages = 271,027 per page; the over-budget 16 MiB dense bodies hold 2.1M (tiny objects) to 8.4M (one-digit numbers) elements and are refused.
- Worst admitted dense shape at the budget: S5e (10-field objects, 749,992 values) = 118.6 MB; S5d 105.0; S5a 78.5; the paged S7 reads 121.9 MB.
  inPermit = max(S1 82.5, S2 78.6, S5 shapes at budget 118.6, S7 121.9) = 121.9 MB <= 192 MB. (A budget of 1,000,000 also fit: S5e 154.0 MB, but
  with less margin for shapes not measured, e.g. objects with many more fields; 750,000 keeps 2.8x headroom over S1.)
- `LargeReadPermits = max(1, min(4, floor(192 / 121.9))) = 1`.
- How the pool's 192 MB share combines with other peaks: a permit holder's in-permit peak happens during the source fetch, before that run's walk
  holds frames, but a second run of another pipeline on the same instance can be walking (RunLimits, 192 MB) while one permit holder fetches (121.9 MB),
  and a draft preview (192 MB, never reads a source) can run too: 192 + 122 + 192 = 506 MB worst case against the 768 MB heap. The three budgets can
  therefore coincide; the measured sum stays under the heap, which is why the pool is 1, not larger.
- Unscanned default-limit reads keep their pre-existing exposure (S5 at 8 MiB: 216.8 / 326.9 MB): out of scope (owner ruling 3), follow-up.

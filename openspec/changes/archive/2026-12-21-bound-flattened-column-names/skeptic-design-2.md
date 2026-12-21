## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD c4752535723f43631d372a0e052f1965a4f422f5 (planning artifacts uncommitted; no other change in `git status`; origin/main has nothing newer).

### What I verified (with evidence)

**Method.** I reused round 1's `out2` classes: the real code plus the hashed dedupe and a linear `splitCamel`, which stand for the planned end state. I added my own probes, `Conc2.scala` and `Wide.scala`, saved in `/home/matt/Development/helio/.concertino/runs/HEL-2205/evidence/`. `Conc2` parses, infers, prints the response JSON (name, displayName, type, nullable) and encodes it to UTF-8, N at once. It runs under `-Xmx1536m` with 256 MB of other live data held. This is task 3.4(i). Every admitted body costs 4,193,178 under D1 (limit 4,194,304), with one 4,000-character key over 1,064 fields.

**Round 1's change requests**

| CR | Status |
| -- | -- |
| 1. Limit chosen from the whole path at a stated concurrency | Partly resolved. The false "proportional" claim is gone, and 3.4 has a concurrency and a pass condition. The number fails that condition for a worse key than the one tested (change request 1 below) |
| 2. Hashed dedupe | Resolved (D5a, task 2.2, spec requirement). Re-measured: 80,000 fields in 86 ms |
| 3. Pass (a) can refuse alone | Resolved. D2, the spec delta ("either count") and task 3.2 agree. Re-ran the `a.b` collision: `Set(a.b)`, one leaf |

**Task 3.4(i), 16 inferences at once**

| Key | Body | Retained by one | Result |
| -- | -- | -- | -- |
| 4,000 CJK (the plan's shape) | 21 KB | 58 MB | 16 of 16 ok, 4 of 4 runs |
| 4,000 U+0001 | 34 KB | 106 MB | 16 of 16 ok, 4 of 4 runs |
| one CJK + 3,999 quotes | 18 KB | not measured | 16 of 16 ok, 3 of 3 runs |
| **one CJK + 3,999 U+0001** | **34 KB** | **164 MB** | **12 of 16 OutOfMemoryError, 4 of 4 runs; the same on 2 CPUs, 2 of 2** |

- The last key also fails at lower concurrency: 1 of 6 and 4 of 8 run out of memory. 4 at once pass.
- As row batches, the same key loses 1 to 5 of 16 in all 4 runs.
- Cause: spray-json prints a control character as six characters (`\u0001`). One non-Latin-1 character makes the whole string two bytes per character. So each counted character costs 12 bytes of text, for both the name and the display name.
- Lowering the plain limit: 3,145,728 fails (9 or 10 of 16), 2,097,152 fails (2 or 3 of 16), 1,048,576 passes 3 of 3, and 699,050 (one sixth of today's number) passes 3 of 3.

**Task 3.4(ii), one read, 64-character names, no other live data, `-Xmx1536m`**

| Shape | Body | Result |
| -- | -- | -- |
| 640,000 flat short names | 8.3 MB | ok |
| 640,000 under an ASCII prefix | 8.3 MB | ok |
| 640,000 under a CJK prefix | 8.3 MB | ok |
| **640,000 under one CJK + 55 U+0001** | **8.3 MB** | **OutOfMemoryError** |
| **400,000 under the same prefix** | **5.2 MB** | **OutOfMemoryError** |

These cost 0 under D1, so no choice of the limit alone fixes them.

**Other checks that hold**
- The caller list in D3 is complete (`git grep` over `backend/src/main/scala/com/helio`).
- SQL rows hold only scalars, so "a SQL source is never refused" is true.
- D3's and D4's refusal mapping matches `SourceReadLimits.isLimitError` and `SourceReadRefusal`.
- D7's reverse case and the empty top-level key are now stated and tested.

### Verdict: REFUTE

The approach is sound and two of round 1's three points are closed. The limit still does not meet its own pass condition. Task 3.4 as written would report a pass, because its CJK key is not the worst case.

### Change Requests

1. **Make the bound hold for keys whose characters expand in JSON** (design D1 and Risks; spec delta; tasks 2.1, 3.2, 3.4).
   - The plan chose 4,194,304 so that 16 inferences at the limit survive. With one CJK character and 3,999 control characters, 34 KB replies lose 12 of 16. 640,000 or 400,000 such names of 64 characters cost nothing and exhaust the heap in a single read.
   - Required: change what is counted, or the numbers, so that both (i) and (ii) pass for this key.
   - Suggested: count a control character (below U+0020) as 6 and every other character as 1, in the 64-character allowance too. That is measured by (i) passing at 699,050 plain characters. It should refuse the (ii) shapes, whose names weigh about 339 each (not run). Real keys hold no control characters, so AC3 and every figure in D1 stay as they are. Quotes and backslashes need no extra weight: measured above.
   - Lowering the plain limit alone is not enough. It has to go near 1,048,576, which starts to reach real replies at a raised row cap (about 42 excess characters per row at 25,000 rows), and it does not touch (ii).
   - State the rule in D1 and in the spec's cost definition. Correct "a batch's nested-name text is at most 4,194,304 + 64 x (names), whatever the keys are" to match it.

2. **Test 3.4 with the worst key, not only the CJK one** (task 3.4).
   - (i) must run the CJK key and a key of one CJK character followed by control characters, each at the limit as counted, as inferences and as row batches.
   - (ii) must include, beside ASCII, a CJK prefix and the CJK-plus-control prefix. If the new rule refuses that last shape, record the refusal, and measure the widest batch of that kind that is still admitted.
   - If the count is weighted, add a boundary case with control characters to 3.2 and a mutation to 3.5 (weight removed).

### Non-blocking notes

- The probe's `ActiveProcessorCount` was 4 (2 in the repeat). Production has 1 CPU. Record the CPU count used in `measurements.md`.
- The 8,192-byte-per-row REST claim and the rows pool do not see any of this, as Risks already says. No change asked.

## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD c4752535723f43631d372a0e052f1965a4f422f5 (planning artifacts uncommitted; origin/main has nothing newer).

### What I verified (with evidence)

**Method.** I wrote my own prototype of the D2 gate, with both passes and both totals (`Conc5.scala`, object `Gate`). It runs in front of the real flattening and inference code, which I diffed against the worktree: the only differences are the hashed dedupe and the linear `splitCamel` the plan asks for. Java 21, `-Xmx1536m`, 4 CPUs, one run per case unless stated. Source and raw output are in `/home/matt/Development/helio/.concertino/runs/HEL-2205/evidence/`: `Conc5.scala`, `skeptic4-*.txt`.

**Round 3's change requests**

| CR | Status |
| -- | -- |
| 1. Bound the text the allowance lets through | Resolved: second total in D1, D2, the spec and tasks 2.1, 3.2, 3.4, 3.5. The last depth level is covered |
| 2. Fix the 3.4(ii) shapes | Resolved: field count, capitals key and longest-name shape are named; the total is in the boundary and mutation tasks |

**Task 3.4's pass conditions, both rules together**

| Condition | Result |
| -- | -- |
| (i) 16 at once, 4,000-character key, 256 MB live; 5 key kinds, as schema and as rows | 16 of 16 ok in all 10 cases |
| (ii) round 3's failing shape (930,000 fields under a 59-character CJK parent) | refused |
| (ii) 930,000 fields, 18-character names, 4 key kinds, 256 MB live | all ok, at most 729 MB retained; flat twin ok |
| (ii) both limits reached at once (197,000 names of 85), 5 key kinds, 256 MB live | all ok, at most 432 MB |
| (iv) the real Sleeper dictionary (fetched once, 14,664,983 bytes) | accepted: distinct 10,848,794, repeated text 0 |
| (iii) 25,000 rows x 60 nested fields | accepted (distinct 2,400); added time -2% to 15% |

**A shape no earlier round tried.** 1,000 rows that share the same 930 names cost nothing under either total, but a run holds its own copy of every name in every row. One read completes with CJK, Cyrillic and capital keys, as engine rows plus JSON (at most 707 MB) and as schema (143 MB). The flat twin holds 285 MB. No new rule is needed.

**The plan against the code**
- `walk` visits no nested name that pass (a) misses: a literal dotted map path only takes names away from `walk`. So the distinct total covers everything `leaves` builds.
- `classify` returns early at `MaxDepth - 1` while `walk` still builds that level's names. D2 and task 3.5 handle this.
- Every `detectMapPaths` caller (three in `EngineSourceLoadOps`, `previewHead`, `inferFromObjects`) is covered by D3. `JsonDocumentRows` (HEL-578, new on main) selects rows and does not flatten.
- The REST and SQL `inferSchema` results are already `Future[Either[String, _]]`, so the flat-map in D3 works. The 422 mapping goes through `isLimitError`, as D4 says.
- The spec scenarios agree with the arithmetic: 17,000 x 2,000 is about 33 million excess; 900,000 x 64 is 57.6 million distinct; the 25,000-row batch costs 0 and 2,400.
- AC1 to AC4 each have tasks. I found no placeholders or scope drift.

### Verdict: CONFIRM

### Non-blocking notes

1. **The "16 at once" figure holds for very long keys only.** Correct D1 and the Risks text, and record these figures in `measurements.md`. A 4,000-character key reaches the limit with few fields. A shorter key reaches it with many fields and holds more text. With 256 MB live:

   | Shape | At once | Out of memory | Flat twin |
   | -- | -- | -- | -- |
   | 200-character key, 29,700 fields (268 KB) | 16 | 3, and 1 on a repeat | 0 |
   | same | 12 and 8 | 0 | not run |
   | 100-character key, 100,000 fields (900 KB) | 16 | 11 to 12 | 0 |
   | 59-character key, 100,000 fields (900 KB), repeated text 0 | 16 | 8 | 0 |
   | 80-character key, 197,000 fields (1.8 MB) | 4 | 2 | 0 |

   This is not a refusal, for three reasons.
   - A lower repeated-text limit does not help the third shape, which costs 0. It costs 6.4 million on the distinct total, and the real Sleeper reply needs 10.8 million.
   - It gives an attacker nothing new: four flat 930,000-field reads at once, which one account can start today, already run 2 of 4 out of memory.
   - The ticket's defect, one small reply exhausting the heap, is closed.

   Include the concurrent figures in the follow-up triage about wide replies.
2. **A name reached two ways** (`{"a.b":{"c":1},"a":{"b":{"c":2}}}`) is one distinct name in the spec, but pass (a) counts it once per route. That is harmless and on the safe side. Say so in D2 or the spec, so nobody adds a set of built names to "fix" it.
3. **D1 says "counted as the name is written in JSON"**, but tab, newline, carriage return, backspace and form feed print as 2, not 6. Say "at most" (carried over from round 3).
4. **D1 can now state the measured Sleeper figure** (10,848,794) instead of the estimate.
5. **Add the many-rows shape** (1,000 rows x 930 fields under a 59-character key, as rows) to task 3.4(ii). It passes today and is the cheapest shape under both totals.
6. **Record the CPU count and Java version** in `measurements.md`.

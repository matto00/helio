## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD c4752535723f43631d372a0e052f1965a4f422f5 (planning artifacts uncommitted; origin/main has nothing newer).

### What I verified (with evidence)

**Method.** My probes use the earlier rounds' `out2` classes: the real code plus the hashed dedupe and a linear `splitCamel`. I diffed those sources against the worktree and they differ only in those two edits. The probes count with the weighted rule (6 / 2 / 1, allowance 64). All runs use Java 21, `-Xmx1536m` and 4 CPUs. Sources and raw output are in `/home/matt/Development/helio/.concertino/runs/HEL-2205/evidence/`: `Conc3.scala`, `Conc4.scala`, `skeptic3-*.txt`.

**Weights against spray-json 1.3.6 (`JsonPrinter.printString`).**
- Quote and backslash print as 2 characters.
- Below U+0020 prints as 6, except `\b \f \n \r \t`, which print as 2. So the count is an upper bound for those five.
- Everything else, U+007F and U+2028 included, prints as 1.
- The weights are safe.

**Round 2's change requests**

| CR | Status |
| -- | -- |
| 1. Bound holds for expanding keys | Resolved for 3.4(i). For 3.4(ii), resolved for that key only (below) |
| 2. Tests use the worst key | Resolved for (i). For (ii), the task text is right, but the plan fails it (below) |

**Task 3.4(i): passes.** 16 at once, 256 MB live, at the limit, 3 runs each, as schema and as rows. Keys: CJK, control, CJK + control, CJK + tab, CJK + quotes, ASCII, Cyrillic capitals, CJK + Latin capitals, `İ`. All 54 runs were 16 of 16 ok (`skeptic3-i.txt`).

**Task 3.4(ii): fails.** One read, no other live data. Rounds 1 and 2 tried 640,000 fields. That is not "the most fields the limits admit": 4-character field names fit 930,000 in an 8.37 MB body. Its parse estimate is about 188 MB against the 384 MB budget, and `MaxJsonValues` applies only to raised-limit bodies.

| Prefix filling the 64 allowance | 930,000 fields | 750,000 fields (6.75 MB) |
| -- | -- | -- |
| none (flat twin) | ok, retains 360 MB | ok, 291 MB |
| ASCII lower case | ok, 717 MB | ok, 577 MB |
| CJK + control | ok, 810 MB | ok, 654 MB |
| CJK + quotes | ok, 902 MB | ok, 729 MB |
| **CJK** | **OutOfMemoryError** | ok, 974 MB |
| **Cyrillic capitals** | **OutOfMemoryError** | **OutOfMemoryError** |
| **one CJK + Latin capitals** | **OutOfMemoryError** | **OutOfMemoryError** |

Two runs of each, same result both times (`skeptic3-iib.txt`). `İ` also fails at 640,000 (`skeptic3-ii.txt`). Every one of these costs 0 under D1. Capitals are worse because `displayName` puts a space before each one, so the display name is twice the name (`İ`: three times).

### Verdict: REFUTE

The weighting is right and (i) is closed. The plan still fails its own pass condition (ii), with the CJK key the task names. The executor would do all the work and then have to stop at 3.4. It is also the ticket's defect: one 8.4 MB reply, whose 59-character parent key is repeated 930,000 times, exhausts the heap in one read, and the same fields flat do not.

### Change Requests

1. **Bound the text the 64-character allowance lets through** (design D1, D2, D6 and Risks; the spec's cost definition; tasks 2.1, 3.2, 3.4, 3.5).
   - Gap: 64 free characters per field is not covered by what the field already paid. The name is held as the name, the display name, the JSON text and the UTF-8 bytes, at up to two bytes per character.
   - Required: a rule under which (ii) passes at the real maximum field count.
   - Suggested: a second total over the **distinct** nested names of the batch, at full counted length with no allowance, at most 16,777,216.
     - Pass (a) already forms each level's set of distinct keys, so it can add prefix length + 1 + key length for every key without building a name.
     - It must also count the last level, where `classify` returns early at `MaxDepth - 1`, and nothing under a map path.
     - Repeated rows do not add to it, so 25,000 rows x 60 fields x 40 characters costs 2,400.
   - Measured at that total: 930,000 names of 18 characters and 262,144 names of 64, with CJK, Cyrillic capitals, CJK + capitals and `İ`. All 16 cases pass, with 0 and with 256 MB of other live data (one run each). The most retained is 730 MB (`skeptic3-fix.txt`).
   - Check it against the large real shape: one object keyed by record id, like the Sleeper dictionary that `MaxResponseBytesCeiling` was chosen for. I estimate 9 to 11 million characters, so it should fit. I did not measure it. State the figure in D1.
   - Lowering the allowance alone does not work: at 32, the 25,000 x 60 x 40 scenario costs 12 million and is refused.

2. **Fix the shapes in task 3.4(ii)** so the test cannot miss this.
   - Name the field count: about 930,000 four-character fields in a body just under 8 MiB.
   - Add a key of capitals (Cyrillic, or one CJK + Latin capitals), because its display name is twice its length.
   - If the new rule refuses a shape, record the refusal and measure the widest one still admitted.
   - Add the new total to the boundary cases (3.2) and to the mutations (3.5).

### Non-blocking notes

- D1 and the spec say "as the name is written in JSON", but tab, newline, carriage return, backspace and form feed are written as 2, not 6. Say "at most", so nobody "corrects" the weight.
- Flat replies have their own limit, outside this ticket: of 3 flat 930,000-field inferences at once, 1 runs out of memory; of 4, 2 do (`skeptic3-flatconc.txt`). One account may have 4 requests in flight. Raise it in follow-up triage. D6's "already bounded" is true for one read, not for several.
- Record the CPU count and Java version in `measurements.md`.

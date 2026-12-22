## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 92412ad1e5dd9728a1872057297648c2255b5ebd. The change dir is untracked; there are no code changes.
I read ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-value-keyed-steps/spec.md, skeptic-design-1.md,
skeptic-design-2.md and the driver brief (`.concertino/scratch/driver/prompts/p2222.txt`) in full. I also read these
scala-library 2.13.15 sources (the copy from round 2, read-only): `math/BigDecimal.scala` (`equals` :402-418,
`computeHashCode` :374-382) and `math/BigInt.scala` (`hashCode` :225-227, `equals` :231-237, `isValidDouble` :260-268).
I re-read the code: `JoinStep.scala:60-62`, `:77-87`, `:93-100` and `LookupStep.scala:96-103`.

Probes were compiled with scala-compiler 2.13.15 on OpenJDK 21.0.13 and run one JVM at a time under `nice -n 19`.
Sources and raw output are in `/home/matt/Development/helio/.concertino/scratch/HEL-2222/skeptic-design-3/`:
- `R3Canon.scala`, with `r3canon-run1.txt`. It implements the revised D3 as written: a WHOLE `Double`/`Float` maps to
  its exact value, a fractional one to `BigDecimal.decimal(d)` or `decimal(f.toDouble)`, `-0.0` maps to zero and the
  infinities sit at the ends.
- `R3JoinExact.scala`, with `r3joinexact-run1.txt` and `r3joinexact-run2.txt` (byte-identical, checked with `cmp`).

### What I verified (with evidence)

**Round 2's change requests**
1. **CR1 (join/lookup cross-hash difference): addressed only for rounding pairs. See CR1 below.**
   - D3a item 2 now states never-match and grounds it in `HashMap.scala:678-690`, `:710-722`.
   - Task 3.1 excludes rounding pairs from the oracle and pins never-match with a separate test.
   - The rule is still too narrow: it does not cover every key pair that is affected.
2. **CR2 (describe the exception accurately): addressed.**
   - The claim that "they also need one `##`, which takes chosen values" is gone. Exactly-equal whole values such as
     `2^60L`/`2^60d` are now kept together, because whole doubles map to their exact value.
   - `Float` is named, and the exception now explicitly covers composite keys.
   - The operative condition (more than 8 keys in one `##`) is kept.

**The question asked: is every same-`##` `==` pair that `Canon` splits a D3a rounding pair?** Yes.
- I made "a rounding pair" a testable predicate: `a == b`, the exact mathematical values of `a` and `b` differ, and at
  least one of them is a `Float` with |x| >= 2^24 or a `Double` with |x| >= 2^53. For composites: same shape, and every
  element pair that `Canon` splits is a rounding pair.
- The pool held 15,178 values:
  - every numeric kind at its boundaries, including values beyond the `Long` range: `2^64` and `1e20` as `BigInt`,
    `BigDecimal`, `Double` and `Float`; `1e300` and `Double.MaxValue` as exact `BigDecimal`/`BigInt`; `Long.MinValue`
    as a `Double`/`Float`; whole-rounded random doubles with their exact `BigDecimal`/`BigInt`;
  - 300 random families;
  - 60 engineered families beyond 2^62;
  - composites (`Vector`, `List`, `Tuple1`, `Map`).
- Result (r3canon-run1.txt): `sameHashPairs=194628 eqPairs=185652 canonSplits=10438 splitsOutsideD3a=0`.
  - Every split is `Long`/`Int` against `Float` (3,721 + 1 each way), or `Long` against `Double` (1 each way, which is
    `Long.MaxValue` against `2^63d`: same `##`, no choice involved), or a composite that holds such a pair.
  - The revised D3 removes round 2's `Long~Double` splits on exactly-equal values.
- So D3a item 1's class is complete. The probe used the predicate above. D3a's prose ("`==` only through that
  rounding") is close to it but not yet a filter a test can run (CR3).

**The question asked: is the join/lookup never-match rule correctly stated?** No. There are two gaps.
- **Gap A: exactly-equal pairs with different `##`.** `==` does not imply equal `##` beyond the `Long` range:
  - A `BigInt`, or a whole Scala `BigDecimal` (`computeHashCode` :376 goes to `toBigInt.hashCode`, and then to
    `bigInteger.##` beyond `Long`), hashes differently from the `Double` that has exactly the same value.
  - r3canon-run1.txt: `cross-## == pairs=17334 : rounding=16822 (today 1-key get hits 214), NOT rounding=512 (today
    1-key get hits 22)`. Examples: `BigInt(18446744073709551616) ##=961 == Double(1.8446744073709552E19)
    ##=1602224128`, and `BigDecimal(100000000000000000000) ##=1882487352 == Double(1.0E20) ##=1017127773`.
  - R3JoinExact used the exact JoinStep:62/LookupStep:98 shape (`groupBy` then `get`), with a Scala `BigDecimal` right
    key (a SQL numeric cell) and a `Double` left key of the same exact value.
    - Result: `pairs=221 ==:221 exactlyEqual:221 differentHash:221 today's get matches: 1-row right side 9`, the same on
      both runs. Example: `left Double 4.0E19 ##=613443044 right BigDecimal 40000000000000000000 ##=1611988400`.
    - Today these rows join. After the change they never join (D2 looks up by `##` first).
  - These pairs are not rounding pairs: their exact values are equal, so D3a's own words ("`==` only through that
    rounding") exclude them. Neither of the spec's exceptions covers them, so the requirement "SHALL produce the same
    output ... as before" would be broken by design.
  - Task 3.1's oracle excludes only rounding pairs. Its "mixed Int/Long/Double/BigDecimal" generator can produce these
    pairs, which would fail the differential test with no rule to appeal to.
- **Gap B: same-`##` rounding pairs in a crowded bucket, in `join`/`lookup`.**
  - Today a same-`##` key reaches the collision node or payload, which compares with `==`, so a rounding pair matches.
  - After the change, D2's `get` uses the `Canon` index once a bucket holds more than 8 keys. A rounding pair has
    different `Canon`s, so it does not match.
  - D3a item 1 lists only "Grouping, counting and dedupe", and item 2 covers only different `##`. The spec's first
    exception talks about "fall in separate groups", which does not describe a join that stops matching.
  - So this third difference is unstated. It has the same root as item 1 and needs chosen values. I derived it from
    D2's text and the library code; I did not probe it.

**Other checks**
- AC1 to AC5 each map to a task: 1.2 maps to AC1, 1.1 and 1.4 to AC2, D1/D6 and 1.3 to AC3, 3.1 and 3.2 to AC4, and
  1.4 and 3.3 to AC5. The red run is committed before the implementation, and the same harness runs before and after
  (D7).
- The D1/D6 escalation framing is still correct (brief line 6, AC3).
- The design and tasks still match the code lines the design cites (JoinStep:62/79/85/97, LookupStep:98/101).
- The "Standing Constraints" in tasks.md restate the brief.

### Verdict: REFUTE

These are text-precision defects in the contract (spec and design) and in the oracle filter. They are not defects in
the approach. The fix is a few sentences.

### Change Requests

1. **spec.md "same output as before", design.md D3a item 2 and Goals: base the `join`/`lookup` never-match rule on
   `##`, not on rounding.**
   - State it as: "in `join` and `lookup`, a left key never matches a right key whose `##` differs, even if they are
     `==`". This is deterministic and testable, and it is exactly what D2's `get` does.
   - Name both classes the rule covers:
     - rounding pairs;
     - exactly-equal whole numbers beyond the `Long` range where one side is a `BigInt` or Scala `BigDecimal` and the
       other a `Double`/`Float` (e.g. `BigDecimal(40000000000000000000)` against `4.0E19`, which joins today in a
       1-row index: r3joinexact-run1.txt).
   - Task 3.1: the oracle excludes every cross-`##` `==` key pair in `join`/`lookup` inputs (not only rounding pairs).
     The never-match pin test gains an exact-equal case, e.g. `4.0E19` against `BigDecimal("40000000000000000000")`.
2. **spec.md and design.md D3a: state the crowded-bucket difference for `join`/`lookup` too.**
   - A same-`##` rounding pair no longer matches in `join`/`lookup` once the right side holds more than 8 distinct
     keys in that `##`. Today it matches.
   - Either widen item 1 to "grouping, counting, dedupe, and matching in `join`/`lookup`", or reword the spec's first
     exception from "MAY fall in separate groups" to "MAY be treated as different values (separate groups, kept
     twice by dedupe, or not matched by join/lookup)".
   - Task 3.1's pin test for item 1 gains a `lookup` case.
3. **design.md D3a: give "rounding pair" as a predicate a test can execute, and use it in 3.1's oracle filter.**
   - Proposed: "`a == b`, their exact mathematical values differ, and at least one is a `Float` with |x| >= 2^24 or a
     `Double` with |x| >= 2^53. For a composite: the same shape, and every element pair that is not `Canon`-equal is
     a rounding pair."
   - My probe found 0 of 10,438 `Canon` splits outside this predicate (r3canon-run1.txt). It also correctly leaves
     `BigDecimal("0.1")`/`0.1d` (`==` through rounding, but small) merged.
   - In the same sentence, align the threshold wording:
     - The spec says "more than 8 OTHER distinct values share its hash code".
     - D3a says "a `##` that holds more than 8 distinct keys".
     - D2 says the index exists "past 8".
     - Pick one count (e.g. "the bucket already holds 9 or more distinct keys when the later value arrives") and use it
       in the spec, the design and the "threshold off by one" mutation of 3.4.

### Non-blocking notes
- Task 3.4's mutation "`Double` canonicalised by its exact binary value instead of `BigDecimal.decimal`" now needs the
  word "fractional", because whole doubles ARE exact by design. Add the converse mutation as well: a whole `Double` by
  `decimal`, which round 2's design did. 3.1's `2^60d`/`2^60L` crowded case catches it.
- Round 2's note on match order still applies. D3 lists `Seq` before `Product` but does not say the `Seq` case must
  be matched first because `List` (`::`) is a `Product`. Add one clause.
- Context's cell-type list does not include `BigInt`, and none of the code I read produces one. `Canon` handles it
  anyway, which is harmless.

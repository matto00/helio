## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 92412ad1e5dd9728a1872057297648c2255b5ebd. The change dir is untracked and there are no code changes.
I read ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-value-keyed-steps/spec.md, skeptic-design-1.md and
the driver brief (`.concertino/scratch/driver/prompts/p2222.txt`, in full). I read these scala-library 2.13.15 sources
from the coursier sources jar, read-only: `Iterable.scala`, `immutable/HashMap.scala`, `immutable/HashSet.scala`,
`mutable/LinkedHashMap.scala`, `math/BigDecimal.scala`, `math/BigInt.scala` and `runtime/BoxesRunTime.java`.

The probes were compiled with scala-compiler 2.13.15 and run one JVM at a time under `nice -n 19`. Sources and raw
output are in `/home/matt/Development/helio/.concertino/scratch/HEL-2222/skeptic-design-2/`:
- `R2Canon.scala`, with `r2canon-run1.txt` and `r2canon-run2.txt` (the two runs are identical apart from the pool-size line).
- `R2Join.scala`, with `r2join-run1.txt` and `r2join-run2.txt` (identical).

### What I verified (with evidence)

**Round 1's change requests**
1. **CR1 (NaN): addressed.**
   - Context now says that NaN reaches cells on ordinary data (`CastStep:90`).
   - D3 makes NaN its own kind, ordered by `System.identityHashCode`. A tie goes to the `==` list.
   - The probe found 0 violations for NaN boxes and for composites that hold them (`Vector`, `List`, `Tuple1`, `Some`,
     `Map`).
   - Dedupe's second pass rebuilds the key from the same row objects, so it holds the same boxes. The key is
     `keys.map(k => row.getOrElse(k, null))` or `row.toVector.sortBy(_._1)` (DedupeStep.scala:94-95). Identity, and
     with it `BoxesRunTime.equals`'s `x == y` shortcut, holds in both passes.
   - Join and lookup compare left boxes with right boxes. These are different boxes unless the same row objects flow to
     both sides, and both cases match today's behaviour.
2. **CR2 (numeric order): mostly addressed, but two statements are inaccurate (CR2 below).**
   - These conversions agree with `BigDecimal.equals` (BigDecimal.scala:402-418, which uses `decimal(d)` and
     `decimal(f.toDouble)`): `BigDecimal.decimal(d)` for `Double` and `decimal(f.toDouble)` for `Float`.
   - `java.math.BigDecimal` is its own kind, and the probe found 0 violations for it.
   - `BigDecimal("0.1")` against `0.1d`, `1.1f` against `1.1d`, and `-0.0` against `0.0` are consistent.
   - `Seq` and `Product` are ranked apart.
3. **CR3 (spec against Goals): addressed in form.** The spec, Goals and D3 now state the same single exception.
   However, the exception is neither complete nor accurately described (CR1 and CR2 below).
4. **CR4 (D4 order): addressed.** D4 now uses sentinel keys in a real `immutable.HashMap`, with a second sentinel for
   any `##` held by two or more keys, expanded in first-seen order. I re-checked that `Iterable.groupBy` folds into
   `immutable.HashMap.empty` (Iterable.scala:557-573).
5. **CR5 (test cases): addressed.** Tasks 2.1, 3.1 and 3.4 now carry every listed case, including the mutation that
   merges distinct NaN boxes.

**Fresh review: D3 `Canon` against Scala `==`**

`R2Canon.scala` implements D3 as written. It uses a pool of 12,724 values:
- Every numeric kind at boundaries: 0, ±0.0, 1 in nine types, 0.1, 1.1f, 2^24, 2^53±1, 2^60, 2^62+2^32+1, Long.Max and
  Long.Min, infinities, two NaN boxes, Float NaN, `BigDecimal` 1e±400, and `java.math.BigDecimal` scales.
- 300 random `Long`/`Double`/`Float`/`BigDecimal` families.
- 60 engineered big-integer families.
- Composites of a sample: `Vector`, `List`, `Tuple1`, `Some`, `Map` and `Vector[(String, Any)]`.

It checked every ordered pair (r2canon-run1.txt):
- `sameHashPairs=34538 eqPairs=27908 canonViolations=11042 asymmetric==0`
- Every violation pairs a whole integer beyond 2^53 (`Long` or `BigInt`) with a `Double` or `Float` that is `==` to it,
  or is a composite holding such a pair.
- No other kind of value has a violation. This includes `java.math.BigDecimal`, Scala `BigDecimal` against
  `Double`/`Float`, NaN, `null`, strings, `Seq` against `Product`, and `Map`.

So the class of the exception is right, but D3's description of it is wrong:
- `VIOL Long~Double ... Long(1152921504606846976) == Double(1.152921504606847E18) ##=268435456`. 2^60 as a `Long` and
  as a `Double` are EXACTLY equal and share one `##` without any choice. `Canon` still splits them, because
  `BigDecimal.decimal(2^60d)` is 1152921504606847000. D3's sentence "they also need one `##`, which takes chosen values"
  is false. What still takes chosen values is reaching more than 8 distinct keys in that `##`.
- `Float` is in the class. `Long~Float` gives 3,783 violations (`BoxesRunTime.equalsNumNum` compares `Long` with
  `Float` as `float`, BoxesRunTime.java:155-156). D3's "(`Double` comparison)" leaves it out.
- `BigInt` against `Double`/`Float` is also in the class.
- Composite keys holding such a pair carry the same split: Vector 1,080, List 720, Tuple1 360, Some 360, Map 360. These
  are group-by tuples, dedupe keys and pivot index tuples. The spec's wording ("a whole number ... and a decimal") does
  not say that composites are covered.

**Fresh review: a second, unstated difference in `join` and `lookup` (blocking)**
- Today `JoinStep` looks up `rightIndex.getOrElse(key, …)` (JoinStep.scala:79, :85), `checkOutputSize` calls
  `index.get` (:97), and `LookupStep` calls `refIndex.get` (LookupStep.scala:101).
- These are `immutable.HashMap` lookups. At a payload slot they compare with `==` only, with NO hash check
  (HashMap.scala:678-690 `get`, :710-722 `getOrElse`, `if (key == key0)`). In contrast, `updated`, `containsKey`, the
  mutable maps, `HashSet` and `LinkedHashMap` all compare the hash first.
- So a left key that is `==` to a right key with a DIFFERENT `##` matches today whenever it walks to that payload's
  slot. Examples are a `Long` beyond 2^53 against the `Double` it rounds to, and `Long`/`Int` beyond 2^24 against a
  `Float`.
- `R2Join.scala` checked `Long` left keys 2^53+1+2i against their `Double` right keys, in exactly the JoinStep:62 /
  LookupStep:98 shape. 2,000 pairs are `==`, the `##` differs in all of them, and **46 match today** (1-row and 3-row
  right sides), reproduced identically on run 2. Example: `left Long 9007199254740997 (##=2097157) right Double
  9.007199254740996E15 (##=2097156)`. `groupBy` on the same pair gives 2 groups.
- In r2canon-run1.txt, 276 of 15,758 cross-`##` equal pairs match through a 1-key index. These include
  `Double`/`BigDecimal` beyond 2^53 and composites.
- D2's helper groups by `key.##` first, so `get` will NEVER match these pairs. This output difference needs no chosen
  hash code and no more than 8 keys. Today the outcome depends on the trie layout of the whole right side. It is
  outside the spec's "one exception" and outside Goals' "every input except the one pair". The task 3.1 differential
  generator ("mixed Int/Long/Double/BigDecimal", composite keys) can hit it, and that would put the executor in breach
  of the spec mid-run.

**Other checks**
- **Enumeration.** Round 1's table holds. The other value-keyed lookups are hash-checked:
  - AggregateStep:160 `toSet` goes to `HashSet.updated`, which checks `originalHash == ...` (HashSet.scala:498).
  - FillNullStep:210 uses `LinkedHashMap`, which checks `h == nd.hash` (LinkedHashMap.scala:268-269).
  - Dedupe uses mutable `Map`/`Set`, and AssertStep uses `distinct`.

  So the cross-`##` difference is limited to `join` (both kinds, plus `checkOutputSize`) and `lookup`.
- **D1 and D6 escalation framing.** Still correct, per brief line 6 and AC3.
- **Tasks.** Red is committed first (1.4), with the same harness before and after (D7). There are 3 runs with median and
  spread, and 3.4 lists the mutations. These match the brief.

### Verdict: REFUTE

### Change Requests

1. **spec.md requirement "same output as before", design.md Goals, D3/D5 and the helper comment: state the
   `join`/`lookup` cross-hash difference, and decide it explicitly.**
   - Today, a key that is `==` to a right-side key with a different `##` matches or not depending on the right side's
     trie layout. This happens because `immutable.HashMap.get`/`getOrElse` do not compare hashes
     (HashMap.scala:678-690, :710-722). Examples are a whole `Long`/`BigInt` beyond 2^53 against a `Double`, `Long`/`Int`
     beyond 2^24 against a `Float`, and composites holding them. Probe: 46 of 2,000 pairs from 2^53+1 match today.
   - After the change these pairs never match.
   - Recommended: accept never-match. It is deterministic and agrees with how `groupBy` already groups the same pair
     (2 groups). Add it as a second named exception to the spec sentence and to Goals.
   - Task 3.1 must say how the differential oracle treats such pairs: either exclude them with that reason, or assert
     the documented divergence.
   - Add a helper or step unit test that pins never-match (for example `Long` 9007199254740997 against `Double`
     9.007199254740996E15).
2. **design.md D3 and spec.md: describe the existing exception accurately.**
   - Remove "they also need one `##`, which takes chosen values". Exactly equal values share a `##` by themselves:
     `Long` 2^60 and `Double` 2^60 have `##` 268435456, and `Canon` splits them because `BigDecimal.decimal(2^60d)` is
     1152921504606847000.
   - Name the class as: a whole `Long`/`BigInt` beyond 2^53 and a `Double` or `Float` that is `==` to it (exactly or by
     rounding).
   - Say it applies to composite keys holding such a pair (`Vector`/`List`/tuples/`Some`/`Map`).
   - Keep the operative condition: more than 8 distinct keys in that one `##`, which is what takes chosen values.

### Non-blocking notes
- D3 lists `Seq` before `Product`. Say explicitly that the `Seq` case is matched first, because `List` (`::`) is a
  `Product`. Matching `Product` first splits `List(1)` from `Vector(1)`. Task 2.1's `List(1)`/`Vector(1)` case past the
  threshold would catch it.
- The `Long`/`Double` exception arises because Scala `==` is not transitive across `Long`, `Double` and `BigDecimal`
  beyond 2^53: `BigDecimal(2^60) == 2^60L == 2^60d`, but `BigDecimal(2^60) != 2^60d`. No total-order `Canon` can match
  it, so an exception is inherent. Say so in the helper comment, so that nobody "fixes" it later.
- `window` in first-seen order (D5) is now as round 1 suggested.

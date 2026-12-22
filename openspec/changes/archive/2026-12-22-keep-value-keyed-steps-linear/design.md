## Context

See proposal.md. Scala 2.13.15. `Iterable.groupBy` fills a `mutable.HashMap[K, Builder]` and then folds it into an
`immutable.HashMap` (scala-library 2.13.15 `Iterable.scala:557-573`). Both degrade on keys with one `##`: the mutable
map walks a chain per bucket, and the immutable map keeps such keys in a `HashCollisionMapNode` searched linearly. The
mutable map also degrades on keys with DIFFERENT `##` that share a bucket (HEL-2212 D8a, measured on names).

Keys today, all from `domain/steps/` on 92412ad1e (confirmed complete by design gate round 1):

| Site | Key | Output order today |
| -- | -- | -- |
| `AggregateStep:141`, `:160` (`count_distinct` `toSet`) | `Vector[Any]` of group-by values; a value | iteration of the `groupBy` map |
| `GroupByStep:77` | `Vector[Any]` | iteration of the `groupBy` map |
| `PivotStep:108`, `:118` | `Vector[Any]` index; a pivot value | outer: map iteration; inner: fold order into the row |
| `JoinStep:62` (+ `index.get` per left row, `checkOutputSize`) | a value | left row order, then right row order |
| `LookupStep:98` | a value | left row order |
| `DedupeStep:102`, `:111` | `Vector[Any]`, or the whole row as sorted `Vector[(String, Any)]` | input order |
| `WindowStep:209` | `Vector[Any]` | input order (results keyed by row index, `:213-235`) |
| `FillNullStep:210` (mode) | a value, `mutable.LinkedHashMap` | first max in first-seen order |
| `AssertStep:198` (`unique`) | a value, `distinct` | a count |

A `Vector`'s `##` combines its elements' `##`, so values sharing one `##` give tuples sharing one. Cell values are
`null`, `Boolean`, `Int`, `Long`, `Float`, `Double`, `BigDecimal` (Scala or Java), `String`, nested `Map[String, Any]`
(`PipelineRowJson.anyToJsValue`). Numbers can share a `##` too. NaN reaches cells on ordinary data (`CastStep:90`
turns the text "NaN" into a fresh `Double.NaN` box per row), and a NaN box is `==` only to itself: 20 such rows are 20
groups today (round 1, Probe4).

## Goals / Non-Goals

Goals: every site above costs about n log n whatever the values; same groups, same group keys, same order, same values
as today for every input except the rounding and cross-hash number pairs of D3a; measured ordinary throughput not worse by more
than 10%. Non-goals: proposal.md.

## Decisions

**D1. Structures that don't degrade, not a refusal.** A value limit would refuse legitimate data (a column of codes)
and is the owner's call (brief). A helper is cheap (D2-D4) and keeps every output. Refusal stays the fallback only if
task 1's numbers show the helper costs ordinary data more than 10% and cannot be brought under it; then the executor
raises an `ESCALATION` with the numbers instead of choosing.

**D2. One helper, `ValueGroups` (new file in `domain/steps/`).** Input: the rows (or `(row, index)` pairs) and a key
function. It groups by `key.##` first, in a `java.util.HashMap[Integer, Bucket]`: distinct `Integer`s sharing a
bucket are tree-ordered by Java, so hash codes chosen to share a bucket cost a logarithm (HEL-2212's
`tooManySameHash` precedent). A `Bucket` holds its distinct keys in first-seen order (the FIRST instance seen is the
group's key, as in `groupBy`: `1L` then `1.0` give a group keyed `1L`), each with its rows in input order, and finds a
key by a linear `==` scan while it holds at most 8 keys (exactly today's equality); at its 9th key it adds the index
of D3.
Exposes: groups in `groupBy` order (D4), groups in first-seen order, `get(key)` for join and lookup, the distinct
count, and per-key counts for mode. `dedupe` uses the same buckets as a seen-set and as a last-index map. Its comment
says when to use it, as `DistinctNames`' does.

**D3. Equality inside one crowded hash code: a canonical key, then `==`.** Past 8 keys a bucket adds a
`java.util.TreeMap[Canon, small list of keys]`; a lookup finds the `Canon` in log n, then scans that list with `==`.
Correctness needs only: `a == b` (with one `##`) implies `canon(a)` equals `canon(b)`; speed needs few distinct keys
per `Canon`. `Canon` ranks kinds, then compares within a kind:
- `null`; `Boolean`; `String` by `compareTo` (a String is `==` only to a String).
- Number (`Byte`, `Short`, `Int`, `Long`, `Float`, `Double`, Scala `BigDecimal`, Scala `BigInt`): a Scala `BigDecimal`
  compared with `compare` (scale-insensitive, as Scala `BigDecimal ==` is): integers and `BigInt` by exact value; a
  WHOLE `Double` or `Float` by its exact value (`2^60d` is `1152921504606846976`, equal to `Long` `2^60`, both `##`
  268435456); a fractional `Double` as `BigDecimal.decimal(d)` and a fractional `Float` as
  `BigDecimal.decimal(f.toDouble)` (so `BigDecimal("0.1") == 0.1d` and `1.1f != 1.1d` hold as today); `-0.0` as zero;
  infinities as their own two values at the ends. A `Canon` tie only means "compare with `==`", so it may be coarser
  than `==`, never finer.
- NaN (`Double` or `Float`): its own kind, compared by `System.identityHashCode` of the box (a tie goes to the `==`
  list, where only the same box matches): distinct boxes stay distinct keys, one box finds itself in `get` and in
  dedupe's second pass. Identity hashes are not chosen by data.
- `java.math.BigDecimal`: its own kind (never `==` to another kind), by `(unscaledValue, scale)`, as its `equals`.
- `Seq` (any `Seq`: `List(1) == Vector(1)`; matched BEFORE `Product`, since `List` is a `Product`): element by
  element, shorter first. `Product` (tuples, case classes): its
  own kind, by class name, then elements. Map: its own kind, by entries sorted by key. Anything else: one constant
  `Canon` per class name (falls back to the `==` list; no step produces such cells).
**D3a. Accepted differences: two classes of number pairs, as executable predicates.** Scala `==` between numbers of
different types is not transitive, and equal numbers need not share a `##`. "Crowded" below means a `##` holding 9 or
more distinct keys (D2's threshold: a bucket switches to the `Canon` index at its 9th key).
- **Rounding pair** `R(a, b)`: `a == b`, their exact values differ (`BigDecimal` of the exact binary value for
  `Float`/`Double`), and at least one is a `Float` with |x| >= 2^24 or a `Double` with |x| >= 2^53. Round 3: every
  same-`##` `==` pair `Canon` splits is one (10,438 of 10,438).
- **Cross-hash pair** `H(a, b)`: `a == b` and `a.## != b.##` (rounding pairs, and exactly-equal whole numbers beyond
  the `Long` range: `BigInt` or Scala `BigDecimal` against the `Double` of that value, e.g. `BigDecimal("4E19")` and
  `4.0E19`).
A composite key (`Vector`, `List`, tuple, map) is in a class when it differs from an `==` key only in elements that
form such pairs. Differences, and nothing else:
1. Grouping, dedupe, window, mode (not `count_distinct`, see item 4): an `H` pair is two groups today (`groupBy`'s mutable map checks the hash)
   and after. An `R` pair with one `##` splits where today it merges, only when its `##` is crowded (chosen values).
2. `join` and `lookup`: a left key matches only right keys with the same `##`. Today `immutable.HashMap.get` compares
   at a payload slot with `==` and no hash check (`HashMap.scala:678-690`, `:710-722`), so an `H` pair matches when
   the two land on one slot (round 2: 46 of 2,000 rounding pairs; round 3: 9 of 221 exactly-equal pairs); after, an
   `H` pair never matches. An `R` pair with one `##` stops matching when the right side's `##` is crowded.
3. `count_distinct` over three or more numbers of different types with one `##` where `==` is not transitive (`Long`
   2^60, `Double` 2^60, `BigDecimal(2^60)`): today's immutable `toSet` can count them as 3 depending on insertion order;
   after, they count as 1, as `groupBy`, `distinct` and `assert unique` give (found by the differential test; pinned in
   `ValueKeyedNumberPairsSpec`; the generator leaves BigDecimal powers of two out). Chosen values only.
4. `count_distinct` over an `H` pair: today's `toSet` (an immutable `Set1`..`Set4`, then a `HashSet`) compares with `==` and no hash check, so it counts an
   equal pair with two `##` (`BigDecimal("4E19")` with `4.0E19`; `Long` 2^53+1 with `Double` 2^53) as one value; after, as two (`ValueGroups.counted` groups
   by `##` first). Chosen values only; found by the final skeptic (round 1), documented rather than restored (restoring it would need a comparison with every
   other key, the quadratic path this change removes). Pinned in `ValueKeyedNumberPairsSpec`.
Because `==` is not transitive, a value split off by a crowded `R` pair can then land with a key it equals exactly,
so in such a crowded `##` the grouping of other keys may change too (round 4, F2: `Long` 2^57+2^32+1, `Float` 2^57,
`Long` 2^57); chosen values only. Stated in the helper's comment, the spec and the Goals. The differential oracle
(3.1) excludes inputs holding any `R` pair, and for join/lookup any `H` pair (grouping keeps `H` pairs in the oracle:
they are two groups today and after); separate pin tests cover each rule: a crowded `R` pair splits in `aggregate`;
an `H` pair never matches in `join` and in `lookup` (one rounding, one exactly-equal `BigDecimal`/`Double`); a crowded
`R` pair does not match in `lookup`.

**D4. Today's order, from the library itself.** The helper does not reimplement the trie walk. It builds a real
`immutable.HashMap` over sentinel keys: one per distinct `##` (its `hashCode` is that `##`, `equals` is identity), plus
a second sentinel for a `##` holding two or more distinct keys (so that `##` forms a sub-node as the real keys do),
iterates it, and expands each first sentinel into that `##`'s keys in first-seen order (the collision node appends;
the mutable map hands equal-`##` keys over in first-seen order: `mutable/HashMap.scala:238-254`, kept by `growTable`).
At most 2 entries per `##`, so no large collision node. Round 1's Probe2 matched real `groupBy` in 6,000 of 6,000
trials; task 3.1's differential test is the proof in the tree.

**D5. Per step.** `aggregate`, `groupby` and `pivot` (outer groups, and the inner per-value groups so the fold into the
row and its "later wins" stay as today) iterate groups in D4 order. `window` iterates groups in first-seen order (its
results are keyed by row index). `count_distinct`, `assert unique` use the distinct count. `join` and `lookup` build
one index from the right rows and use `get`; `checkOutputSize` uses the same index. `dedupe` keeps its two passes.
`fillnull` mode iterates first-seen order with counts and keeps the first maximum. Row and value types, null handling
and every error are unchanged.

**D6. `pivot`'s column names.** Pivot makes `<values>_<v>` names from values, and the output row is a Scala
`immutable.Map`, which degrades on same-hash names (HEL-2212 D1: the row type is out of scope). Task 1 measures it.
The executor then raises ONE `ESCALATION` to the owner with those numbers, options `refuse-pivot-names` (more than
`SourceReadLimits.MaxSameHashNames` generated names sharing a hash code fail the step, with a message that names no
value; `SourceReadLimits.scala` is read, never edited: the parked HEL-2215 worktree changes it) and `leave-reported`
(report it, no limit). Nothing is built for D6 before the answer.

Owner ruling: D6 = `leave-reported` (no limit, nothing built). D1 = `accept` (the ordinary-data rows over 10% are accepted). measurements.md records the
follow-up measurement of what runs on a wide pivot row after the step (`RowColumnOrder.orderRow` is quadratic and about 4x the row build).

**D7. Measurement harness.** One probe spec (pattern: HEL-2212's `Hel2212After`, committed as `.scala.txt`), run on a
detached worktree of the base commit and on the change, one worker, `nice -n 19`, each row 3 times, median and
spread. Rows: each step at 4,000 / 8,000 / 16,000 same-hash string values and the same counts of ordinary values;
same-hash `Long` values for one step; an ordinary table (e.g. 100,000 rows, 1,000 groups) per step for throughput.
Regression tests use `testsupport.CpuTime.aboutAsFastAs` and `SameHashNames` (HEL-2212), not a wall clock.

**D8. Enumeration.** Task 1.2 repeats the search over `domain/steps/` and `domain/engine/` and reports value-keyed
sites outside the steps (charts, insights, summaries) in `measurements.md` as reported, not fixed.

## Risks / Trade-offs

- [The order or equality drifts from `groupBy`] → the differential test (3.1) on thousands of generated inputs with
  `##` ties, crowded buckets mixing equal numbers of different kinds, NaN boxes, `java.math.BigDecimal` scales.
- [Ordinary throughput regresses] → measured (D7); limit 10%; otherwise escalate (D1).
- [New code reintroduces a Scala hashed collection over values] → mutation tests per site (3.4), the helper's comment.
- [D3a number pairs] → accepted, stated, pinned by tests; grouping differs only with chosen values, join and lookup
  match by hash code deterministically.

## Migration Plan

None. Revert the commit to roll back.

## Planner Notes

- Self-approved: helper location `domain/steps/`; threshold 8 (same as `MaxSameHashNames`); no spec change to the
  existing per-step capabilities (behaviour unchanged), one new capability for the guarantee.
- The brief's step list omitted `window`, `fillnull` mode, `assert unique` and `count_distinct`; added here.
- Round 1 (REFUTE): NaN, numeric `Canon`, the spec/Goals exception, D4 via sentinels, test cases; all taken.
- Round 2 (REFUTE): whole doubles canonicalised exactly; D3a states both rounding-pair differences.
- Round 3 (REFUTE): D3a as predicates `R` and `H`; join/lookup by hash code; crowded join/lookup stated; one threshold.

## Executor Notes

- Extra D3a difference found by the differential test (chosen values only): `==` is not transitive for `BigDecimal(2^60)`, `Long 2^60`, `Double 2^60`. Today's
  `count_distinct` used the IMMUTABLE `toSet`, which can count that triple as 3 depending on insertion order into the trie, while `groupBy`, `distinct` and the
  mutable sets give 1. The new code gives 1 (`ValueGroups` finds `BigDecimal(2^60) == Long 2^60` through the canon). Pinned in `ValueKeyedNumberPairsSpec`; the
  generator leaves BigDecimal powers of two out. Not an escalation: only chosen values reach it and the new answer is the one `groupBy` and `assert unique` already gave.
- `PivotStep` builds its per-value columns with `HashMap.from(...)`: the old result was an immutable `HashMap` (from `Map.map`), whose column order differs from the
  insertion-ordered `Map1..4` a `toMap` would give (found by the differential test).
- Canon of a `Product` carries no class name: a tuple and a case class of the same fields may tie, and `==` then separates them; a canon coarser than `==` is
  within its contract ("== with one ## implies an equal canon").
- Measured cost on ordinary data (measurements.md, `Hel2222Paired`): faster with many groups, slower by 15-70% on a few rows of the 1000-groups / 100000-rows
  shape (window, join, lookup, pivot) and fillnull mode, a few milliseconds each. D1's 10% ceiling is therefore not met on those rows; raised to the owner.
- D6 (pivot's generated column names) built as nothing; see the ESCALATION.

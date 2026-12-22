## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-value-keyed-steps/spec.md, the driver brief
(`.concertino/scratch/driver/prompts/p2222.txt`, read in full), at HEAD 92412ad1e5dd9728a1872057297648c2255b5ebd
(change dir untracked, no code changes). Scala 2.13.15 library sources were read from the coursier sources jar.
Probes were compiled with scala-compiler 2.13.15 and run with `nice -n 19`, one JVM at a time, in
`/home/matt/Development/helio/.concertino/scratch/HEL-2222/skeptic-design/` (Probe.scala to Probe4.scala, sources
kept there).

### What I verified (with evidence)

**Q1 (D4, groupBy order). The hypothesis is right. The wording is ambiguous in exactly the case that matters, and a simpler mechanism exists.**
- `Iterable.groupBy` (Iterable.scala:557-573) fills `mutable.Map` with `getOrElseUpdate` and then folds into
  `immutable.HashMap.empty` with `updated`. Confirmed.
- mutable `put0` (mutable/HashMap.scala:238-254) inserts after every node whose `hash <= new hash`, so keys with equal
  `##` stay in first-seen order. `growTable` (:376-415) splits a chain into low and high lists and keeps that order.
  Confirmed.
- immutable: `updated` uses `Hashing.improve(key.##)`. `mergeTwoKeyValPairs` (HashMap.scala:913-938) puts a pair with
  one `##` into a single-child node chain that ends in a `HashCollisionMapNode(key0, key1)`. The collision node's
  `updated` appends (:1919). `ChampBaseIterator` (ChampCommon.scala) gives a node's payload first and then its
  sub-nodes depth first, in index order. Confirmed.
- **The trap.** A `##` held by two or more distinct keys is a SUB-NODE. Its keys come after the payloads of their
  level, even when no other `##` uses that 5-bit slot. Probe.scala modelled each `##` as one key, which is the natural
  reading of "keys with the same ## stay together". Its output differed from real `groupBy` on the first large input
  (the 16 "AaBB" same-hash strings came out before `37.0, 25.0` instead of after them). D4's text ("keys alone in their
  slot ... then each shared slot") is right only if two keys with one `##` count as a "shared slot". A competent
  implementer can read it either way.
- **Simpler and exact (Probe2.scala).** Do not reimplement the trie walk or copy `improve`. Build a real
  `immutable.HashMap` over at most two sentinel keys per distinct `##`:
  - Each sentinel's `hashCode` is that `##`, and its `equals` is identity.
  - Add the second sentinel only when that `##` has two or more distinct keys. This makes the same sub-node.
  - Iterate the map, and expand each first sentinel into its keys in first-seen order.

  Against `input.groupBy(identity).keys` this gave **trials=6000 fails=0**. Inputs were up to 2,000 distinct keys,
  mixed `Int`/`Long`/`Double`/`BigDecimal` (which merge as `==`), `null`, 16-way and prefixed same-hash string groups,
  random strings, and `Vector` tuple keys. The sentinel map has no large collision node (at most 2 entries per `##`),
  so it is about n log32 n. It needs no `private[collection]` copy, and the library itself decides the order.

**Q2 (D2/D3, cost and equality). The cost argument holds. `ValueOrder` as written is NOT consistent with `==` in three places, and one of them occurs on ordinary data.**
- Cost: one bucket per distinct `##` (in a `java.util.HashMap[Integer, _]`, whose bins treeify for `Integer`), a
  linear scan up to 8 keys, then an ordered index. That is n log n comparisons for every key kind. Each compare costs
  the key length, and the sorted entries of a nested map. No quadratic path found.
- **NaN on ordinary data (Probe4.scala).** 20 rows whose value is a separately boxed `NaN` give **20 groups** from
  `groupBy`, and `toSet.size`/`distinct.size` are 20. `BoxesRunTime.equals` is true only for the same box. NaN reaches
  cells through ordinary data: `CastStep.scala:90` maps the CSV text "NaN" to `Double.NaN` with a fresh box per row.
  So 9 or more NaN rows put 9 or more distinct keys under one `##` and switch on D3's ordered index **without any
  chosen values**. This contradicts D3's "never reachable with at most 8 keys per ##, so ordinary data keeps today's
  exact ==". D3 says only "NaN after all numbers". If NaN compares equal to NaN, groups merge and the output changes.
  If it never compares 0, even with the same box, then `dedupe keep=last`'s second-pass lookup (DedupeStep.scala:102-107)
  and `join`/`lookup` `get` break.
- **Scala `BigDecimal` against `Double` (Probe3.scala).** `BigDecimal("0.1") == 0.1d` is true and the two share a `##`
  by design, but their exact values compare 1. So "numbers compared by exact value" splits a pair that `==` merges
  today. This happens only past 8 keys in that `##` (chosen data), but D3 does not list it among its accepted
  differences. One order that agrees with `==` here and for `Float` against `Double` (`1.1f != 1.1d`) is
  `BigDecimal.decimal(d)` for `Float`/`Double` rather than the exact binary value. Plain `scala.BigDecimal(f: Float)`
  is wrong: it gives "1.1" for 1.1f.
- **`java.math.BigDecimal` (Probe3).** `1 == jBD(1)` is false (their `##` are 31 and 1), and `jBD(1) == jBD("1.0")` is
  false while `compareTo` is 0. `PipelineRowJson.anyToJsValue:35` admits `java.math.BigDecimal` cells. Treating it as
  "a number by exact value" merges keys that `==` keeps apart.
- Smaller: `(1,2) == Vector(1,2)` is false but `List(1) == Vector(1)` is true. "`Seq`s and `Product`s element by
  element" must rank tuples and seqs as different kinds. Dedupe's whole-row key is a `Vector[(String, Any)]`.

**Spec against design.** spec.md requires "For any input rows ... the same output rows, in the same order". design.md
Goals says "same groups ... for every input", yet D3 accepts a difference (`Long` beyond 2^53 against `Double`). That
is an internal contradiction.

**Q3 (enumeration).** I grepped `groupBy|distinct|toSet|mutable.|HashMap|HashSet|Map[Any|Set[Any|.contains|.toMap`
over `domain/steps/*.scala` and `domain/engine/*.scala`. Every line in the design's table is exact:
- AggregateStep:141, :160
- GroupByStep:77
- PivotStep:108, :118
- JoinStep:62 (plus `index.get` in `checkOutputSize`)
- LookupStep:98
- DedupeStep:102, :111
- WindowStep:209
- FillNullStep:210
- AssertStep:198

The remaining hits are keyed by names, config or row index:
- WindowStep:285-336 and WindowRolling:42-48 use `Int` row indices.
- LookupStep:90, JoinColumnNaming, FillNullStep:143/169 and UnionStep's key sets are names.
- ConvertFormatStep:118 uses a Java set of header strings.
- UpsertSourceStep defers its write. `DataSourceWriteBackOps` appends or replaces and does not key by value.
- PipelineRowJson:127 handles at most 3 kinds.

Nothing missed in the steps or in the engine code they call. HEL-2212's own fresh search (archived measurements.md:77)
lists the same two value sites outside its table (`AssertStep:198`, `PipelineRowJson:127`). The parked HEL-2215
worktree changes no file under `domain/steps/`. D6's refusal option would only read `SourceReadLimits.MaxSameHashNames`,
a file HEL-2215 changes. Reading it is fine. Editing it would hit C15.

Window's result is keyed by row index (WindowStep:213-235), so its group order does not matter. D5's "window iterates
in D4 order" is harmless but unneeded.

**Q4 (D1/D6, escalation framing). Correct.**
- D1 escalates any refusal with the numbers rather than choosing one (brief line 6, AC3).
- D6 measures `pivot`'s generated names first and puts `refuse-pivot-names` against `leave-reported` to the owner.
  Nothing is built before the answer.
- Pivot's names really do inherit the collision: String hash of `p + s` = h(p)·31^|s| + h(s), so same-length values
  with one `##` give names with one hash.
- The fallback is framed as the owner's call, not the lane's.

**Q5 (tasks).**
- Red first: task 1.4 commits the red specs and verbatim output before task 2, per C12.
- `testsupport.CpuTime.aboutAsFastAs` and `testsupport.SameHashNames` exist (backend/src/test/.../testsupport/).
- The before and after numbers use the same probe on a detached worktree (D7, C13 addition). 3 runs, median and spread
  (C17).
- Mutations are named per site (3.4), and the differential oracle copies today's implementation (3.1).
- Every touched step file is under 400 lines today (WindowStep 364 is the largest), and task 2.4 covers growth.
- Gap: task 3.1's generator does not require the cases that this report shows can diverge: NaN rows above 8, fractional
  `BigDecimal` against `Double`, `java.math.BigDecimal`, and a crowded bucket (more than 8 keys) that mixes `==`
  numbers of different types.

### Verdict: REFUTE

### Change Requests

1. **design.md D3, NaN.** Specify how `ValueOrder` and the bucket treat `NaN` so that the result equals today's
   box-identity behaviour: a different box is a distinct key, and the same box is the same key. This has to work for
   `get` (join, lookup) and for dedupe's second pass. Correct D3's claim that crossing the threshold needs chosen values:
   9 or more NaN rows from `cast` (CastStep.scala:90) do it on ordinary data. A simple option is to keep NaN keys out
   of the ordered index entirely, for example as an identity-keyed side list per bucket, but the design must state the
   mechanism.
2. **design.md D3, numeric order.** Define "exact value" so that it agrees with Scala `==` for every pair that can
   share a `##`:
   - Scala `BigDecimal` against `Double` (`BigDecimal("0.1") == 0.1d`).
   - `Float` against `Double`.
   - `java.math.BigDecimal`, which is `==` only through `equals`: scale-sensitive, and never equal to an `Int`.

   Name the exact conversion. Either list each remaining difference beside the `Long`/`Double` one with the reason,
   or remove it. Rank tuples (`Product`) and `Seq`s as different kinds.
3. **spec.md and design.md Goals.** Resolve the contradiction. Either the requirement's "For any input rows" (and
   Goals' "for every input") carries D3's stated exception, or D3 accepts no exception. The spec and the design must
   say the same thing.
4. **design.md D4.** Make the order mechanism unambiguous. Recommended: derive it from a real `immutable.HashMap` of
   sentinel keys. One sentinel per distinct `##`, plus a second sentinel when that `##` holds two or more distinct
   keys. Expand in first-seen order. That drops the copied `improve` and the hand-written trie walk. Probe2.scala
   (6,000 trials, 0 mismatches against `groupBy`) is in the lane scratch dir. If D4 keeps the reimplementation, state
   explicitly that a `##` held by two or more distinct keys is a sub-node, iterated after its level's payloads at every
   level down to the collision node. A one-key-per-`##` model is wrong, and Probe.scala reproduced exactly that
   mismatch.
5. **tasks.md 3.1 and 2.1.** Add to the differential generator and to the helper unit tests:
   - NaN rows past the threshold, as separate boxes and as a shared box.
   - Fractional `BigDecimal` against `Double` with the same value.
   - `java.math.BigDecimal` with different scales.
   - A crowded bucket of more than 8 keys that mixes `1`/`1L`/`1.0`/`BigDecimal(1)` with strings forced to `##` 1.

   Add to 3.4 a mutation that merges distinct NaN boxes, and check that one named test catches it.

### Non-blocking notes
- D5: `window` does not need D4 order, because results are keyed by row index (WindowStep:213-235). Plain bucket
  order is enough and costs less.
- D6: if the owner picks `refuse-pivot-names`, the shared constant lives in `SourceReadLimits.scala`, which the parked
  HEL-2215 worktree changes. Reading it is fine, editing it hits C15.
- `fillnull` mode keeps the first maximum because `maxBy` replaces only on a strictly greater value. D5 has this right.
  Keep the mutation in 3.4.
- Sites outside the steps (D8): report only, as proposed.

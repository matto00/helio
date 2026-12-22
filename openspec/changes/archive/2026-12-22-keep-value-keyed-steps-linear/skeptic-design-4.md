## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 92412ad1e5dd9728a1872057297648c2255b5ebd. The change dir is untracked and there are no code changes.
I read these in full: ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-value-keyed-steps/spec.md,
skeptic-design-3.md and the driver brief (`.concertino/scratch/driver/prompts/p2222.txt`).

Library sources I read (scala-library 2.13.15, the read-only copy in `scratch/HEL-2222/skeptic-design-2/src/`):
- immutable `HashMap.scala`: `get` :678-690, `getOrElse` :710-722, `updated` :742-760 (hash checked at :750), and
  the collision node's `get`/`updated` :1877-1921.
- mutable `HashMap.scala`: `getOrElseUpdate` :455-475, `put0` :238-258, `Node.findNode` :635-638.
- immutable `HashSet.scala`: insertion is hash-checked at :498, :547 and :2022.
- `math/BigDecimal.scala`: `computeHashCode` :373-381, `equals` :401-416.

Code I read on the base commit: `DedupeStep.scala:98-120`, `WindowStep.scala:205-215`, `FillNullStep.scala:205-216`,
`AssertStep.scala:195-200` and `AggregateStep.scala:135-165`.

Probe: `scratch/HEL-2222/skeptic-design-4/R4.scala`, compiled with scala-compiler 2.13.15 and run twice under
`nice -n 19`, one JVM at a time. Output is in `r4-run1.txt` and `r4-run2.txt`; `cmp` shows the two runs are
byte-identical. One correction: an earlier build of the probe tested `exact(f)==y` with `BigDecimal(Double)`, which is
`decimal`, not exact. It printed `false`. I fixed it to use `java.math.BigDecimal(double)`, and the saved output is
from the fixed build.

### What I verified (with evidence)

**Round 3's change requests: all addressed.**
1. **CR1 (join/lookup rule based on `##`): addressed.**
   - D3a defines `H(a, b)` as `a == b && a.## != b.##`.
   - Item 2 says an `H` pair never matches after the change, and names both rounding pairs and exactly-equal pairs
     beyond the `Long` range.
   - The spec's second exception says the same.
   - Task 3.1 pins `BigDecimal("4E19")`/`4.0E19`.
2. **CR2 (crowded-bucket difference in join/lookup): addressed.**
   - D3a item 2 has the sentence "An `R` pair with one `##` stops matching when the right side's `##` is crowded".
   - The spec's first exception says "in `join` and `lookup` MAY fail to match".
   - 3.1 adds a lookup pin.
3. **CR3 (R as a predicate, one threshold): addressed.**
   - `R(a, b)` is now an executable predicate, word for word what round 3's probe used.
   - "Crowded" is defined once as "9 or more distinct keys", consistent with D2 ("at its 9th key") and the spec ("9 or
     more").
   - Round 3's notes were also taken: the mutation now says "fractional", the converse mutation was added, and `Seq`
     is matched before `Product`.

**The focus question, part 1: are R and H a complete account of the differences?**
- **Grouping is complete at the pair level.**
  - Today's `groupBy` checks the hash in both stages: mutable `findNode` :636 (`h == _hash && k == _key`), and the
    immutable fold `updated` :750 (`key0UnimprovedHash == originalHash && key0 == key`). So an `H` pair is two groups
    today, as D3a item 1 says.
  - `count_distinct` uses `toSet` (immutable HashSet insertion checks the hash at :498/:547). `dedupe` uses
    `mutable.Map`/`mutable.Set`, and `assert unique` uses `distinct` (a mutable set). All of these check the hash, so
    item 1's "today and after" holds for every grouping-family site.
  - Inside one `##`, today's mutable chain keeps insertion order (`put0` :245-255) and matches the first `==` key.
    D2's linear scan in first-seen order is the same rule. Past the threshold, a lookup reaches every earlier key that
    is `==` and not split by `Canon`.
  - Round 3 probed same-`##` `Canon` splits (10,438, all inside `R`). Together with that, the only pair-level
    difference is the crowded `R` split. Item 1 is correct.
- **Join/lookup is complete at the pair level.**
  - Today's `get` compares with `==` at a payload slot and does not check the hash (:684-685). The collision node
    checks the hash and then takes the first `==` match (:1877-1881).
  - After the change, matching is by `##`, and then by linear scan or `Canon`. So the differences are exactly: an `H`
    pair never matches, and a crowded same-`##` `R` pair can stop matching. Item 2 is correct.
- **One consequence is not stated: a split value re-homes (narrow, chosen values only, NOT blocking).**
  - `==` is not transitive, so the value that leaves its old group, or stops matching its old key, can join or match
    a *different* key that it equals exactly, and that key's row output changes too.
  - Probe F2 (r4-run1.txt) uses one `##` (33554432) and three values:
    - `x2 = Long 2^57+2^32+1`
    - `f = Float 2^57`
    - `y = Long 2^57`
    - Their relations: `x2==f`, `f==y`, `x2!=y`, and `f` is exactly `y`.
  - Today, with 8 same-`##` fillers present, `groupBy` gives `{x2:[x2,f]}, {y:[y]}`.
  - D3 applied by hand gives `{x2:[x2]}, {f:[f,y]}`:
    - `f`'s `Canon` (2^57) does not equal `x2`'s, so `f` becomes a new key.
    - `y`'s `Canon` equals `f`'s, and `y == f`, so `y` joins `f`.
    - So `y`'s output group key changes from the `Long` `y` to the `Float` `f`, although `y` belongs to no `R` or `H`
      pair.
  - Join/lookup has the same shape: in a crowded right index, a left `f` matches right `y` where today it matched `x2`.
  - D3a's items describe only the split ("splits", "stops matching"), not where the value goes.
  - This does not threaten the build or the tests:
    - The algorithm is fully specified, so the outcome is determined.
    - 3.1's oracle excludes every input that holds an `R` pair, which covers every input where this can happen.
    - It needs `Float` (or `Double` >= 2^53) cells and chosen crowding, the same class as the accepted split.
  - Non-blocking note 2 is one sentence that states it.

**The focus question, part 2: does the spec say the same thing as D3a? Not quite, in one sentence (narrow, see verdict).**
- spec.md, "Value-keyed steps give the same output as before", says: "values that compare equal today (including
  equal numbers of different types) SHALL still fall in one group". That is false of today's behaviour for `H` pairs,
  and D3a item 1 itself says an `H` pair is "two groups today and after".
- Probe F1 (r4-run1.txt) uses ordinary, unchosen values: `Long 9007199254740993` (`##` 2097153) and `Double 2^53`
  (`##` 2097152).
  - `==` is `true`.
  - Today's `groupBy` gives `groups=2`.
  - Today's one-key join index does not match them.
- So the spec's own two SHALLs ("same output as before" and "compare equal → one group") cannot both hold on this
  input. The sentence is also unsatisfiable on a non-transitive triple (F2: no grouping puts all three equal pairs in
  one group).
- The design, the tasks and the main SHALL all point the same way, toward "same as today", so an implementer
  following D3a builds the right thing. The defect is in the archived contract text, not in the plan.
- A related gap in the tests: D3a/3.1 exclude inputs holding an `H` pair from the oracle for *every* step. For the
  grouping-family steps that throws away the very inputs that would prove item 1's "two groups today and after", and
  no pin test covers it. See non-blocking note 3.

**Other checks**
- AC1 to AC5 each still trace to a task:
  - AC1 to 1.2;
  - AC2 to 1.1 and 1.4;
  - AC3 to D1, D6 and 1.3;
  - AC4 to 2.2, 3.1 and 3.2;
  - AC5 to 1.4 and 3.3.
- Red is committed before implementation (1.4) and the same harness runs before and after (D7).
- The D1/D6 escalation framing still matches brief line 6 and AC3: no refusal is chosen by the lane, and the pivot
  names question goes to the owner with numbers.
- The site lines cited in the Context table match the base code I read: Dedupe :102/:111, Window :209, FillNull :210,
  Assert :198, Aggregate :141/:160.
- No placeholders, TBDs or deferred blocking decisions. D6 is an explicit owner escalation, and nothing is built
  before the answer.
- tasks.md "Standing Constraints" restate the brief, including C1b (settings.local.json) and C15 (HEL-2215 files).

### Verdict: CONFIRM

The approach, the algorithm and the test plan are sound and executable. R and H are a complete pair-level account of
every difference, for grouping and for join/lookup, and the oracle exclusion by predicate is sound. What remains is
narrow:
- one spec sentence that overstates "compare equal → one group" (note 1);
- an unstated re-homing consequence of the accepted split (note 2);
- a coverage gap for `H` pairs in grouping (note 3).

None of them can lead the executor to build the wrong thing. All three are text or test additions that fit inside
tasks 2.1 and 3.1, so another design round for them is not worth it. **However, note 1 must be fixed before the
final gate.** It is a SHALL that the shipped behaviour would contradict on ordinary data, and the final gate should
treat it as spec-divergence if it is still there. I recommend the orchestrator add it to tasks.md as an explicit
checkbox.

### Non-blocking notes
1. **(Fix before final: spec text.)** In spec.md, replace "values that compare equal today (including equal numbers
   of different types) SHALL still fall in one group" with wording that states today's rule. For example: "values
   that fall in one group today (equal values with the same hash code, including equal numbers of different types
   such as `1` and `1.0`) SHALL still fall in one group, and two equal numbers with different hash codes (for example
   the integer 2^53+1 and the decimal 2^53) SHALL still fall in two groups." Add a matching scenario.
2. **D3a and the spec's first exception: state the re-homing.** Add: "A value split from (or no longer matching) a key
   it equals only through rounding falls into (or matches) a key it equals exactly, if one is present; that key's
   group then includes it." This is evidenced by F2 above.
3. **Task 3.1: do not exclude `H` pairs from the oracle for the grouping-family steps.** Exclude `H` only for
   `join`/`lookup`, and add a pin that `aggregate` keeps `9007199254740993L`/`9007199254740992.0` as two groups, as
   today. The design asserts "no difference" there, so the oracle should prove it rather than skip it.
4. D2 does not say which side of `==` the new key sits on. Today it is `newKey == existingKey` (`put0` :246,
   `findNode` :636). Scala's numeric `==` is symmetric, so this is cosmetic, but matching the library's order costs
   nothing.

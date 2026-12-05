package com.helio.services.workspace

import com.helio.api.protocols.workspace.{WorkspaceContextColumn, WorkspaceContextColumnStats, WorkspaceContextJoinHint, WorkspaceContextOutput}
import com.helio.domain.model.DataFieldType

private[workspace] trait WorkspaceContextJoinHints { this: WorkspaceContextComputations =>

  /** `computeJoinHints`'s per-name-bucket candidate cap (HEL-374 design.md
   *  D2) — enforced AFTER the `columnStats`-membership candidacy restriction,
   *  so this bounds comparisons, not candidate gathering itself. Stable-sorted
   *  by `(outputId, column)` before truncation (deterministic). Self-approved
   *  tunable, no existing codebase precedent. */
  private val MaxColumnsPerNameBucket: Int = 50

  /** `computeJoinHints`'s output cap (HEL-374 design.md D2) — sorted by
   *  confidence descending, `(leftOutputId, leftColumn, rightOutputId,
   *  rightColumn)` ascending tie-break, before truncation. Self-approved
   *  tunable, no existing codebase precedent. */
  private val MaxJoinHints: Int = 50

  /** `computeJoinHints`'s confidence-damping floor (HEL-374 design.md D2,
   *  post-design-gate human-review fix): a pair's `evidenceWeight` reaches
   *  `1.0` once BOTH sides' `distinctCount` is at or above this — below it,
   *  `evidenceWeight` scales down linearly, damping the value-overlap boost
   *  so two unrelated low-cardinality identifier columns that coincidentally
   *  share the same small example-value set (e.g. sequential integers
   *  `1..5`, common in small/demo data) cannot read as near-certain. Self-
   *  approved tunable, no existing codebase precedent. */
  private val MinDistinctForFullConfidence: Int = 20

  /** One join-hint candidate: an `identifier`-role column that also has a
   *  `columnStats` entry (HEL-374 design.md D2's round-1-fix candidacy
   *  restriction — see `computeJoinHints`), paired with the owning
   *  Output's id and the `columnStats` needed for the confidence
   *  computation. Not part of the wire shape, purely an internal grouping
   *  helper. */
  private final case class JoinCandidate(outputId: String, column: WorkspaceContextColumn, stats: WorkspaceContextColumnStats)

  /** Declared-type bucket for join-hint pairing (design.md D2): only columns
   *  in the SAME bucket are ever compared (numeric-ish vs. numeric-ish,
   *  string-ish vs. string-ish, timestamp vs. timestamp) — a cross-type
   *  identifier join (e.g. a string-typed id vs. an integer-typed id) is a
   *  stated, accepted miss (design.md Risks), not silently mismatched to a
   *  spurious pair. An unparseable `dataType` buckets with its own literal
   *  string, so two columns with the same unrecognized `dataType` can still
   *  pair, but never with a recognized type. */
  private def typeBucket(dataType: String): String = DataFieldType.fromString(dataType) match {
    case Some(DataFieldType.IntegerType) | Some(DataFieldType.FloatType)         => "numeric"
    case Some(DataFieldType.StringType)                                         => "string"
    case Some(DataFieldType.TimestampType)                                      => "timestamp"
    case Some(DataFieldType.BooleanType)                                        => "boolean"
    case Some(DataFieldType.StringBodyType) | Some(DataFieldType.BinaryRefType) => "content"
    case None                                                                   => s"unknown:$dataType"
  }

  /** Jaccard overlap of two already-truncated `compactPrint` example-value
   *  sets (design.md D2). Guards its own divide-by-zero explicitly, at the
   *  terminal boundary where the value is computed (carried finding #3 — ask
   *  what happens on the empty-vs-empty case before writing the guard, not
   *  just at it): an empty-vs-empty pair (e.g. two all-null identifier
   *  columns) yields `0.0`, not a fabricated `NaN`. */
  private def jaccard(left: Set[String], right: Set[String]): Double = {
    val union = left ++ right
    if (union.isEmpty) 0.0 else (left intersect right).size.toDouble / union.size.toDouble
  }

  /** Confidence for one candidate pair (HEL-374 design.md D2, post-design-gate
   *  human-review fix): `0.5 + 0.5 * jaccard * evidenceWeight`, NOT raw
   *  `0.5 + 0.5 * jaccard`. Raw Jaccard over ≤5 example values saturates
   *  trivially — two UNRELATED identifier columns that happen to hold small
   *  sequential integers (`1,2,3,4,5`, an overwhelmingly common shape for
   *  surface ids in small/demo/test data) would otherwise read as
   *  `confidence = 1.0` on pure coincidence. `evidenceWeight` dampens the
   *  value-overlap boost by cardinality evidence, reusing `distinctCount`
   *  (`columnStats` already computes it — no new computation, no new fetch):
   *  a column whose sampled `distinctCount` is small can contribute only a
   *  fraction of full evidence weight regardless of how completely its
   *  ≤5 example values overlap; a well-evidenced identifier column (typically
   *  `distinctCountCapped: true`) reaches `evidenceWeight = 1.0` quickly, so a
   *  real match can still reach the top of the scale. Rounded via the
   *  EXISTING `roundToFourDecimals` (reused verbatim, per carried finding #1
   *  — safe by inspection here since the domain is bounded `[0.5, 1.0]`). */
  private def joinHintConfidence(left: JoinCandidate, right: JoinCandidate): Double = {
    val leftValues  = left.stats.exampleValues.map(_.compactPrint).toSet
    val rightValues = right.stats.exampleValues.map(_.compactPrint).toSet
    val evidenceWeight =
      math.min(1.0, math.min(left.stats.distinctCount, right.stats.distinctCount).toDouble / MinDistinctForFullConfidence)
    roundToFourDecimals(0.5 + 0.5 * jaccard(leftValues, rightValues) * evidenceWeight)
  }

  /** Bounded, precision-favoring cross-Output joinability hints (HEL-374
   *  design.md D2) — a pure post-processing step over `dataTypes` (a legacy-named
   *  `Vector[WorkspaceContextOutput]`, not the retired `DataType` model), the exact
   *  structures `assemble` already built; no new DB access, no new `Future`
   *  step (wired once, after the `Future.traverse` that builds `dataTypes`
   *  completes — design.md D3).
   *
   *  **Candidate gathering (design-gate round-1 fix, the central cost-bound
   *  requirement)**: a column is a candidate iff its `semanticRole ==
   *  "identifier"` AND its owning Output's `columnStats` contains an entry for it
   *  — NOT gathered from `columns` alone, which is built from the Output's
   *  entire unbounded declared field list. `columnStats` is independently
   *  capped at `SampleColumnLimit` (40) by `computeColumnStats`'s own
   *  enumeration, so requiring membership in it genuinely bounds candidates
   *  to ≤40 per Output (verified by construction, not assumed). At HEL-374's
   *  original writing this also excluded a source-companion DataType (whose
   *  `columnStats` was always empty) with no separate `pipelineOutput` filter;
   *  post-HEL-904 no source-companion entry exists at all (every entry is a
   *  pipeline Output), so that exclusion clause is now vacuous rather than load-
   *  bearing. Guarantees every candidate has `exampleValues` available for the
   *  confidence computation.
   *
   *  **Bounding the comparison work**: candidates are grouped by normalized
   *  name (`normalizedNameTokens`, reused verbatim from the semantic-role
   *  name heuristic — one implementation, not a forked copy); each bucket is
   *  capped at `MaxColumnsPerNameBucket`, stable-sorted by `(outputId,
   *  column name)` before truncation (deterministic, not iteration-order-
   *  dependent). Only cross-Output, same-declared-type-bucket pairs are
   *  compared. Worst case: `Page.Default` (200) Outputs × `SampleColumnLimit`
   *  (40) candidates each = 8,000 candidate columns; each compared against at
   *  most `MaxColumnsPerNameBucket - 1` (49) same-bucket peers ⇒ ≤ 392,000
   *  pairwise comparisons, each an O(1)-ish Jaccard over ≤5-element sets — no
   *  DB I/O, sub-second CPU, independent of how many buckets exist.
   *
   *  `private[services]` so this can be pure-unit-tested directly (tasks.md
   *  5.2), mirroring `sanitizeSampleRows`/`computeColumnStats`. */
  private[services] def computeJoinHints(dataTypes: Vector[WorkspaceContextOutput]): Vector[WorkspaceContextJoinHint] = {
    val candidates: Vector[JoinCandidate] = dataTypes.flatMap { dt =>
      dt.columns
        .filter(c => c.semanticRole == "identifier" && dt.columnStats.contains(c.name))
        .map(c => JoinCandidate(dt.id, c, dt.columnStats(c.name)))
    }

    val buckets: Map[String, Vector[JoinCandidate]] =
      candidates.groupBy(c => normalizedNameTokens(c.column.name).mkString(""))

    val hints: Vector[WorkspaceContextJoinHint] = buckets.values.flatMap { bucket =>
      val capped = bucket.sortBy(c => (c.outputId, c.column.name)).take(MaxColumnsPerNameBucket)
      for {
        i <- capped.indices
        j <- (i + 1) until capped.size
        a  = capped(i)
        b  = capped(j)
        if a.outputId != b.outputId
        if typeBucket(a.column.dataType) == typeBucket(b.column.dataType)
      } yield {
        // Canonical (left, right) assignment (design.md D2): the
        // lexicographically smaller outputId is always left — one hint per
        // unordered pair, never two.
        val (left, right) = if (a.outputId < b.outputId) (a, b) else (b, a)
        WorkspaceContextJoinHint(
          leftOutputId  = left.outputId,
          leftColumn      = left.column.name,
          rightOutputId = right.outputId,
          rightColumn     = right.column.name,
          confidence      = joinHintConfidence(left, right)
        )
      }
    }.toVector

    hints
      .sortBy(h => (-h.confidence, h.leftOutputId, h.leftColumn, h.rightOutputId, h.rightColumn))
      .take(MaxJoinHints)
  }
}

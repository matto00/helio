package com.helio.domain.engine

import com.helio.domain.connectors.PagingCheck
import com.helio.domain.steps.StepConfigError
import PipelineRowJson.Row

/** HEL-859 (design.md Decisions 1-3): wraps a step-execution failure with the
 *  failing step's id and kind, plus a curated `reason`. `reason` is derived by
 *  an allowlist — the underlying exception's `getMessage` when and only when
 *  it is an `IllegalArgumentException` (the type every step's own hand-written
 *  config validation throws), else a fixed non-descriptive string. `cause` is
 *  retained so server-side logging still sees the full throwable. `message`
 *  is what `PipelineRunService` forwards to the client, so it deliberately
 *  contains no more than the curated `reason` — never `cause.toString`, never
 *  a class name.
 *
 *  HEL-913 (design.md R5/R11, tasks 6.1/6.3): `lanePath` is the runtime graph path from the
 *  failing step's originating root to itself, R5's format (`root:<rootId> > s1 > s4`), composed
 *  into `getMessage` when non-empty. Defaulted to `""` (omitted from the message entirely) so
 *  every pre-existing construction site (including the flat, test-only `executeWithStepCounts`
 *  oracle, which has no root/graph context to build one from) is unaffected — only
 *  `executeTree`'s real per-node evaluation supplies it. */
final class StepExecutionException(val stepId: String, val stepKind: String, val reason: String, cause: Throwable, val lanePath: String = "")
    extends Exception(
      if (lanePath.nonEmpty) s"Pipeline execution failed at step $stepId ($stepKind) [path: $lanePath]: $reason"
      else s"Pipeline execution failed at step $stepId ($stepKind): $reason",
      cause
    ) {

  /** HEL-1147: true exactly when the failure is a step-configuration problem (the cause is a
   *  [[StepConfigError]]) -- not data, reference, provider or engine failures. */
  val isStepConfigError: Boolean = cause.isInstanceOf[StepConfigError]
}

object StepExecutionException {

  /** Build a [[StepExecutionException]] from a failed step's throwable,
   *  applying the Decision 3 allowlist. If `cause` is already a
   *  `StepExecutionException` (e.g. a nested engine invocation), it is
   *  returned unchanged rather than double-wrapped. */
  def from(stepId: String, stepKind: String, cause: Throwable, lanePath: String = ""): StepExecutionException = cause match {
    case already: StepExecutionException => already
    case iae: IllegalArgumentException   => new StepExecutionException(stepId, stepKind, iae.getMessage, cause, lanePath)
    case other                           => new StepExecutionException(stepId, stepKind, "step execution failed", other, lanePath)
  }
}

/** Per-read truncation stats (HEL-861, design D5) — `SourceReadStats(false, None)` for every
 *  uncapped kind (static/CSV/text/PDF/image), which is factually correct: those paths apply no
 *  cap. REST and SQL populate it from their `FetchOutcome`. */
final case class SourceReadStats(truncated: Boolean, availableRowCount: Option[Long], pagesFetched: Option[Int] = None, pagingCheck: Option[PagingCheck] = None, rowCap: Int = SourceReadLimits.DefaultRowCap, objectsRead: Option[Int] = None,
  // HEL-606: a webhook source in `incremental` mode that has dropped its oldest rows. NOT `truncated`: `truncated` means the source holds
  // more rows than this read returned; here the read returned everything it holds.
  olderRowsDropped: Option[Long] = None,
  // HEL-2279: an incremental SQL source whose database holds new rows its last sync did not read. NOT `truncated`, as above.
  moreRowsWaiting: Boolean = false) {
  /** Whether a run over this read must say its results cover only part of the data: rows left unread, or dropped before it. */
  def partial: Boolean = truncated || olderRowsDropped.isDefined || moreRowsWaiting
}

/** HEL-905 (design.md Decision 8): the Phase-1 graph invariant was violated by the given step
 *  tree, identified by the offending node's id string (`"root"` for the virtual pipeline root)
 *  and a curated `message`. Never silently picks a child -- rejects the whole run before any
 *  step evaluates.
 *
 *  HEL-911 (design.md "Engine contract" item 1): the Phase-1 fence this error protected --
 *  "at most one position=0 child" / "no position>=1 child below a tail" -- is deleted at all
 *  three enforcement sites (this engine's own former `validateGraph` pre-flight,
 *  `PipelineStepRepository.executionOrder`'s HEL-930 guard, and `PipelineService`'s mapping
 *  arm). This type is KEPT, not removed, because it is still a live wire/API-error shape a
 *  caller may be matching on; nothing in this codebase raises it any longer. */
final case class InvalidGraph(message: String) extends Exception(message)

/** HEL-911 (design.md Engine contract items 6a/7): a `lane`-kind `secondaryInput` formed a
 *  cycle (referenced the referencing step itself or one of its own ancestors), or named a
 *  step that does not exist or belongs to a DIFFERENT pipeline. Raised defensively at run
 *  time -- `PipelineService` performs the same checks at write time with a 400 naming the
 *  cycle/violation, so this is a backstop for data that reached the table by some other
 *  path, per design.md's "both arms required" rule. */
final case class LaneReferenceError(message: String) extends Exception(message)

/** HEL-913 design.md R4: a node in the pipeline graph is either one of the pipeline's own
 *  roots, or a step. Replaces the pre-multi-root `Option[String]` keying (`None` = "the"
 *  virtual root) -- under multi-root there is no single root to default to, so the sentinel
 *  must name WHICH root. Every node's frame in [[TreeWalkResult.nodeOutcomes]], every lane
 *  reference resolution, and every root-bound Output/snapshot/ref lookup keys on this type. */
sealed trait NodeKey
final case class RootKey(rootId: String) extends NodeKey
final case class StepKey(stepId: String) extends NodeKey

/** HEL-905 (design.md Decision 1/2): the result of a full tree walk -- `rows`/`stepCounts` mirror
 *  the pre-tree-walk engine's return shape exactly (the terminal frame of the lowest-positioned
 *  root's trunk, per R10; per-step counts, trunk + tails); `nodeOutcomes` is the per-node map
 *  (Decision 1), keyed by [[NodeKey]] (HEL-913 R4 -- supersedes the old `Option[String]`/
 *  `None`-means-root keying). */
final case class TreeWalkResult(
    rows: Seq[Row],
    stepCounts: Map[String, Long],
    nodeOutcomes: Map[NodeKey, NodeOutcome]
)

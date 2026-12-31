package com.helio.api.protocols.pipelines

import spray.json._

// HEL-1983: the run, assertion, truncation and preview response case classes,
// moved verbatim from `PipelineProtocol.scala` (same package: no import-site change); every implicit format
// for these types stays in the protocol trait of that file.

final case class RunSubmitResponse(runId: String)
final case class RunStatusResponse(
    runId: String,
    status: String,
    rows: Option[JsValue],
    error: Option[String],
    rowCount: Option[Int] = None,
    rowsTruncated: Option[Boolean] = None
)
/** `GET /api/pipelines/:id/runs/latest` response (HEL-1174, design.md Decision 2): the
 *  pipeline's single most recent `pipeline_runs` row, read from the durable table rather than
 *  the ephemeral SSE/in-memory-cache layer -- the reconciliation source of truth a (re)connecting
 *  subscriber reads so a terminal outcome published while it was disconnected is never
 *  permanently lost. Deliberately its OWN small type, not a reuse of `PipelineRunRecord`
 *  (run-history's row shape) -- `history` also joins each run's assertion rows, real DB work this
 *  reconciliation path would otherwise trigger on every SSE (re)connect.
 *
 *  `finishedRuns` is the newest succeeded and newest finished run by completion, once when they are the same, empty
 *  when none has finished: the newest run alone (by start) can be a failed, dry or running one that hides a success. */
final case class LatestRunResponse(
    id: String,
    status: String,
    completedAt: Option[String],
    rowCount: Option[Int],
    errorLog: Option[String],
    finishedRuns: Vector[FinishedRunSummary]
)
/** One entry of `LatestRunResponse.finishedRuns`, the shape `event: latest-runs` of the run stream uses. */
final case class FinishedRunSummary(runId: String, status: String, ageMs: Long)
/** One failing assertion rule's detail (HEL-576, design.md Decision 1) --
 *  `AssertionSummary.failures` carries only the FAILED results; a passing
 *  result is just a count, never a detail. Mirrors
 *  `PipelineRunAssertionRow`'s `kind`/`field`/`severity`/`message` shape,
 *  minus `stepId`/`passed`/`observed` (not needed by the Run History UI's
 *  expandable failing-rules list). */
final case class AssertionFailureDetail(
    kind: String,
    field: Option[String],
    severity: String,
    message: Option[String]
)
/** Per-run pass/fail-by-severity assertion summary (HEL-576, design.md
 *  Decision 1). Non-optional and zero-valued (not `Option`-wrapped) for a run
 *  with no `assert` steps -- mirrors `stepRowCounts: Map[String, Long] =
 *  Map.empty`'s existing empty-collection-default convention rather than
 *  introducing a new "maybe absent" pattern for the frontend to null-check. */
final case class AssertionSummary(
    passed: Int = 0,
    warnFailed: Int = 0,
    errorFailed: Int = 0,
    failures: Vector[AssertionFailureDetail] = Vector.empty
)
/** `triggeredByTokenId` (HEL-369): the id of the PAT that authenticated an
 *  external trigger (`POST /api/hooks/run`), or absent for every other
 *  trigger source -- the audit read path this ticket's acceptance criteria
 *  ask for (no new endpoint; existing `GET /api/pipelines/:id/run-history`).
 *  `assertions` (HEL-576, design.md Decision 1): the run's pass/fail-by-
 *  severity assertion summary, zero-valued for a run with no `assert` steps.
 *  `truncation` (HEL-873): absent means NOT RECORDED -- predates this capability, or the run
 *  never reached a terminal status -- a distinct state from `truncated = false`, never collapsed
 *  into it. See [[RunTruncationRecord]]'s own doc for the full three-state contract. Declared
 *  BEFORE `assertions` below (not after) so `check-schema-drift.mjs`'s naive case-class parser --
 *  which truncates its param capture at the first unmatched `)`, i.e. `AssertionSummary()`'s own
 *  closing paren -- still sees it; a field placed after `assertions` would silently vanish from
 *  that check. */
final case class PipelineRunRecord(
    id: String,
    pipelineId: String,
    status: String,
    startedAt: String,
    completedAt: Option[String],
    rowCount: Option[Int],
    errorLog: Option[String],
    triggerSource: String,
    triggeredByTokenId: Option[String] = None,
    truncation: Option[RunTruncationRecord] = None,
    assertions: AssertionSummary = AssertionSummary()
)
/** `GET /api/outputs/:id/assertion-status` response (HEL-576, design.md
 *  Decision 6; retargeted from the retired `GET /api/types/:id/assertion-status`
 *  by HEL-906 task 2.5): `invalid` is true when the Output's own node (its
 *  `NodeRef.stepId` -- `None` means the pipeline's raw source, which never has
 *  an `assert` step and is therefore always `invalid = false`) has at least
 *  one persisted error-severity failed assertion on the pipeline's latest
 *  NON-DRY run; `failedRuleCount` is the count of such failures, scoped to
 *  that step alone (not the whole run). */
final case class AssertionStatusResponse(
    outputId: String,
    invalid: Boolean,
    failedRuleCount: Int
)
/** One truncated read reported on a run result (HEL-861, design D8) -- one entry per truncated
 *  read, primary source included, so a caller can tell WHICH source was cut and by how much. */
final case class TruncatedReadResponse(
    dataSourceName: String,
    rowsRead: Long,
    availableRowCount: Option[Long],
    // HEL-1013: `Some(n)` only for a paged read that stopped at the cap; omitted on the wire when absent.
    pagesFetched: Option[Int],
    rowCap: Int, // HEL-1012: the cap this read was held to, always present
    // HEL-583: `Some(n)` only for a multi-object read that left matching objects out; omitted on the wire when absent.
    objectsRead: Option[Int] = None,
    // HEL-606: `Some(n)` only for an incremental webhook source that has dropped `n` older rows; omitted on the wire when absent.
    olderRowsDropped: Option[Long] = None,
    // HEL-2279: `true` only for an incremental SQL source with new rows its last sync did not read; omitted on the wire when absent.
    moreRowsWaiting: Option[Boolean] = None
)

/** The persisted three-state truncation signal on a `PipelineRunRecord` (HEL-873, design.md
 *  Decision 2). `truncated` is run-wide, derived as `reads.nonEmpty` -- never stored as an
 *  independently-writable flag, so it cannot disagree with `reads`. `primaryAvailableRowCount`
 *  is PRIMARY-source-scoped (matching `RunResultResponse.sourceAvailableRowCount`'s own scoping,
 *  renamed per HEL-890's convention) and is persisted VERBATIM alongside `reads`, never inferred
 *  from it (evaluation-1.md CR1): `truncationFields` prepends the primary's own entry to `reads`
 *  ONLY when the primary itself was truncated, so on a complete-primary/truncated-secondary run
 *  `reads.head` is an unrelated secondary source -- reading `primaryAvailableRowCount` off
 *  `reads.headOption` would silently publish that secondary's count under a primary-scoped name,
 *  which is exactly the "plausible number with nothing to distrust it" this capability exists to
 *  remove. `reads` is always present when this record itself is present -- empty on a recorded,
 *  complete run, per HEL-890's "present-and-empty beats absent". `notice` is recomposed from
 *  `reads` by the same `PipelineRunService.composeTruncationNotice` the live run result uses,
 *  never a second, independently-stored phrasing.
 *
 *  This whole record being ABSENT (`Option.empty` on `PipelineRunRecord.truncation`) is the
 *  distinct "not recorded" state -- a run persisted before this capability shipped, or one that
 *  has not yet reached a terminal status. It is never confusable with `truncated = false`,
 *  because there is no record at all to read a `false` off of. */
final case class RunTruncationRecord(
    truncated: Boolean,
    primaryAvailableRowCount: Option[Long],
    reads: Vector[TruncatedReadResponse],
    notice: Option[String],
    // HEL-1901: one entry per source whose paged read stopped after page one without an error. Absent means not recorded,
    // never an empty array, and an empty array means recorded with none. No parentheses in this comment: the schema
    // drift check cuts a case class parameter list at the first closing parenthesis.
    pagingStops: Option[Vector[PagingStopResponse]] = None
)

/** HEL-1901: one paged REST source that stopped early in a run. `message` is composed when the record is read; the
 *  source id is persisted for deduplication but never returned. */
final case class PagingStopResponse(
    dataSourceName: String,
    reason: String,
    rowsRead: Long,
    message: String,
    requestedPageSize: Option[Int] = None,
    returnedPageSize: Option[Int] = None,
    path: Option[String] = None
)

/** `runId` (HEL-369) surfaces the persisted run's id so `HookTriggerService`
 *  can return it to an external caller; `None` only for `previewStep`
 *  (no run is persisted for a step preview). `blocked`/`blockedReason`
 *  (HEL-570, design.md Decision 8): `blocked` is `true` when the run
 *  completed execution without exception but was withheld from writing the
 *  Output's row snapshot by the assert fail-policy (see `pipeline-assert-fail-policy`);
 *  `blockedReason` carries the same summary persisted as the run's `errorLog`.
 *  Both default-valued so no existing positional construction breaks.
 *
 *  HEL-861 (design D4/D8): `sourceTruncated` is run-WIDE -- true if ANY read in the run
 *  (primary or a `join`/`union`/`lookup` secondary source) was truncated by the row cap.
 *  `sourceAvailableRowCount` is scoped to the PRIMARY source only, and only when its driver
 *  could measure a true total (REST always can; SQL never can) -- never a run-wide total.
 *  `truncationNotice` is composed once, server-side, and is `None` when nothing was truncated,
 *  so every surface (API, MCP, UI) reads the identical, already-correct sentence.
 *  `sourceRowCount` keeps its pre-existing meaning (rows actually read) unchanged.
 *  `truncatedReads` (HEL-890): the per-source detail backing `sourceTruncated` -- it includes
 *  the PRIMARY source's own entry when the primary itself was truncated (so a one-entry vector is
 *  not necessarily a secondary), and is the empty vector, never omitted, when nothing in the run
 *  was truncated. */
final case class RunResultResponse(
    rows: Vector[JsObject],
    rowCount: Int,
    stepRowCounts: Map[String, Long] = Map.empty,
    sourceRowCount: Long = 0L,
    runId: Option[String] = None,
    blocked: Boolean = false,
    blockedReason: Option[String] = None,
    sourceTruncated: Boolean = false,
    sourceAvailableRowCount: Option[Long] = None,
    truncationNotice: Option[String] = None,
    truncatedReads: Vector[TruncatedReadResponse] = Vector.empty,
    rowsTruncated: Boolean = false
)

object RunResultResponse {

  /** HEL-1696: a run-result body carries at most this many rows; `rowCount` is the frame's true total. */
  val PreviewRows = 10

  /** The preview of a frame's rows: `(first PreviewRows rows, total, rowsTruncated)`. The one definition every
   *  `RunResultResponse` builder uses, so the flag is `true` exactly when `rowCount` exceeds `rows.size`. */
  def preview(allRows: Vector[JsObject]): (Vector[JsObject], Int, Boolean) =
    (allRows.take(PreviewRows), allRows.size, allRows.size > PreviewRows)
}

/** `POST /api/pipelines/:id/preview?outputId=` response (HEL-906 cycle 10) -- ONE entry per
 *  previewed Output, `preview` reusing the pre-existing single-node `RunResultResponse` shape
 *  unchanged. */
final case class OutputPreviewEntry(outputId: String, preview: RunResultResponse)

/** The uniform envelope BOTH preview arms return: `outputId` present narrows this to exactly
 *  one entry; `outputId` absent fans out to every Output on the pipeline. A caller (P1.4's MCP
 *  `preview_outputs(pipelineId, outputId?)` tool) has exactly one response shape to parse
 *  either way. */
final case class PipelinePreviewResponse(outputs: Vector[OutputPreviewEntry])

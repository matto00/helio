package com.helio.services.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository.{DatasetRowRow, RowListPage}
import com.helio.services.pipelines.{AutoRunTriggerService, EvaluatedPipeline}
import spray.json._

import java.time.Instant

/** HEL-1077 design.md D6: one persisted row's `id`/`seq`/`updatedAt` -- deliberately NOT the raw
 *  `DatasetRowRow` (never leaks the infra row's `data`/`dataSourceId` fields to the route layer)
 *  and never includes row `data` itself (design.md D6: HEL-1080's grid reads rows through the
 *  existing read path; echoing the request back adds nothing this ticket's consumers need). */
final case class RowWriteRow(id: String, seq: Long, updatedAt: Instant)

/** Result of `DataSourceService.appendRows`/`appendFormRow`/`replaceRows`: the affected rows
 *  (append: only the newly appended ones; replace: the full new set) plus the source, so the
 *  route can read both the per-row and the source-level `updatedAt` (design.md D6).
 *
 *  `deniedPipelines` (HEL-1096 design.md D1): every downstream pipeline this write denied
 *  auto-run for AND the writer has at least a viewer grant on -- already filtered by
 *  `AutoRunTriggerService.handleDenied`, never re-filtered here. Empty when nothing was denied,
 *  or when every denied pipeline was invisible to the writer.
 *
 *  `replayed` (HEL-1175): a keyed form submit answered from the row an earlier same-key submit appended; nothing was written. */
final case class RowWriteResult(source: DataSource, rows: Vector[RowWriteRow], deniedPipelines: Vector[EvaluatedPipeline.Denied], replayed: Boolean = false)

object RowWriteResult {
  def fromRepositoryRows(source: DataSource, rows: Vector[DatasetRowRow], deniedPipelines: Vector[EvaluatedPipeline.Denied] = Vector.empty): RowWriteResult =
    RowWriteResult(source, rows.map(r => RowWriteRow(r.id, r.seq, r.updatedAt)), deniedPipelines)
}

/** HEL-1121 design.md D1/D4: one page of `DataSourceService.listRows` -- the trimmed, in-order
 *  `DatasetRowRow`s (raw infra rows; the route/protocol layer projects them into `RowResponseRow`
 *  per D4), the seq-cursor for the next request (`None` at the end of the row set, D2), and the
 *  source's total row count (D7). */
final case class RowListResult(rows: Vector[DatasetRowRow], nextCursor: Option[Long], total: Int)

object RowListResult {
  def fromRepositoryPage(page: RowListPage): RowListResult =
    RowListResult(page.rows, page.nextCursor, page.total)
}

/** HEL-1078 design.md D8: result of a successful `patchRow` -- the edited row's `id`/`seq`/
 *  `updatedAt`/full `data` (unlike `RowWriteRow`, PATCH's response DOES echo `data` back, since
 *  the caller submitted the full row and the response confirms exactly what was persisted --
 *  design.md D8) plus the source, so the route can build `RowResponse`'s `sourceUpdatedAt`.
 *
 *  `deniedPipelines` (HEL-1096 design.md D1): identical meaning/filtering to `RowWriteResult`'s
 *  own field -- `patchRow`'s wire type (`RowResponse`) is distinct from `RowWriteResponse`, but
 *  the denied-pipeline reporting is byte-for-byte the same behavior. */
final case class RowMutationResult(source: DataSource, rowId: String, seq: Long, rowUpdatedAt: Instant, data: Vector[JsValue], deniedPipelines: Vector[EvaluatedPipeline.Denied])

object RowMutationResult {
  def fromRepositoryRow(source: DataSource, row: DatasetRowRow, deniedPipelines: Vector[EvaluatedPipeline.Denied] = Vector.empty): RowMutationResult =
    RowMutationResult(source, row.id, row.seq, row.updatedAt, row.data.parseJson(StoredJson.ParserSettings).asInstanceOf[JsArray].elements, deniedPipelines)
}

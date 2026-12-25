package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.{DatasetRowValidator, PipelineRowJson, SchemaField}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceRowOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** HEL-1077 design.md D1 (round-2 correction, skeptic-design-2.md): replaces `replaceDatasetRows`
   *  -- `declaration = Some(...)` for refresh (write this NEW schema, validate against it),
   *  `declaration = None` for `PUT .../rows` (read+keep the CURRENT schema, resolved fresh under
   *  the lock, never a pre-lock copy). `rows` are UNVALIDATED on entry -- `DatasetRowValidator
   *  .validate` runs inside this method's own transaction, against whichever declaration applies,
   *  so a validation failure rolls back the whole write (no partial persistence) regardless of
   *  which caller triggered it. Returns `None` for a nonexistent source id; `Left(msg)` for a
   *  validation/row-count failure; `Right` with the persisted `DatasetRowRow`s (not discarded, per
   *  design.md D1) and the updated source. */
  def replaceRows(
      id:          DataSourceId,
      declaration: Option[Vector[DatasetFieldDeclaration]],
      rows:        Vector[Vector[JsValue]],
      maxRows:     Int,
      updatedAt:   Instant,
      user:        AuthenticatedUser
  ): Future[Option[Either[String, (DataSource, Vector[DatasetRowRow])]]] =
    ctx.withUserContext(user.id.value)(replaceRowsAction(id, declaration, rows, maxRows, updatedAt))

  /** HEL-1100 task 1.3: DBIO body of [[replaceRows]] above -- see [[appendRowsAction]]'s matching
   *  doc for why this is extracted and why the extraction is behavior-preserving. */
  private[persistence] def replaceRowsAction(
      id:          DataSourceId,
      declaration: Option[Vector[DatasetFieldDeclaration]],
      rows:        Vector[Vector[JsValue]],
      maxRows:     Int,
      updatedAt:   Instant
  ): DBIO[Option[Either[String, (DataSource, Vector[DatasetRowRow])]]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    for {
      _              <- lockSource(id)
      schemaColOpt   <- table.filter(_.id === id.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(None)
        case Some(schemaCol) =>
          val effectiveDeclaration = declaration.getOrElse(
            schemaCol.map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]]).getOrElse(Vector.empty)
          )
          if (rows.size > maxRows)
            DBIO.successful(Some(Left(s"Payload exceeds the maximum of $maxRows rows")))
          else DatasetRowValidator.validate(effectiveDeclaration, rows) match {
            case Left(errors) => DBIO.successful(Some(Left(errors.mkString("; "))))
            case Right(validatedRows) =>
              val newRows = validatedRows.zipWithIndex.map { case (row, idx) =>
                DatasetRowRow(UUID.randomUUID().toString, id.value, idx.toLong, JsArray(row).compactPrint, updatedAt, updatedAt)
              }
              val inferredSchema = effectiveDeclaration.zipWithIndex.map { case (field, i) =>
                val cells = validatedRows.map(_.lift(i).getOrElse(JsNull))
                SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
              }
              for {
                _     <- rowsTable.filter(_.dataSourceId === id.value).delete
                _     <- rowsTable ++= newRows
                _     <- table.filter(_.id === id.value)
                           .map(r => (r.datasetSchema, r.inferredSchema, r.updatedAt))
                           .update((Some(effectiveDeclaration.toJson.compactPrint), inferredSchema, updatedAt))
                dsOpt <- table.filter(_.id === id.value).result.headOption
              } yield Some(Right((DataSourceColumns.attach(rowToDomain(dsOpt.get), inferredSchema), newRows)))
          }
      }
    } yield result
  }

  /** HEL-1078 design.md D1/D5: patch a single row's full data, guarded by an `updatedAt`
   *  precondition. Runs under the same `lockSource` `FOR UPDATE` as `appendRows`/`replaceRows` --
   *  the lock is what actually serializes concurrent writers to this source; the `updated_at`
   *  predicate on the conditional `UPDATE` is the stale-client check on top of it. The mutation
   *  statement's `WHERE` clause ALWAYS includes `data_source_id` alongside `id`/`updated_at`, so a
   *  `rowId` belonging to a different source than `id` can never match (design.md D1 round-2
   *  correction). Outcome order, matching design.md D5/D6 exactly: source missing -> `SourceNotFound`;
   *  row missing under this source -> `RowNotFound`; submitted row fails `DatasetRowValidator` ->
   *  `ValidationFailed` (checked BEFORE the conditional update runs, so a stale precondition is
   *  never disclosed for an invalid payload); conditional update affects 0 rows -> `StalePrecondition`
   *  carrying the row's actual current `updated_at` (read in step 2, safe under the same lock);
   *  otherwise `Right` with the updated source and the persisted row. */
  def patchRow(
      sourceId:          DataSourceId,
      rowId:             String,
      data:              Vector[JsValue],
      expectedUpdatedAt: Instant,
      newUpdatedAt:      Instant,
      user:              AuthenticatedUser
  ): Future[Either[RowMutationFailure, (DataSource, DatasetRowRow)]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val action = for {
      _            <- lockSource(sourceId)
      schemaColOpt <- table.filter(_.id === sourceId.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(Left(RowMutationFailure.SourceNotFound))
        case Some(schemaCol) =>
          val declaration = schemaCol
            .map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]])
            .getOrElse(Vector.empty)
          rowsTable.filter(r => r.id === rowId && r.dataSourceId === sourceId.value).result.headOption.flatMap {
            case None => DBIO.successful(Left(RowMutationFailure.RowNotFound))
            case Some(currentRow) =>
              DatasetRowValidator.validate(declaration, Vector(data)) match {
                case Left(errors) => DBIO.successful(Left(RowMutationFailure.ValidationFailed(errors.mkString("; "))))
                case Right(validatedRows) =>
                  val validated   = validatedRows.head
                  val newDataJson = JsArray(validated).compactPrint
                  for {
                    affected <- rowsTable
                      .filter(r => r.id === rowId && r.dataSourceId === sourceId.value && r.updatedAt === expectedUpdatedAt)
                      .map(r => (r.data, r.updatedAt))
                      .update((newDataJson, newUpdatedAt))
                    result <-
                      if (affected == 0) DBIO.successful(Left(RowMutationFailure.StalePrecondition(currentRow.updatedAt)))
                      else recomputeAfterMutation(sourceId, declaration, newUpdatedAt).map { ds =>
                        Right((ds, currentRow.copy(data = newDataJson, updatedAt = newUpdatedAt)))
                      }
                  } yield result
              }
          }
      }
    } yield result
    ctx.withUserContext(user.id.value)(action)
  }

  /** HEL-1078 design.md D1/D5: delete a single row, guarded by an `updatedAt` precondition --
   *  same lock/scoping/outcome-ordering discipline as `patchRow`, minus the validation step. A
   *  conditional `DELETE` affecting 0 rows cannot by itself distinguish "never existed" from
   *  "existed but was stale" (design.md D5), which is why step 2's existence read happens first,
   *  under the same lock, before the conditional delete runs. */
  def deleteRow(
      sourceId:          DataSourceId,
      rowId:             String,
      expectedUpdatedAt: Instant,
      newUpdatedAt:      Instant,
      user:              AuthenticatedUser
  ): Future[Either[RowMutationFailure, DataSource]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val action = for {
      _            <- lockSource(sourceId)
      schemaColOpt <- table.filter(_.id === sourceId.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(Left(RowMutationFailure.SourceNotFound))
        case Some(schemaCol) =>
          val declaration = schemaCol
            .map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]])
            .getOrElse(Vector.empty)
          rowsTable.filter(r => r.id === rowId && r.dataSourceId === sourceId.value).result.headOption.flatMap {
            case None => DBIO.successful(Left(RowMutationFailure.RowNotFound))
            case Some(currentRow) =>
              for {
                affected <- rowsTable
                  .filter(r => r.id === rowId && r.dataSourceId === sourceId.value && r.updatedAt === expectedUpdatedAt)
                  .delete
                result <-
                  if (affected == 0) DBIO.successful(Left(RowMutationFailure.StalePrecondition(currentRow.updatedAt)))
                  else recomputeAfterMutation(sourceId, declaration, newUpdatedAt).map(ds => Right(ds))
              } yield result
          }
      }
    } yield result
    ctx.withUserContext(user.id.value)(action)
  }

  /** Shared post-mutation step for `patchRow`/`deleteRow` (design.md D7): re-read the full,
   *  post-write `dataset_rows` set for `sourceId` inside the same transaction, recompute
   *  `inferred_schema` with the exact same column-wise computation `appendRows`/`replaceRows`
   *  already inline, and persist it alongside the source's `updated_at` bump. */
  private def recomputeAfterMutation(
      sourceId:     DataSourceId,
      declaration:  Vector[DatasetFieldDeclaration],
      newUpdatedAt: Instant
  ): DBIO[DataSource] = {
    val rowsTable = TableQuery[DatasetRowTable]
    for {
      remainingRows <- rowsTable.filter(_.dataSourceId === sourceId.value).result
      allCells       = remainingRows.map(r => r.data.parseJson(StoredJson.ParserSettings).asInstanceOf[JsArray].elements)
      inferredSchema = declaration.zipWithIndex.map { case (field, i) =>
        val cells = allCells.map(_.lift(i).getOrElse(JsNull))
        SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
      }
      _     <- table.filter(_.id === sourceId.value).map(r => (r.inferredSchema, r.updatedAt)).update((inferredSchema, newUpdatedAt))
      dsOpt <- table.filter(_.id === sourceId.value).result.headOption
    } yield DataSourceColumns.attach(rowToDomain(dsOpt.get), inferredSchema)
  }

  /** HEL-1121 design.md D1/D2/D7: paged, RLS-scoped read of a dataset source's rows -- entirely
   *  separate from `readDatasetRows` (which stays privileged/unpaged, for its three internal
   *  callers only; D1). Fetches `limit + 1` rows in a single probe to derive `nextCursor` exactly
   *  (D2): if more than `limit` rows come back the extra one is trimmed and `nextCursor` is the
   *  last KEPT row's `seq`; otherwise every row is returned and `nextCursor` is `None`. The
   *  source-existence check re-reads `datasetSchema` via the SAME pattern `patchRow`/`deleteRow`
   *  already use -- `None` means `SourceNotFound` regardless of whether the source truly doesn't
   *  exist or RLS is hiding another owner's source; this is intentional, existing
   *  ambiguity-by-design (D7), not a new gap. The page query and the `total` count run in ONE
   *  `DBIO` chain/transaction (D7) -- no `lockSource`, since a listing read is not a writer and
   *  locking would create needless contention against concurrent mutations on the same source.
   *  The row query filters ONLY on `data_source_id` (no additional owner/ACL predicate of its
   *  own) -- RLS on `dataset_rows`, not application code, is what enforces the boundary at this
   *  layer (D7, task 4.4d). */
  def listRows(sourceId: DataSourceId, cursor: Option[Long], limit: Int, user: AuthenticatedUser): Future[Option[RowListPage]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val action = for {
      schemaColOpt <- table.filter(_.id === sourceId.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(None)
        case Some(_) =>
          val baseQuery = rowsTable.filter(_.dataSourceId === sourceId.value)
          val cursoredQuery = cursor match {
            case Some(c) => baseQuery.filter(_.seq > c)
            case None    => baseQuery
          }
          for {
            fetched <- cursoredQuery.sortBy(_.seq).take(limit + 1).result
            total   <- baseQuery.length.result
          } yield {
            val hasMore    = fetched.size > limit
            val page       = fetched.take(limit).toVector
            val nextCursor = if (hasMore) page.lastOption.map(_.seq) else None
            Some(RowListPage(page, nextCursor, total))
          }
      }
    } yield result
    ctx.withUserContext(user.id.value)(action)
  }

  /** HEL-1074 design.md Decision 9: read a "dataset"-kind source's `{columns, rows}` payload --
   *  the same shape `DataSourceRepository.parseStaticPayload` already produces from the legacy
   *  `config` blob -- from `dataset_schema` + `dataset_rows`, ordered by `seq`. Reads both in a
   *  SINGLE statement (a LEFT JOIN, not two sequential queries) so a concurrent `refreshStatic`
   *  (delete-then-reinsert) can never hand back a schema/rows pair straddling two different
   *  points in time. Privileged (system context): matches `readRawConfig`'s existing pool choice
   *  for all three call sites (engine, Spark, preview) -- ACL is enforced earlier, by
   *  `findByIdOwned`'s ownership check or the pipeline ACL at submission, not by this read.
   *  Returns `None` only when no `data_sources` row with this id exists at all -- a source with
   *  zero rows still returns `Some` with an empty `rows` array. */
  def readDatasetRows(id: DataSourceId): Future[Option[JsObject]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val query = table
      .filter(_.id === id.value)
      .joinLeft(rowsTable)
      .on((ds, dr) => ds.id === dr.dataSourceId)
      .sortBy { case (_, drOpt) => drOpt.map(_.seq) }
      .map { case (ds, drOpt) => (ds.datasetSchema, drOpt.map(_.data)) }
    ctx.withSystemContext(query.result).map { rows =>
      rows.headOption.map { case (schemaJsonOpt, _) =>
        val columns  = schemaJsonOpt.map(_.parseJson).getOrElse(JsArray.empty)
        val dataRows = rows.flatMap(_._2).map(_.parseJson(StoredJson.ParserSettings))
        JsObject("columns" -> columns, "rows" -> JsArray(dataRows.toVector))
      }
    }
  }

  /** HEL-1095 design.md D2/D3/D4: `sum(delta)` over a dataset source's rows, for one field
   *  identified by its DECLARED POSITIONAL INDEX (`dataset_rows.data` is a positional JSONB
   *  array -- design.md's Risks section -- so the caller resolves `field`'s index against
   *  `dataset_schema` via `getDeclaredSchema` BEFORE calling this, mirroring
   *  `parseStaticPayload`'s schema-then-rows read order). Runs under `ctx.withUserContext`
   *  (D3) -- never the privileged pool -- so RLS on `dataset_rows` still applies exactly like
   *  every other per-user row read in this file. `data ->> fieldIndex` extracts the element at
   *  that position as text; a row shorter than `fieldIndex` yields SQL `NULL`, which `SUM`
   *  already excludes on its own -- the outer `COALESCE` only covers the all-NULL/zero-row case,
   *  so an empty (or entirely short) dataset aggregates to `0`, never `NULL` (D4: no new index
   *  needed -- the existing `idx_dataset_rows_data_source_id (data_source_id, seq)` index already
   *  covers this query's `WHERE data_source_id = ?` predicate at the current 500-row write cap). */
  def aggregateField(id: DataSourceId, fieldIndex: Int, user: AuthenticatedUser): Future[BigDecimal] = {
    val action = sql"""SELECT COALESCE(SUM((data ->> $fieldIndex)::numeric), 0)
                        FROM dataset_rows
                        WHERE data_source_id = ${id.value}""".as[BigDecimal].head
    ctx.withUserContext(user.id.value)(action)
  }
}

package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.{DatasetRowValidator, DistinctNames, PipelineRowJson, SchemaField, SchemaInferenceEngine}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import com.helio.domain.steps.{UpsertMode, UpsertTarget}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceWriteBackOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** HEL-1074 design.md Decision 7: insert a new `DatasetSource` ("dataset"-kind) row, its
   *  `dataset_rows`, and both schema columns (`dataset_schema` = the caller-declared columns;
   *  `inferred_schema` = the runtime-derived types, unchanged from today) in ONE transaction --
   *  replaces the old `insert` + `updateStaticPayload` two-step, which left a window where the
   *  source row existed with no row payload at all. `columns`/`rows` are stored verbatim
   *  (positional, not object-keyed -- Decision 3): each row is JSON-encoded as-is. */
  def insertDatasetSource(
      source:         DatasetSource,
      declaredColumns: Vector[DatasetFieldDeclaration],
      rows:           Vector[Vector[JsValue]],
      inferredSchema: Vector[SchemaField],
      user:           AuthenticatedUser
  ): Future[DataSource] =
    ctx.withUserContext(user.id.value)(insertDatasetSourceAction(source, declaredColumns, rows, inferredSchema))
      .map(_ => source.copy(inferredSchema = inferredSchema))

  /** HEL-1100 task 1.3: DBIO body of [[insertDatasetSource]] above -- extracted so
   *  `applyWriteBacks` (D7, new-source path) can compose it into the SAME transaction as the
   *  step-row lock/rewrite, rather than opening a second transaction. `private[persistence]`
   *  (not `private`) so `PipelineStepRepository`'s `rewriteUpsertTargetAction` -- a different
   *  package under the same `infrastructure.persistence` root -- can reference the RETURN TYPE
   *  of this composition without a second definition; the actual call happens from
   *  `applyWriteBacks`, in this same class. */
  private[persistence] def insertDatasetSourceAction(
      source:         DatasetSource,
      declaredColumns: Vector[DatasetFieldDeclaration],
      rows:           Vector[Vector[JsValue]],
      inferredSchema: Vector[SchemaField]
  ): DBIO[Unit] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val rowInserts = rows.zipWithIndex.map { case (row, idx) =>
      DatasetRowRow(UUID.randomUUID().toString, source.id.value, idx.toLong, JsArray(row).compactPrint, source.createdAt, source.createdAt)
    }
    for {
      _ <- insertRowAction(source, Some(inferredSchema))
      _ <- rowsTable ++= rowInserts
      _ <- table.filter(_.id === source.id.value).map(_.datasetSchema).update(Some(declaredColumns.toJson.compactPrint))
    } yield ()
  }

  /** HEL-1100 design.md Decision 6: maps an `upsertsource` step's evaluated engine rows
   *  (`Map[String, Any]`) into the target's positional `Vector[JsValue]` row shape, in the
   *  target's OWN declared column order. A column present in `rows` but not in `declaration` is
   *  a named rejection (sorted, so the message is deterministic) rather than a silently-dropped
   *  cell -- an absent DECLARED column, conversely, maps to `JsNull` (the validator applies its
   *  own required/default handling for that). */
  private def mapWriteBackRows(
      declaration: Vector[DatasetFieldDeclaration],
      rows:        Seq[Map[String, Any]]
  ): Either[String, Vector[Vector[JsValue]]] = {
    val declaredNames = declaration.map(_.name).toSet
    val undeclared     = rows.flatMap(_.keySet).toSet -- declaredNames
    if (undeclared.nonEmpty)
      Left(s"Upstream rows include column(s) not declared on the target dataset: ${undeclared.toVector.sorted.mkString(", ")}")
    else
      Right(rows.map(row => declaration.map(f => PipelineRowJson.anyToJsValue(row.getOrElse(f.name, null)))).toVector)
  }

  /** HEL-1100 design.md Decision 5/6: writes `rows` to an already-existing, OWNED `dataset`-kind
   *  source, re-resolving ownership and kind FRESH under this action's own transaction (never
   *  trusting an earlier ACL check or a persisted config's target from before this transaction
   *  began) -- `findByIdOwned` re-resolve, inlined as a DBIO query since `findByIdOwned` itself
   *  is a `Future`-returning, `withUserContext`-opening method that cannot compose into this
   *  caller's own transaction. Dispatches to [[appendRowsAction]]/[[replaceRowsAction]] exactly
   *  like the existing row-write routes -- this is the ONLY new write-shape logic here; the
   *  actual persistence is 100% reused. `private[persistence]` so `PipelineStepRepository`'s
   *  `rewriteUpsertTargetAction` (D7's "persisted config already points at the right dataset"
   *  reuse branch) can call it too, from a different package under the same root. */
  private[persistence] def writeExistingDatasetAction(
      id:        DataSourceId,
      ownerUuid: UUID,
      mode:      String,
      rows:      Seq[Map[String, Any]],
      maxRows:   Int
  ): DBIO[Either[String, Unit]] =
    table.filter(r => r.id === id.value && r.ownerId === ownerUuid).map(r => (r.sourceType, r.datasetSchema)).result.headOption.flatMap {
      case None => DBIO.successful(Left(s"Data source not found: ${id.value}"))
      case Some((kind, _)) if !DataSourceKind.isWritableDataset(kind) =>
        DBIO.successful(Left(s"Data source is not a dataset: ${id.value}"))
      case Some((_, schemaColOpt)) =>
        val declaration = schemaColOpt.map(StoredJson.parseDeclaration).getOrElse(Vector.empty)
        mapWriteBackRows(declaration, rows) match {
          case Left(err) => DBIO.successful(Left(err))
          case Right(mappedRows) =>
            val now = Instant.now()
            mode match {
              case UpsertMode.Append =>
                appendRowsAction(id, mappedRows, maxRows, now).map(outcome => writeOutcomeToEither(id)(outcome))
              case UpsertMode.Replace =>
                replaceRowsAction(id, None, mappedRows, maxRows, now).map(outcome => writeOutcomeToEither(id)(outcome))
              case other =>
                DBIO.successful(Left(s"Unsupported 'upsertsource' mode: $other"))
            }
        }
    }

  private def writeOutcomeToEither(id: DataSourceId)(
      outcome: Option[Either[String, (DataSource, Vector[DatasetRowRow])]]
  ): Either[String, Unit] = outcome match {
    case None                 => Left(s"Data source not found: ${id.value}")
    case Some(Left(err))      => Left(err)
    case Some(Right(_))       => Right(())
  }

  /** HEL-1100 design.md Decision 7 (new-source path): infers a declaration (every field
   *  `required = false`, no default, column order = FIRST APPEARANCE across `rows` -- never
   *  [[SchemaInferenceEngine.inferShallowFromJsObjects]]'s own alphabetical key order, which
   *  would silently reorder the target's columns from the order the pipeline actually produced
   *  them in) and inserts a brand-new `DatasetSource` owned by `ownerId` via
   *  [[insertDatasetSourceAction]]. `private[persistence]` for the same cross-package reason as
   *  [[writeExistingDatasetAction]] -- `PipelineStepRepository.rewriteUpsertTargetAction` is the
   *  only caller. Zero rows are handled by the caller (D7: "a new-source target with zero rows
   *  is a no-op") -- this method is never called with an empty `rows`. */
  private[persistence] def newDatasetSourceAction(
      ownerId: String,
      name:    String,
      rows:    Seq[Map[String, Any]]
  ): DBIO[Either[String, DataSourceId]] = {
    // HEL-2212: first appearance, through `DistinctNames` (a Scala mutable set is quadratic for names that share a bucket).
    val columnOrder: Vector[String] = DistinctNames.of(rows.iterator.flatMap(_.keys))
    val mappedRows      = rows.map(r => columnOrder.map(n => PipelineRowJson.anyToJsValue(r.getOrElse(n, null)))).toVector
    // HEL-2270: storability only, before anything is inferred. The type rules of `DatasetRowValidator.validate` would refuse
    // columns that are stored today (numbers and strings mixed, or objects, are declared `string`).
    DatasetRowValidator.unstorableName(columnOrder).map(Vector(_)).getOrElse(DatasetRowValidator.unstorableCells(columnOrder, mappedRows)) match {
      case failures if failures.nonEmpty => DBIO.successful(Left(failures.mkString("; ")))
      case _                             => insertInferredDataset(ownerId, name, columnOrder, rows, mappedRows).map(Right(_))
    }
  }

  private def insertInferredDataset(
      ownerId:     String,
      name:        String,
      columnOrder: Vector[String],
      rows:        Seq[Map[String, Any]],
      mappedRows:  Vector[Vector[JsValue]]
  ): DBIO[DataSourceId] = {
    val jsObjects       = rows.map(r => JsObject(PipelineRowJson.rowToJsMap(r))).toVector
    val inferredByName  = SchemaInferenceEngine.inferShallowFromJsObjects(jsObjects).map(f => f.name -> f.dataType).toMap
    val declaredColumns = columnOrder.map(n => DatasetFieldDeclaration(n, inferredByName.getOrElse(n, DataFieldType.StringType), required = false, default = None))
    val inferredSchema  = declaredColumns.zipWithIndex.map { case (field, i) =>
      val cells = mappedRows.map(_.lift(i).getOrElse(JsNull))
      SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
    }
    val now    = Instant.now()
    val newId  = DataSourceId(UUID.randomUUID().toString)
    val source = DatasetSource(newId, name, UserId(ownerId), now, now, tag = None, inferredSchema = Vector.empty)
    insertDatasetSourceAction(source, declaredColumns, mappedRows, inferredSchema).map(_ => newId)
  }

  /** HEL-1100 design.md Decisions 3/4/6/7: applies every `upsertsource` step's deferred write
   *  from one run, IN WALK ORDER (`writes`' own order -- `PipelineRunService` never reorders
   *  it), inside ONE transaction on the app pool under `owner`'s user context (D5: never
   *  `withSystemContext`, so FORCEd RLS on `dataset_rows`/`data_sources`/`pipeline_steps`
   *  applies throughout). Any single write's failure fails the WHOLE transaction -- a
   *  `DBIO.failed` short-circuits the fold, and Slick rolls back everything, including any
   *  earlier write in this SAME batch that already "succeeded" inside the uncommitted
   *  transaction (task 3.4/3.5's atomicity requirement). `stepRepo` supplies
   *  [[PipelineStepRepository.rewriteUpsertTargetAction]] for the new-source CAS path (D7) --
   *  passed as a parameter rather than a constructor dependency to avoid a
   *  DataSourceRepository <-> PipelineStepRepository construction cycle; `PipelineRunService`
   *  already holds both repositories and supplies its own. */
  def applyWriteBacks(
      owner:    AuthenticatedUser,
      writes:   Vector[PendingWrite],
      stepRepo: PipelineStepRepository,
      maxRows:  Int,
      // HEL-1541 (design.md D4): the run's open-guard, run FIRST inside the owner transaction (before any lock or write); it
      // fails the transaction with `RunNoLongerOpen`, which is deliberately NOT recovered below. `None`: no run to guard.
      guard:    Option[DBIO[Unit]] = None
  ): Future[Either[String, Unit]] =
    if (writes.isEmpty) Future.successful(Right(()))
    else {
      val ownerUuid = UUID.fromString(owner.id.value)
      def applyOne(write: PendingWrite): DBIO[Either[String, Unit]] = write.config.target match {
        case UpsertTarget.ExistingSource(dsId) if dsId.trim.nonEmpty =>
          writeExistingDatasetAction(DataSourceId(dsId), ownerUuid, write.config.mode, write.rows, maxRows)
        case UpsertTarget.NewSource(name) if name.trim.nonEmpty =>
          // D7: a new-source target with zero rows is a no-op -- no dataset, nothing to infer a
          // schema from, and (critically) no reason to run the CAS/rewrite at all.
          if (write.rows.isEmpty) DBIO.successful(Right(()))
          else stepRepo.rewriteUpsertTargetAction(PipelineStepId(write.stepId), write.config, owner.id.value, this, write.rows, maxRows)
        case _ =>
          DBIO.successful(Left(s"Step '${write.stepId}' (upsertsource) has no configured target"))
      }
      val start: DBIO[Either[String, Unit]] = DBIO.successful(Right(()))
      val chained: DBIO[Either[String, Unit]] = writes.foldLeft(start) { (accDbio, write) =>
        accDbio.flatMap {
          case left @ Left(_) => DBIO.successful(left): DBIO[Either[String, Unit]]
          case Right(())      => applyOne(write)
        }
      }
      val failFast: DBIO[Unit] = chained.flatMap {
        case Left(err) => DBIO.failed(new IllegalStateException(err))
        case Right(()) => DBIO.successful(())
      }
      ctx.withUserContext(owner.id.value)((guard.getOrElse(DBIO.successful(())) andThen failFast).transactionally)
        .map(_ => Right(()): Either[String, Unit])
        .recover { case e: IllegalStateException => Left(e.getMessage) }
    }

  /** HEL-1100 design.md Decision 7 (reuse branch): the current name of an owned `dataset`-kind
   *  source, if `id` exists, is owned by `ownerUuid`, and is a dataset -- `None` for a
   *  nonexistent/foreign/non-dataset id, exactly like every other "existence and authorization
   *  are indistinguishable" read in this file. `PipelineStepRepository.rewriteUpsertTargetAction`
   *  uses this to detect "a concurrent run already rewrote this step's target" (D7's second CAS
   *  branch) without needing this class's private `table` reference from another package. */
  private[persistence] def ownedDatasetNameAction(id: DataSourceId, ownerUuid: UUID): DBIO[Option[String]] =
    table
      .filter(r => r.id === id.value && r.ownerId === ownerUuid && (r.sourceType === DataSourceKind.Dataset || r.sourceType === DataSourceKind.Static))
      .map(_.name)
      .result
      .headOption
}

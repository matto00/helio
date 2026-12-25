package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.dashboards.{DashboardWriteAccessRevoked, DashboardWriteSite}
import com.helio.domain.engine.{DatasetRowValidator, PipelineRowJson, SchemaField}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceAppendOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** HEL-1077 design.md D2/D3/D5, tasks.md 1.2: append `newRows` to a `dataset`-kind source's
   *  existing `dataset_rows`, inside one locked transaction. `newRows` are UNVALIDATED on entry --
   *  validated here (not by the caller) against the schema read fresh under the lock, so a
   *  concurrent schema-changing refresh can never be raced. Returns `None` when `id` does not
   *  exist (mirrors `replaceRows`'s existing not-found contract); `Left(msg)` for a validation or
   *  row-count failure (rolls back, no partial insert); `Right(...)` with the full persisted
   *  `DatasetRowRow`s for the NEWLY APPENDED rows only (not the pre-existing ones) plus the
   *  updated source, so the service can build the response DTO without a second read. */
  def appendRows(
      id:        DataSourceId,
      newRows:   Vector[Vector[JsValue]],
      maxRows:   Int,
      updatedAt: Instant,
      user:      AuthenticatedUser
  ): Future[Option[Either[String, (DataSource, Vector[DatasetRowRow])]]] =
    ctx.withUserContext(user.id.value)(appendRowsAction(id, newRows, maxRows, updatedAt))

  /** HEL-1100 task 1.3: DBIO body of [[appendRows]] above -- extracted so `applyWriteBacks`
   *  (D4) can compose it into the SAME `applyWriteBacks` transaction, alongside other pending
   *  writes, instead of each write opening its own transaction. Behavior is byte-identical to
   *  the pre-extraction inline body -- the lock, the fresh-under-the-lock schema/row read, and
   *  the validation all still happen exactly here, never hoisted above where the caller's
   *  transaction actually begins. `private[persistence]` for the same cross-package reason as
   *  [[insertDatasetSourceAction]]. */
  private[persistence] def appendRowsAction(
      id:        DataSourceId,
      newRows:   Vector[Vector[JsValue]],
      maxRows:   Int,
      updatedAt: Instant
  ): DBIO[Option[Either[String, (DataSource, Vector[DatasetRowRow])]]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    for {
      _              <- lockSource(id)
      schemaColOpt   <- table.filter(_.id === id.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(None)
        case Some(schemaCol) =>
          val declaration = schemaCol
            .map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]])
            .getOrElse(Vector.empty)
          for {
            existingRows  <- rowsTable.filter(_.dataSourceId === id.value).sortBy(_.seq).result
            existingCount  = existingRows.size
            result <-
              if (existingCount + newRows.size > maxRows)
                DBIO.successful(Some(Left(s"Payload exceeds the maximum of $maxRows rows")))
              else DatasetRowValidator.validate(declaration, newRows) match {
                case Left(errors) => DBIO.successful(Some(Left(errors.mkString("; "))))
                case Right(validatedRows) =>
                  insertAppendedRowsAction(id, declaration, existingRows, validatedRows, updatedAt)
                    .map(outcome => Some(Right(outcome)))
              }
          } yield result
      }
    } yield result
  }

  /** HEL-1087 tasks.md 1.3: DBIO body of the actual insert, extracted VERBATIM from
   *  `appendRowsAction`'s former inline `Right(validatedRows)` branch — byte-identical row-seq
   *  numbering, `inferred_schema` recompute, and final re-read, so `applyWriteBacks` (HEL-1100)
   *  composes exactly what it always composed. The ONLY new caller is `appendBuiltRowAction`
   *  below (HEL-1087's single-row submit path), which supplies `Vector(row)` for `validatedRows`
   *  — everything from here down is unaware of, and unchanged by, that caller's existence. */
  private[persistence] def insertAppendedRowsAction(
      id:            DataSourceId,
      declaration:   Vector[DatasetFieldDeclaration],
      existingRows:  Seq[DatasetRowRow],
      validatedRows: Vector[Vector[JsValue]],
      updatedAt:     Instant
  ): DBIO[(DataSource, Vector[DatasetRowRow])] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val maxExistingSeq = existingRows.map(_.seq).maxOption.getOrElse(-1L)
    val inserted = validatedRows.zipWithIndex.map { case (row, idx) =>
      DatasetRowRow(UUID.randomUUID().toString, id.value, maxExistingSeq + 1 + idx, JsArray(row).compactPrint, updatedAt, updatedAt)
    }
    val allCells = existingRows.map(r => r.data.parseJson(StoredJson.ParserSettings).asInstanceOf[JsArray].elements) ++ inserted.map(r => r.data.parseJson(StoredJson.ParserSettings).asInstanceOf[JsArray].elements)
    val inferredSchema = declaration.zipWithIndex.map { case (field, i) =>
      val cells = allCells.map(_.lift(i).getOrElse(JsNull))
      SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
    }
    for {
      _      <- rowsTable ++= inserted
      _      <- table.filter(_.id === id.value).map(r => (r.inferredSchema, r.updatedAt)).update((inferredSchema, updatedAt))
      dsOpt  <- table.filter(_.id === id.value).result.headOption
    } yield (DataSourceColumns.attach(rowToDomain(dsOpt.get), inferredSchema), inserted)
  }

  /** HEL-1087 design.md D3/tasks.md 1.3: the form-submit write seam. Runs `build` on the
   *  declaration read FRESH under `lockSource` — never a pre-lock copy, so a concurrent schema
   *  change can't be raced — and writes NOTHING on a `Left` (no row insert, no schema/updatedAt
   *  touch). On `Right`, reuses `insertAppendedRowsAction` for the actual persistence, exactly
   *  like `appendRowsAction` does, just with a single built row instead of a caller-supplied
   *  batch. Returns `None` when `id` does not exist (mirrors every other row-mutating method's
   *  not-found contract). */
  def appendBuiltRow(
      id:        DataSourceId,
      build:      (Vector[DatasetFieldDeclaration], Instant) => Either[Vector[DatasetRowValidator.FieldError], Vector[JsValue]],
      maxRows:   Int,
      updatedAt: Instant,
      user:      AuthenticatedUser,
      writeCheck: Option[(DashboardId, AuthenticatedUser)]
  ): Future[Option[Either[FormRowBuildFailure, (DataSource, DatasetRowRow)]]] =
    ctx.withUserContext(user.id.value)(appendBuiltRowAction(id, build, maxRows, updatedAt, None, writeCheck = writeCheck))
      .map(_.map(_.map(a => (a.ds, a.row))))
      .recover { case DashboardWriteAccessRevoked(access) => Some(Left(FormRowBuildFailure.AccessRefused(access))) }

  /** HEL-1175: [[appendBuiltRow]] with an idempotency key. Under the source lock and BEFORE any build, shape or cap
   *  check, a row of this dataset already carrying `stamp.key` is looked up: the same submitter and panel get that row
   *  back as [[KeyedAppend.Replayed]] (nothing written); anyone else gets [[FormRowBuildFailure.KeyConflict]]. No such
   *  row: the append runs as in [[appendBuiltRow]] and the key, submitter and panel are stamped on the inserted row in
   *  the same transaction. */
  def appendBuiltRowKeyed(
      id:        DataSourceId,
      build:      (Vector[DatasetFieldDeclaration], Instant) => Either[Vector[DatasetRowValidator.FieldError], Vector[JsValue]],
      maxRows:   Int,
      updatedAt: Instant,
      user:      AuthenticatedUser,
      stamp:     SubmitKeyStamp,
      writeCheck: Option[(DashboardId, AuthenticatedUser)]
  ): Future[Option[Either[FormRowBuildFailure, KeyedAppend]]] =
    ctx.withUserContext(user.id.value)(appendBuiltRowAction(id, build, maxRows, updatedAt, Some(stamp), writeCheck = writeCheck))
      .recover { case DashboardWriteAccessRevoked(access) => Some(Left(FormRowBuildFailure.AccessRefused(access))) }

  /** `lookupFirst = false` exists only so a spec can reach the unique index (the lookup normally answers first). */
  private[persistence] def appendBuiltRowAction(
      id:          DataSourceId,
      build:        (Vector[DatasetFieldDeclaration], Instant) => Either[Vector[DatasetRowValidator.FieldError], Vector[JsValue]],
      maxRows:     Int,
      updatedAt:   Instant,
      stamp:       Option[SubmitKeyStamp],
      lookupFirst: Boolean = true,
      writeCheck:  Option[(DashboardId, AuthenticatedUser)] = None
  ): DBIO[Option[Either[FormRowBuildFailure, KeyedAppend]]] = {
    val rowsTable = TableQuery[DatasetRowTable]

    def appendFresh(declaration: Vector[DatasetFieldDeclaration]): DBIO[Either[FormRowBuildFailure, KeyedAppend]] =
      // HEL-1089 design.md Decision 1/3a: the SAME `updatedAt` instant this call already uses for
      // the row/source timestamps is also handed to `build` as `occurred_at` for a counter
      // submission — one instant, no second `Instant.now()` call, both assigned inside this lock.
      build(declaration, updatedAt) match {
        case Left(errors) => DBIO.successful(Left(FormRowBuildFailure.FieldErrors(errors)))
        case Right(row) =>
          rowsTable.filter(_.dataSourceId === id.value).sortBy(_.seq).result.flatMap { existingRows =>
            if (existingRows.size + 1 > maxRows)
              DBIO.successful(Left(FormRowBuildFailure.RowLimitExceeded(s"Payload exceeds the maximum of $maxRows rows")))
            else
              insertAppendedRowsAction(id, declaration, existingRows, Vector(row), updatedAt).flatMap { case (ds, inserted) =>
                val row = inserted.head
                val stamped = stamp match {
                  case None => DBIO.successful(())
                  case Some(st) =>
                    sqlu"""UPDATE dataset_rows SET submit_key = ${st.key.toString}::uuid, submit_user_id = ${st.userId.value}::uuid,
                                  submit_panel_id = ${st.panelId.value} WHERE id = ${row.id}""".map(_ => ())
                }
                stamped.map(_ => Right(KeyedAppend.Appended(ds, row)))
              }
          }
      }

    def lookup(st: SubmitKeyStamp): DBIO[Option[Either[FormRowBuildFailure, KeyedAppend]]] =
      sql"""SELECT id, submit_user_id::text, submit_panel_id FROM dataset_rows
            WHERE data_source_id = ${id.value} AND submit_key = ${st.key.toString}::uuid""".as[(String, Option[String], Option[String])].headOption.flatMap {
        case None => DBIO.successful(None)
        case Some((rowId, user, panel)) if user.contains(st.userId.value) && panel.contains(st.panelId.value) =>
          for {
            row   <- rowsTable.filter(_.id === rowId).result.head
            dsOpt <- table.filter(_.id === id.value).result.headOption
          } yield Some(Right(KeyedAppend.Replayed(dsOpt.map(rowToDomain).get, row)))
        case Some(_) => DBIO.successful(Some(Left(FormRowBuildFailure.KeyConflict)))
      }

    for {
      _            <- lockSource(id)
      // HEL-1898: a form submit re-checks the submitter's dashboard grant here, after the dataset lock and before the
      // schema read, the submit-key replay lookup and the insert. A refusal fails the transaction (nothing is written);
      // the caller turns it into `FormRowBuildFailure.AccessRefused` outside the transaction.
      _            <- writeCheck.fold[DBIO[Unit]](DBIO.successful(())) { case (dashboardId, actor) =>
                        dashboardWriteGuard.require(DashboardWriteSite.FormSubmit, dashboardId.value, actor)
                      }
      schemaColOpt <- table.filter(_.id === id.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(None)
        case Some(schemaCol) =>
          val declaration = schemaCol.map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]]).getOrElse(Vector.empty)
          val existing: DBIO[Option[Either[FormRowBuildFailure, KeyedAppend]]] =
            stamp.filter(_ => lookupFirst).fold[DBIO[Option[Either[FormRowBuildFailure, KeyedAppend]]]](DBIO.successful(None))(lookup)
          existing.flatMap {
            case Some(answered) => DBIO.successful(Some(answered))
            case None           => appendFresh(declaration).map(Some(_))
          }
      }
    } yield result
  }
}

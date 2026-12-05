package com.helio.services.sources

import com.helio.services.{FormSubmitError, ServiceError}
import com.helio.services.dashboards.DashboardWriteRefusal
import com.helio.domain.engine.DatasetRowValidator
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository.RowMutationFailure
import SourceConfigParsing._
import spray.json._

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceRowWriteOps { self: DataSourceService =>

  /** HEL-1077 design.md D4: `dataset` kind check first (no lock/write for the wrong kind).
   *  Empty-array semantics (D6): `POST` rejects `rows: []` as a 400 before any repository call;
   *  `PUT` accepts it (a valid "clear all rows" request), so this guard is append-only. Schema
   *  validation and the row-count limit (D5) run INSIDE `DataSourceRepository.appendRows`'s locked
   *  transaction, not here -- a concurrent schema/row-count change can't race a pre-lock check. */
  def appendRows(id: DataSourceId, rows: Vector[Vector[JsValue]], user: AuthenticatedUser): Future[Either[ServiceError, RowWriteResult]] =
    if (rows.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("at least one row is required")))
    else
      dataSourceRepo.findByIdOwned(id, user).flatMap {
        case None                    => Future.successful(Left(ServiceError.NotFound("Data source not found")))
        case Some(_: DatasetSource)  =>
          // skeptic-final-1.md CR1: truncated to microseconds -- see `applyStaticRefresh`'s
          // identical comment; without this, the per-row `updatedAt` this method hands back to
          // `RowWriteResponse.fromDomain` disagrees with what's actually stored in Postgres.
          val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
          dataSourceRepo.appendRows(id, rows, staticMaxRows, now, user).flatMap {
            case None                     => Future.successful(Left(ServiceError.NotFound("Data source not found")))
            case Some(Left(errMsg))       => Future.successful(Left(ServiceError.BadRequest(errMsg)))
            case Some(Right((ds, added))) =>
              audit("data_source.rows.append", Some(ds.id.value), user)
              triggerAutoRunAwaited(id, user).map { denied =>
                Right(RowWriteResult.fromRepositoryRows(ds, added, denied))
              }
          }
        case Some(_) => Future.successful(Left(ServiceError.BadRequest("row writes are only supported for dataset sources")))
      }

  /** HEL-1087 design.md D1/D3/D4: the form-submit write seam `PanelService.submitForm` calls
   *  into. `build` is `FormSubmission.buildRow`, partially applied over the submitted `values` —
   *  it runs INSIDE `appendBuiltRow`'s locked transaction, against the declaration read fresh
   *  there, never a pre-lock read here (the same race `appendRows` already closes). Ownership +
   *  kind check mirrors `appendRows`'s own `findByIdOwned` exactly, including its "Data source
   *  not found" message for `None` — which also covers an unbound `DataSourceId("")`, since that
   *  value never resolves to a row. Audits with `{"panelId"}` metadata (D4) — the one thing this
   *  audit entry adds over `appendRows`'s own, which has no panel to attribute the write to.
   *
   *  HEL-1784 (design.md D2): `writer` is the caller (a dashboard owner or editor, already authorized by
   *  `PanelService`) and `sourceOwner` is the form's owner. The source lookup and the append run in the SOURCE
   *  OWNER's database context on the app pool, never as the writer and never on the privileged pool: RLS
   *  (`data_sources`, `dataset_rows`) still evaluates, so a binding to a source `sourceOwner` does not own finds
   *  nothing and writes nothing. That makes `app.current_user_id` name a user other than the HTTP caller for that one
   *  transaction; it is the only place a request runs in another user's context. The audit actor and the auto-run's
   *  writer stay `writer`. */
  def appendFormRow(
      id:          DataSourceId,
      build:       (Vector[DatasetFieldDeclaration], Instant) => Either[Vector[DatasetRowValidator.FieldError], Vector[JsValue]],
      panelId:     PanelId,
      dashboardId: DashboardId,
      writer:      AuthenticatedUser,
      sourceOwner: UserId,
      submitKey:   Option[UUID] = None
  ): Future[Either[FormSubmitError, RowWriteResult]] = {
    val writeCheck = Some((dashboardId, writer))
    val ownerContext = DataSourceService.ownerContext(sourceOwner, writer)
    dataSourceRepo.findByIdOwned(id, ownerContext).flatMap {
      case None => Future.successful(Left(FormSubmitError(ServiceError.NotFound("Data source not found"))))
      case Some(_: DatasetSource) =>
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val appended: Future[Option[Either[DataSourceRepository.FormRowBuildFailure, DataSourceRepository.KeyedAppend]]] = submitKey match {
          case None => dataSourceRepo.appendBuiltRow(id, build, staticMaxRows, now, ownerContext, writeCheck)
              .map(_.map(_.map { case (ds, row) => DataSourceRepository.KeyedAppend.Appended(ds, row) }))
          case Some(key) =>
            dataSourceRepo.appendBuiltRowKeyed(id, build, staticMaxRows, now, ownerContext, DataSourceRepository.SubmitKeyStamp(key, writer.id, panelId), writeCheck)
              // The unique index's violation surfaces only after Slick rolled the transaction back, so it is mapped here,
              // never inside the DBIO. Only the submit-key constraint is a conflict; any other failure stays a failure.
              .recover { case t if DataSourceService.isSubmitKeyConflict(t) => Some(Left(DataSourceRepository.FormRowBuildFailure.KeyConflict)) }
        }
        appended.flatMap {
          case None => Future.successful(Left(FormSubmitError(ServiceError.NotFound("Data source not found"))))
          case Some(Left(DataSourceRepository.FormRowBuildFailure.FieldErrors(errors))) =>
            Future.successful(Left(FormSubmitError.fromFieldErrors(errors)))
          case Some(Left(DataSourceRepository.FormRowBuildFailure.RowLimitExceeded(msg))) =>
            Future.successful(Left(FormSubmitError(ServiceError.BadRequest(msg), reason = FormSubmitError.Reason.RowLimit)))
          case Some(Left(DataSourceRepository.FormRowBuildFailure.KeyConflict)) =>
            Future.successful(Left(FormSubmitError(ServiceError.Conflict(DataSourceService.SubmitKeyConflictMessage))))
          // HEL-1898: what `PanelService.submitForm`'s own admission answers the same caller once the grant change has landed.
          case Some(Left(DataSourceRepository.FormRowBuildFailure.AccessRefused(access))) =>
            Future.successful(Left(FormSubmitError(DashboardWriteRefusal(access, "Panel not found"))))
          // A replay is a read of the original row: no audit event, no auto-run, no debounce re-arm, no denials.
          case Some(Right(DataSourceRepository.KeyedAppend.Replayed(ds, row))) =>
            Future.successful(Right(RowWriteResult.fromRepositoryRows(ds, Vector(row)).copy(replayed = true)))
          case Some(Right(DataSourceRepository.KeyedAppend.Appended(ds, inserted))) =>
            audit("data_source.rows.append", Some(ds.id.value), writer, JsObject("panelId" -> JsString(panelId.value), "sourceOwnerId" -> JsString(sourceOwner.value)))
            triggerAutoRunAwaited(id, writer).map { denied =>
              Right(RowWriteResult.fromRepositoryRows(ds, Vector(inserted), denied))
            }
        }
      case Some(_) =>
        Future.successful(Left(FormSubmitError(ServiceError.BadRequest("row writes are only supported for dataset sources"), reason = FormSubmitError.Reason.SourceKind)))
    }
  }

  /** HEL-1077 design.md D1/D6: PUT is a full-set atomic replace that never touches the declared
   *  schema (`declaration = None` -- `replaceRows` reads+keeps whatever schema is current AT LOCK
   *  TIME, never a pre-lock copy). `rows: []` is valid here (clears the source), unlike append. */
  def replaceRows(id: DataSourceId, rows: Vector[Vector[JsValue]], user: AuthenticatedUser): Future[Either[ServiceError, RowWriteResult]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(_: DatasetSource) =>
        // skeptic-final-1.md CR1: truncated to microseconds -- see `applyStaticRefresh`'s
        // identical comment.
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        dataSourceRepo.replaceRows(id, None, rows, staticMaxRows, now, user).flatMap {
          case None                     => Future.successful(Left(ServiceError.NotFound("Data source not found")))
          case Some(Left(errMsg))       => Future.successful(Left(ServiceError.BadRequest(errMsg)))
          case Some(Right((ds, all)))   =>
            audit("data_source.rows.replace", Some(ds.id.value), user)
            triggerAutoRunAwaited(id, user).map { denied =>
              Right(RowWriteResult.fromRepositoryRows(ds, all, denied))
            }
        }
      case Some(_) => Future.successful(Left(ServiceError.BadRequest("row writes are only supported for dataset sources")))
    }

  /** HEL-1078 design.md D6: precedence order, fully applied here -- (1) malformed/missing
   *  `updatedAt` is checked FIRST, before any DB call; (2)/(3) the ACL-scoped source lookup and
   *  kind check reuse `findByIdOwned` exactly like `appendRows`/`replaceRows` (404 before 400,
   *  same order those methods already use); (4)-(6) are the repository's own outcome ordering
   *  (`patchRow`), mapped here to the matching `ServiceError`. */
  def patchRow(id: DataSourceId, rowId: String, updatedAtRaw: String, data: Vector[JsValue], user: AuthenticatedUser): Future[Either[ServiceError, RowMutationResult]] =
    parseInstant(updatedAtRaw) match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"updatedAt is missing or not a valid ISO-8601 instant: '$updatedAtRaw'")))
      case Some(expectedUpdatedAt) =>
        dataSourceRepo.findByIdOwned(id, user).flatMap {
          case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
          case Some(_: DatasetSource) =>
            val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
            dataSourceRepo.patchRow(id, rowId, data, expectedUpdatedAt, now, user).flatMap {
              case Left(RowMutationFailure.SourceNotFound)          => Future.successful(Left(ServiceError.NotFound("Data source not found")))
              case Left(RowMutationFailure.RowNotFound)             => Future.successful(Left(ServiceError.NotFound("Row not found")))
              case Left(RowMutationFailure.ValidationFailed(msg))   => Future.successful(Left(ServiceError.BadRequest(msg)))
              case Left(RowMutationFailure.StalePrecondition(cur))  =>
                Future.successful(Left(ServiceError.Conflict(s"row $rowId was modified concurrently: expected updatedAt '$expectedUpdatedAt', current is '$cur'")))
              case Right((ds, row)) =>
                audit("data_source.rows.patch", Some(ds.id.value), user)
                triggerAutoRunAwaited(id, user).map { denied =>
                  Right(RowMutationResult.fromRepositoryRow(ds, row, denied))
                }
            }
          case Some(_) => Future.successful(Left(ServiceError.BadRequest("row writes are only supported for dataset sources")))
        }
    }

  /** HEL-1078 design.md D6: same precedence order as `patchRow`, minus the validation step (there
   *  is no submitted row to validate on DELETE). */
  def deleteRow(id: DataSourceId, rowId: String, updatedAtRaw: String, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    parseInstant(updatedAtRaw) match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"updatedAt is missing or not a valid ISO-8601 instant: '$updatedAtRaw'")))
      case Some(expectedUpdatedAt) =>
        dataSourceRepo.findByIdOwned(id, user).flatMap {
          case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
          case Some(_: DatasetSource) =>
            val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
            dataSourceRepo.deleteRow(id, rowId, expectedUpdatedAt, now, user).map {
              case Left(RowMutationFailure.SourceNotFound)          => Left(ServiceError.NotFound("Data source not found"))
              case Left(RowMutationFailure.RowNotFound)             => Left(ServiceError.NotFound("Row not found"))
              case Left(RowMutationFailure.ValidationFailed(msg))   => Left(ServiceError.BadRequest(msg))
              case Left(RowMutationFailure.StalePrecondition(cur))  =>
                Left(ServiceError.Conflict(s"row $rowId was modified concurrently: expected updatedAt '$expectedUpdatedAt', current is '$cur'"))
              case Right(ds) =>
                audit("data_source.rows.delete", Some(ds.id.value), user)
                triggerAutoRunFireAndForget(id, user)
                Right(())
            }
          case Some(_) => Future.successful(Left(ServiceError.BadRequest("row writes are only supported for dataset sources")))
        }
    }
}

package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.connectors.{SchemaUnit, SchemaUnits}
import com.helio.domain.engine.{DatasetRowValidator, SchemaField, SchemaInferenceEngine}
import com.helio.api.protocols.sources.StaticDataPayload
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import SourceConfigParsing._
import spray.json._

import java.nio.file.Paths
import java.time.Instant
import java.time.temporal.ChronoUnit
import scala.concurrent.Future

private[sources] trait DataSourceRefreshOps { self: DataSourceService =>

  /** Unified refresh entry point. The route provides:
   *  - `None` for CSV — service re-reads the stored file.
   *  - `Some(payload)` for Static — service rewrites the stored config.
   *
   *  Mismatches (CSV with a payload, Static without one, other types) all map
   *  back to the same `400 BadRequest` shape that the pre-CS2b routes emitted. */
  def refresh(sourceId: DataSourceId, staticPayload: Option[StaticDataPayload], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    SchemaUnits.production.scoped(user.id.value)(refresh(sourceId, staticPayload, user, _))

  /** [[refresh]] for a request that carries the list into its response: its own unit holds the claim until the bytes are written. */
  def refresh(
      sourceId: DataSourceId,
      staticPayload: Option[StaticDataPayload],
      user: AuthenticatedUser,
      // HEL-2239 D6: the previous list of a file refresh is claimed on the request's unit, which holds it until the answer is written.
      unit: SchemaUnit
  ): Future[Either[ServiceError, DataSource]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(s: DatasetSource) =>
        staticPayload match {
          case Some(payload) if payload.rows.size > staticMaxRows =>
            Future.successful(Left(ServiceError.BadRequest(s"Payload exceeds the maximum of $staticMaxRows rows")))
          case Some(payload) => applyStaticRefresh(s, payload, user)
          case None          => Future.successful(Left(ServiceError.BadRequest("refresh is only supported for csv and static sources")))
        }
      // HEL-2239 D6: a file refresh answers with the list from BEFORE it, so that list is read before anything is written.
      case Some(c: CsvSource) =>
        withPreviousColumns(c, user, unit)(refreshCsv(_, user))
      case Some(t: TextSource) =>
        withPreviousColumns(t, user, unit)(refreshText(_, user))
      case Some(p: PdfSource) =>
        withPreviousColumns(p, user, unit)(refreshPdf(_, user))
      case Some(i: ImageSource) =>
        withPreviousColumns(i, user, unit)(refreshImage(_, user))
      case Some(_: WebhookSource) =>
        Future.successful(Left(ServiceError.BadRequest(SourceWebhookOps.NothingToFetch)))
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("refresh is only supported for csv, static, text, pdf, and image sources")))
    }.map {
      case r @ Right(ds) =>
        audit("data_source.refresh", Some(ds.id.value), user)
        r
      case l => l
    }

  private def withPreviousColumns[S <: DataSource](source: S, user: AuthenticatedUser, unit: SchemaUnit)(
      refresh: S => Future[Either[ServiceError, DataSource]]
  ): Future[Either[ServiceError, DataSource]] =
    storedLists.held(source, SchemaScope.Owned(user), unit).flatMap {
      case Left(err)          => Future.successful(Left(err))
      case Right(withColumns) => refresh(withColumns.asInstanceOf[S]) // the source it was given with its list attached, so the kind is unchanged
    }

  private def applyStaticRefresh(source: DatasetSource, payload: StaticDataPayload, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] = {
    // HEL-906 cycle 5 (coordinator ruling, AC-3 "boundary validation"): a static refresh
    // accepts the SAME caller-supplied column-`type` shape `createStatic` does -- found live
    // (via a 500, not silently) while running this cycle's full test suite after adding
    // `SchemaField`'s structural guard. Same validation, same 400 contract, for the same reason.
    val invalidColumns = payload.columns.flatMap { col =>
      DataFieldType.validateAndCanonicalize(col.`type`) match {
        case Left(_)  => Some(col.name -> col.`type`)
        case Right(_) => None
      }
    }
    val badName = DatasetRowValidator.unstorableName(payload.columns.map(_.name)) // HEL-2270: before any message that quotes a name
    if (badName.isDefined) Future.successful(Left(ServiceError.BadRequest(badName.mkString)))
    else if (invalidColumns.nonEmpty) {
      val detail = invalidColumns.map { case (name, badType) => s"'$name': '$badType'" }.mkString(", ")
      Future.successful(Left(ServiceError.BadRequest(
        s"Invalid column type(s): $detail. Valid types: ${DataFieldType.CanonicalWireValues.mkString(", ")}"
      )))
    } else {
      // HEL-1076 design.md Decision 8: an incoming refresh's rows are validated against the NEW
      // declaration being written, not the old one -- there is no "editing declaration with
      // existing rows" window on this path (the whole declaration+rows are replaced together).
      val declaredColumns = payload.columns.map { c =>
        val fieldType = DataFieldType.fromString(
          DataFieldType.validateAndCanonicalize(c.`type`).getOrElse(c.`type`)
        ).getOrElse(DataFieldType.StringType)
        DatasetFieldDeclaration(c.name, fieldType, c.required.getOrElse(false), c.default)
      }.toVector
      val defaultErrors = declaredColumns.flatMap(f => DatasetRowValidator.validateDefault(f).left.toOption)
      if (defaultErrors.nonEmpty) {
        Future.successful(Left(ServiceError.BadRequest(defaultErrors.map(DatasetRowValidator.renderDefaultError).mkString("; "))))
      } else {
      // skeptic-final-1.md CR1: truncated to microseconds -- Postgres' `timestamp` column stores
      // microsecond precision, but JDK 21's `Instant.now()` carries nanosecond precision; without
      // truncating, the in-memory value handed to `RowWriteResponse.fromDomain` disagrees with
      // what a subsequent read of the same row actually returns.
      val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
      // HEL-1077 design.md D1 (round-2 correction): validation, the delete-then-insert, and the
      // `inferred_schema` recompute all now happen INSIDE `replaceRows`'s own locked transaction
      // (`declaration = Some(...)` -- write this new schema) -- the pre-call `DatasetRowValidator
      // .validate` this method used to run here is removed to avoid validating twice against two
      // possibly-inconsistent reads (tasks.md 1.4).
      dataSourceRepo.replaceRows(source.id, Some(declaredColumns), payload.rows, staticMaxRows, now, user).map {
        case None                => Left(ServiceError.NotFound("Data source not found"))
        case Some(Left(errMsg))  => Left(ServiceError.BadRequest(errMsg))
        case Some(Right((ds, _))) => Right(ds)
      }
      }
    }
  }

  /** Refresh a CSV source (HEL-862): re-read the stored file when it was
   *  upload/inline-created (`sourceUrl` is `None`, byte-for-byte the
   *  pre-existing behaviour including the `NoSuchFileException` message), or
   *  re-fetch via the shared [[CsvUrlFetch]] helper and overwrite the stored
   *  snapshot when it was URL-created (`sourceUrl` is `Some(url)`). */
  private def refreshCsv(source: CsvSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    source.config.sourceUrl match {
      case None =>
        if (source.config.path.isEmpty)
          Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
        else
          fileSystem.read(source.config.path).flatMap { bytes =>
            finishCsvRefresh(source, bytes, user)
          }.recover {
            case _: java.nio.file.NoSuchFileException =>
              Left(ServiceError.BadRequest(
                "Source file is missing on disk; the source can no longer be refreshed. Delete this source and re-upload the file."
              ))
          }
      case Some(url) =>
        CsvUrlFetch.fetch(url, CsvUrlFetch.maxFileSizeBytes, resolveHost, isBlocked).flatMap {
          case Left(err) =>
            Future.successful(Left(csvUrlErrorToServiceError(err)))
          case Right(bytes) =>
            CsvLimits.violation(bytes) match {
              case Some(msg) => Future.successful(Left(ServiceError.PayloadTooLarge(msg)))
              case None      => fileSystem.write(source.config.path, bytes).flatMap(_ => inferAndStoreRefreshedSchema(source, bytes, user)) // violation already matched above, once
            }
        }
    }

  private def finishCsvRefresh(source: CsvSource, bytes: Array[Byte], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    CsvLimits.violation(bytes) match {
      case Some(msg) => Future.successful(Left(ServiceError.PayloadTooLarge(msg)))
      case None      => inferAndStoreRefreshedSchema(source, bytes, user)
    }

  private def inferAndStoreRefreshedSchema(source: CsvSource, bytes: Array[Byte], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] = {
    val schema = SchemaInferenceEngine.fromCsvBytes(bytes)
    val now    = Instant.now()
    val fields = schema.fields.map(f =>
      DataField(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)
    ).toVector
    upsertSourceDataType(source, fields, user, now, persistNullable = true).map(_ => Right(source))
  }

  /** Refresh a text source (HEL-215): re-read the stored file when it was
   *  upload-created (`sourceUrl` is `None`), or re-fetch and overwrite the
   *  stored file when it was URL-created (`sourceUrl` is `Some(url)`). Either
   *  way, the source's own `inferred_schema` (fixed to `{content, filename, sizeBytes}`)
   *  is re-upserted (values only change on the next pipeline run, per the
   *  pipeline-only-bindings invariant). */
  private def refreshText(source: TextSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    source.config.sourceUrl match {
      case None =>
        if (source.config.path.isEmpty)
          Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
        else
          fileSystem.read(source.config.path).flatMap { bytes =>
            finishTextRefresh(source, bytes, user)
          }.recover {
            case _: java.nio.file.NoSuchFileException =>
              Left(ServiceError.BadRequest(
                "Source file is missing on disk; the source can no longer be refreshed. Delete this source and re-upload the file."
              ))
          }
      case Some(url) =>
        ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
          case Left(err) =>
            Future.successful(Left(ServiceError.BadGateway(err)))
          case Right(bytes) =>
            if (bytes.length.toLong > textMaxBytes)
              Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $textMaxBytes bytes")))
            else
              fileSystem.write(source.config.path, bytes).flatMap(_ => finishTextRefresh(source, bytes, user))
        }
    }

  private def finishTextRefresh(source: TextSource, bytes: Array[Byte], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] = {
    val now      = Instant.now()
    val filename = Paths.get(source.config.path).getFileName.toString
    val fields   = ContentSourceSupport.metadataFields(DataFieldType.StringBodyType, filename, bytes.length.toLong)
    upsertSourceDataType(source, fields, user, now).map(_ => Right(source))
  }

  /** Refresh a PDF source (HEL-214): re-read the stored file when it was
   *  upload-created (`sourceUrl` is `None`), or re-fetch and overwrite the
   *  stored file when it was URL-created (`sourceUrl` is `Some(url)`). Either
   *  way, the refreshed bytes are re-validated via `PdfTextSupport.validate`
   *  (catches a file that's become corrupt/encrypted on disk/upstream since
   *  ingest-time validation) before the source's own fixed `inferred_schema`
   *  is re-upserted. */
  private def refreshPdf(source: PdfSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    source.config.sourceUrl match {
      case None =>
        if (source.config.path.isEmpty)
          Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
        else
          fileSystem.read(source.config.path).flatMap { bytes =>
            finishPdfRefresh(source, bytes, user)
          }.recover {
            case _: java.nio.file.NoSuchFileException =>
              Left(ServiceError.BadRequest(
                "Source file is missing on disk; the source can no longer be refreshed. Delete this source and re-upload the file."
              ))
          }
      case Some(url) =>
        ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
          case Left(err) =>
            Future.successful(Left(ServiceError.BadGateway(err)))
          case Right(bytes) =>
            if (bytes.length.toLong > pdfMaxBytes)
              Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $pdfMaxBytes bytes")))
            else
              fileSystem.write(source.config.path, bytes).flatMap(_ => finishPdfRefresh(source, bytes, user))
        }
    }

  private def finishPdfRefresh(source: PdfSource, bytes: Array[Byte], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    PdfTextSupport.validate(bytes) match {
      case Left(msg) =>
        Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(_) =>
        val now      = Instant.now()
        val filename = Paths.get(source.config.path).getFileName.toString
        val fields   = pdfFields(filename, bytes.length.toLong)
        upsertSourceDataType(source, fields, user, now).map(_ => Right(source))
    }

  /** Refresh an image source (HEL-216): re-read the stored file when it was
   *  upload-created (`sourceUrl` is `None`), or re-fetch and overwrite the
   *  stored file when it was URL-created (`sourceUrl` is `Some(url)`). Either
   *  way, the source's own fixed `inferred_schema` is re-upserted and
   *  `width`/`height`/`mimeType` are re-derived from the (re-read or
   *  re-fetched) bytes. */
  private def refreshImage(source: ImageSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    source.config.sourceUrl match {
      case None =>
        if (source.config.path.isEmpty)
          Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
        else
          fileSystem.read(source.config.path).flatMap { bytes =>
            finishImageRefresh(source, bytes, user)
          }.recover {
            case _: java.nio.file.NoSuchFileException =>
              Left(ServiceError.BadRequest(
                "Source file is missing on disk; the source can no longer be refreshed. Delete this source and re-upload the file."
              ))
          }
      case Some(url) =>
        ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
          case Left(err) =>
            Future.successful(Left(ServiceError.BadGateway(err)))
          case Right(bytes) =>
            if (bytes.length.toLong > imageMaxBytes)
              Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $imageMaxBytes bytes")))
            else
              fileSystem.write(source.config.path, bytes).flatMap(_ => finishImageRefresh(source, bytes, user))
        }
    }

  private def finishImageRefresh(source: ImageSource, bytes: Array[Byte], user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] = {
    val filename = Paths.get(source.config.path).getFileName.toString
    ImageSourceSupport.dimensionsAndMime(bytes, filename) match {
      case Left(msg) =>
        Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right((_, _, _)) =>
        val now    = Instant.now()
        val fields = ContentSourceSupport.metadataFields(DataFieldType.BinaryRefType, filename, bytes.length.toLong) ++
          Vector(
            DataField("width", "Width", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
            DataField("height", "Height", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
            DataField("mimeType", "MIME Type", DataFieldType.asString(DataFieldType.StringType), nullable = false)
          )
        upsertSourceDataType(source, fields, user, now).map(_ => Right(source))
    }
  }

  /** HEL-904 (design.md line 92): writes the re-inferred schema straight onto the source's own
   *  `inferred_schema` column — there is no companion `DataType` row to find-or-create anymore,
   *  so this is a plain upsert onto `source.id` via `DataSourceRepository.upsertInferredSchema`.
   *  Still the recovery primitive that lets the Sources page "Refresh" affordance heal orphan
   *  state (HEL-256's original motivation), just against a column instead of a linked row. */
  private def upsertSourceDataType(
      source: DataSource,
      fields: Vector[DataField],
      user: AuthenticatedUser,
      now: Instant,
      persistNullable: Boolean = false
  ): Future[DataSource] =
    // HEL-1424: only CSV refresh records nullability; text/pdf/image keep `None` (their reported value is unchanged).
    dataSourceRepo.upsertInferredSchema(
      source.id,
      fields.map(f => SchemaField(f.name, f.dataType, if (persistNullable) Some(f.nullable) else None)),
      now,
      user
    )
      .map(_.getOrElse(source))
}

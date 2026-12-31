package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.engine.{RequestNameLimits, SchemaField, SchemaInferenceEngine}
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.sources.FieldOverridePayload
import com.helio.domain.model._
import com.helio.infrastructure.storage.FileSystem
import SourceConfigParsing._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceCsvTextCreateOps { self: DataSourceService =>

  def createCsv(
      name: String,
      bytes: Array[Byte],
      overrides: Vector[FieldOverridePayload],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    CsvLimits.violation(bytes) match {
      case Some(msg) => Future.successful(Left(ServiceError.PayloadTooLarge(msg)))
      case None if RequestNameLimits.problem(overrides.map(_.name)).isDefined =>
        Future.successful(Left(ServiceError.BadRequest(RequestNameLimits.Message))) // HEL-2221: before `.toMap` hashes the override names
      case None      => createCsvWithinLimits(name, bytes, overrides, user, tag)
    }

  private def createCsvWithinLimits(
      name: String,
      bytes: Array[Byte],
      overrides: Vector[FieldOverridePayload],
      user: AuthenticatedUser,
      tag: Option[String]
  ): Future[Either[ServiceError, DataSource]] =
    RequestValidation.validateTag(tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(validTag) =>
    if (!DataSourceCsvSupport.isValidUtf8(bytes))
        Future.successful(Left(ServiceError.BadRequest("File must be UTF-8 encoded")))
    else {
        // HEL-893 design D3/tasks.md 3.1: a CSV column materializes as `String`, always -- a
        // field override asking for anything else would re-create the exact declared-vs-runtime
        // defect this change removes, in one click. Reject loudly (naming the `cast` step) rather
        // than silently coercing to `string`, since silently discarding an explicit instruction
        // is the failure mode this whole ticket exists to close. This is the ONE real CSV
        // override-application site -- `createCsvUrl`/`finishCsvRefresh`/`infer` accept no
        // overrides at all, and `SchemaInferenceFacade.toSchemaFields` serves only the generic
        // REST/SQL/JSON `ConnectorDriver` path and must NOT be touched (it would regress those).
        val nonStringOverrides = overrides.filterNot(o => DataFieldType.canonicalizeLegacy(o.dataType) == "string")
        if (nonStringOverrides.nonEmpty) {
          val names = nonStringOverrides.map(_.name).mkString(", ")
          Future.successful(Left(ServiceError.BadRequest(
            s"CSV columns always materialize as string; cannot override type for: $names. " +
              "Use a 'cast' pipeline step to convert values after ingestion."
          )))
        } else {
        val overridesMap = overrides.map(o => o.name -> o).toMap
        val schema       = SchemaInferenceEngine.fromCsvBytes(bytes)
        val now          = Instant.now()
        val sourceId     = DataSourceId(UUID.randomUUID().toString)
        val filePath     = s"csv/${sourceId.value}.csv"
        val source = CsvSource(
          id        = sourceId,
          name      = name,
          ownerId   = user.id,
          createdAt = now,
          updatedAt = now,
          config    = CsvSourceConfig(filePath),
          tag       = validTag
        )
        compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createCsv") {
          fileSystem.write(filePath, bytes).flatMap { _ =>
          dataSourceRepo.insert(source, user).flatMap { ds =>
            val fields = schema.fields.map { f =>
              val ov = overridesMap.get(f.name)
              // Every override was already validated as `string` above; `dataType` is retained
              // only so a `displayName`-only override still applies without dropping the type.
              SchemaField(f.name, ov.map(o => DataFieldType.canonicalizeLegacy(o.dataType)).getOrElse(DataFieldType.asString(f.dataType)), Some(f.nullable))
            }.toVector
            dataSourceRepo.upsertInferredSchema(ds, fields, now, user).map { write =>
              audit("data_source.create", Some(ds.id.value), user)
              Right(ColumnReadAnswer.created(write, ds))
            }
          }
        }
        }
        }
    }
    }

  /** Map a [[CsvUrlFetchError]] to its `ServiceError` per design.md
   *  Decision 2's mapping table — deliberately NOT `createTextUrl`/
   *  `refreshText`'s uniform `BadGateway` mapping, which would emit 502 for a
   *  rejected scheme and for an oversize body. */
  private[sources] def csvUrlErrorToServiceError(err: CsvUrlFetchError): ServiceError = err match {
    case CsvUrlFetchError.InvalidScheme(msg) => ServiceError.BadRequest(msg)
    case CsvUrlFetchError.Upstream(msg)      => ServiceError.BadGateway(msg)
    case CsvUrlFetchError.TooLarge(msg)      => ServiceError.PayloadTooLarge(msg)
    case CsvUrlFetchError.NotCsv(msg)        => ServiceError.BadRequest(msg)
  }

  /** URL path (HEL-862): fetches the URL via the shared [[CsvUrlFetch]]
   *  helper — https-only, SSRF-guarded, size-limited, non-CSV-body-gated —
   *  then stores the bytes exactly like an upload at the fixed
   *  `csv/<id>.csv` path and persists `sourceUrl` so refresh/run can
   *  re-fetch. Validates and fetches BEFORE persisting (design.md Decision 5)
   *  so a failed fetch leaves no data source row and no stored file. No
   *  `filenameFromUrl`/`validateExtension` — CSV has no filename metadata
   *  field and an extensionless/query-driven CSV endpoint is the target use
   *  case (design.md Decision 6). */
  def createCsvUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    if (name.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else RequestValidation.validateTag(tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(validTag) =>
        CsvUrlFetch.fetch(url, CsvUrlFetch.maxFileSizeBytes, resolveHost, isBlocked).flatMap {
          case Left(err) =>
            Future.successful(Left(csvUrlErrorToServiceError(err)))
          case Right(bytes) =>
            CsvLimits.violation(bytes) match {
              case Some(msg) => Future.successful(Left(ServiceError.PayloadTooLarge(msg)))
              case None =>
                if (!DataSourceCsvSupport.isValidUtf8(bytes))
                  Future.successful(Left(ServiceError.BadRequest("File must be UTF-8 encoded")))
                else {
                  val schema   = SchemaInferenceEngine.fromCsvBytes(bytes)
                  val now      = Instant.now()
                  val sourceId = DataSourceId(UUID.randomUUID().toString)
                  val filePath = s"csv/${sourceId.value}.csv"
                  val source = CsvSource(
                    id        = sourceId,
                    name      = name.trim,
                    ownerId   = user.id,
                    createdAt = now,
                    updatedAt = now,
                    config    = CsvSourceConfig(filePath, sourceUrl = Some(url)),
                    tag       = validTag
                  )
                  compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createCsvUrl") {
                    fileSystem.write(filePath, bytes).flatMap { _ =>
                      dataSourceRepo.insert(source, user).flatMap { ds =>
                        val fields = schema.fields.map(f =>
                          SchemaField(f.name, DataFieldType.asString(f.dataType), Some(f.nullable))
                        ).toVector
                        dataSourceRepo.upsertInferredSchema(ds, fields, now, user).map { write =>
                          audit("data_source.create", Some(ds.id.value), user)
                          Right(ColumnReadAnswer.created(write, ds))
                        }
                      }
                    }
                  }
                }
            }
        }
    }

  /** Upload path: `filename` is the original uploaded file's name (used only
   *  to determine + validate the extension; the stored `path`'s basename is
   *  what's reported as the `filename` field value at pipeline-run time). */
  def createTextUpload(
      name: String,
      bytes: Array[Byte],
      filename: String,
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    ingestText(name, filename, bytes, sourceUrl = None, user, tag)

  /** URL path: fetches the URL's raw bytes via `ContentSourceSupport.fetchUrl`
   *  and stores them exactly like an upload (`config.sourceUrl` set so
   *  refresh re-fetches instead of re-reading). */
  def createTextUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
      case Left(err) =>
        Future.successful(Left(ServiceError.BadGateway(err)))
      case Right(bytes) =>
        ingestText(name, ContentSourceSupport.filenameFromUrl(url), bytes, sourceUrl = Some(url), user, tag)
    }

  /** Shared ingestion path for both text-source creation modes: extension
   *  validation, size enforcement, UTF-8 validation, `FileSystem` write at
   *  `text/<sourceId>.<ext>`, and `inferred_schema` upsert via
   *  `ContentSourceSupport.metadataFields(StringBodyType, ...)`. */
  private def ingestText(
      name: String,
      filename: String,
      bytes: Array[Byte],
      sourceUrl: Option[String],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    if (name.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else RequestValidation.validateTag(tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(validTag) =>
      ContentSourceSupport.validateExtension(filename, ContentSourceSupport.TextExtensions) match {
        case Left(msg) =>
          Future.successful(Left(ServiceError.BadRequest(msg)))
        case Right(ext) =>
          if (bytes.length.toLong > textMaxBytes)
            Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $textMaxBytes bytes")))
          else
            DataSourceCsvSupport.decodeUtf8(bytes) match {
              case None =>
                Future.successful(Left(ServiceError.BadRequest("File must be UTF-8 encoded")))
              case Some(_) =>
                val now      = Instant.now()
                val sourceId = DataSourceId(UUID.randomUUID().toString)
                val filePath = s"text/${sourceId.value}.$ext"
                val source = TextSource(
                  id        = sourceId,
                  name      = name.trim,
                  ownerId   = user.id,
                  createdAt = now,
                  updatedAt = now,
                  config    = TextSourceConfig(filePath, sourceUrl),
                  tag       = validTag
                )
                compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createText") {
                  fileSystem.write(filePath, bytes).flatMap { _ =>
                  dataSourceRepo.insert(source, user).flatMap { ds =>
                    val fields = ContentSourceSupport.metadataFields(DataFieldType.StringBodyType, filename, bytes.length.toLong)
                      .map(f => SchemaField(f.name, f.dataType))
                    dataSourceRepo.upsertInferredSchema(ds, fields, now, user).map { write =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(ColumnReadAnswer.created(write, ds))
                    }
                  }
                }
                }
            }
      }
    }
}

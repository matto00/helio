package com.helio.services.sources

import com.helio.services.{FormSubmitError, ServiceError}
import com.helio.services.audit.AuditService
import com.helio.services.dashboards.DashboardWriteRefusal
import com.helio.domain.engine.{DatasetRowValidator, DatasetSchemaMigration, PipelineRowJson, SchemaField, SchemaInferenceEngine}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.stream.Materializer
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.sources.{CsvPreviewResponse, DatasetFieldResponse, DatasetSchemaResponse, DatasetSchemaUpdateResponse, FieldAggregateResponse, FieldOverridePayload, InferredFieldResponse, InferredSchemaResponse, SchemaFieldRejection, SchemaUpdateConflictResponse, StaticColumnPayload, StaticDataPayload, StaticDataSourceRequest, UpdateDataSourceRequest, UpdateDatasetSchemaRequest}
import com.helio.domain.connectors.SqlPoolRegistry
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.persistence.sources.DataSourceReferenceRepository.SourceReferences
import com.helio.infrastructure.persistence.sources.DataSourceRepository.{DatasetRowRow, RowListPage, RowMutationFailure}
import com.helio.infrastructure.storage.FileSystem
import com.helio.services.pipelines.{AutoRunTriggerService, EvaluatedPipeline}
import SourceConfigParsing._
import spray.json._

import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Paths
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** Business logic for CSV + Static + Text (HEL-215) + Pdf (HEL-214) +
 *  Image (HEL-216) data
 *  sources.
 *
 *  CSV inserts and previews carry raw bytes (already unmarshalled by the route
 *  layer from `Multipart.FormData`) so the service stays free of Pekko HTTP
 *  types. `Materializer` is passed explicitly because the CSV write path uses
 *  `fileSystem.write` which may internally stream. `ActorSystem` is passed
 *  explicitly for `ContentSourceSupport.fetchUrl` (text-source and
 *  image-source URL ingestion).
 *
 *  `resolveHost` defaults to [[ContentSourceSupport.defaultResolveHost]] (real
 *  DNS) and `isBlocked` defaults to [[ContentSourceSupport.isBlockedAddress]]
 *  (host-agnostic); both are forwarded to every `ContentSourceSupport.fetchUrl`
 *  call this service makes — production (`ApiRoutes`/`Main`) never overrides
 *  either, so the SSRF guard (including the cycle-3 DNS-rebinding pin — see
 *  `ContentSourceSupport.fetchUrl`) is always strict in production. The
 *  overrides exist solely so tests can exercise this service's URL-ingestion
 *  business logic (`inferred_schema` upsert, refresh-and-overwrite, etc.)
 *  against a local test HTTP server without weakening the guard for any
 *  other host: `isBlocked` (keyed on hostname) is the intended seam for
 *  admitting a single known-safe test hostname, since `resolveHost` alone no
 *  longer needs overriding when the test server binds to a hostname
 *  (`"localhost"`) that already resolves correctly via real DNS. */
final class DataSourceService(
    dataSourceRepo: DataSourceRepository,
    fileSystem:     FileSystem,
    resolveHost:    String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked:      (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-477: nullable-optional wiring mirrors this file's other DI.
    auditService: AuditService = null,
    // HEL-1093 (design.md Decision 2): nullable-optional wiring mirrors auditService above --
    // fixtures that don't pass an AutoRunTriggerService simply skip the debounce-scheduling call
    // on every row-mutation method's successful-write branch (this class's own null-checked
    // `triggerAutoRun` helper below).
    autoRunTriggerService: AutoRunTriggerService = null,
    // HEL-1497: nullable-optional like the two above -- when present, deleting a `rest_api` source also removes its
    // unadopted auto-created Connector (see `removeUnadoptedConnector`); when null, that cleanup is skipped.
    connectorRepo: ConnectorRepository = null
)(implicit ec: ExecutionContext, @annotation.unused mat: Materializer, system: ActorSystem[_]) {

  private val log = LoggerFactory.getLogger(getClass)

  private val staticMaxRows = DataSourceService.DatasetMaxRows

  private val connectorCleanup: ImplicitConnectorCleanup =
    if (connectorRepo == null) null else new ImplicitConnectorCleanup(dataSourceRepo, connectorRepo)

  private def audit(action: String, resourceId: Option[String], user: AuthenticatedUser, metadata: JsValue = JsObject.empty): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", resourceId, metadata)

  /** HEL-1494: runs a create chain that starts with a file write (write, row insert, schema upsert, audit) and, when it
   *  FAILS, removes what this request created before re-raising the original failure unchanged: first the row (by the
   *  fresh `sourceId`, owner-scoped; `false` when the insert never happened), then, only if the row step did not fail,
   *  the stored object at the fresh `filePath`. A row left with its file intact is consistent; a row left pointing at a
   *  deleted file would be a broken source. Only failed Futures are compensated (a `Left` passes through). A cleanup
   *  failure is logged (ids, path, exception class) and never replaces the original error. */
  private def compensatingFileCreate[A](sourceId: DataSourceId, filePath: String, user: AuthenticatedUser, context: String)(body: => Future[A]): Future[A] =
    Future.unit.flatMap(_ => body).transformWith {
      case Success(value) => Future.successful(value)
      case Failure(ex) =>
        deleteCreatedRow(sourceId, user, context).flatMap { rowStepOk =>
          if (rowStepOk) deleteStoredObject(filePath, context).map(_ => ()) else Future.unit
        }.transformWith(_ => Future.failed[A](ex))
    }

  /** The row half of [[compensatingFileCreate]]; never fails. `true` when the row is gone or never existed. */
  private def deleteCreatedRow(sourceId: DataSourceId, user: AuthenticatedUser, context: String): Future[Boolean] =
    Future.unit.flatMap(_ => dataSourceRepo.delete(sourceId, user)).map(_ => true).recover { case cleanupEx =>
      log.warn(s"$context failed to delete the row of source ${sourceId.value}, keeping its file: ${ImplicitConnectorCleanup.describeFailure(cleanupEx)}")
      false
    }

  /** Removes one stored object by exact path; never throws (the shared [[StoredObjectCleanup]] helper). */
  private def deleteStoredObject(path: String, context: String): Future[Boolean] =
    StoredObjectCleanup.delete(fileSystem, path, context)

  /** HEL-1093 (design.md Decision 2): fire-and-forget from `deleteRow`'s successful-write branch
   *  ONLY, alongside `audit(...)` -- unchanged by HEL-1096 (owner ruling, design.md Non-Goals:
   *  `DELETE`'s `204`/no-body contract must not change). Wrapped in `.recover` that logs and
   *  swallows any exception -- a debounce-scheduling failure must never fail the write itself,
   *  exactly like `audit`'s own optional/no-op convention. */
  private def triggerAutoRunFireAndForget(dataSourceId: DataSourceId, user: AuthenticatedUser): Unit =
    if (autoRunTriggerService != null)
      autoRunTriggerService.triggerAutoRun(dataSourceId, user, Instant.now()).recover { case ex =>
        log.error(s"DataSourceService: triggerAutoRun failed for data source ${dataSourceId.value}", ex)
      }

  /** HEL-1096 (design.md D1): AWAITED form used by `appendRows`/`appendFormRow`/`replaceRows`/
   *  `patchRow` -- the four in-scope call sites -- so denied-and-visible pipelines can be folded
   *  into each method's response. Still never fails the write itself: a debounce-scheduling
   *  failure is logged and degrades to "no denials reported" (`Vector.empty`), exactly like the
   *  fire-and-forget form's `.recover` swallows it, just no longer discarding the SUCCESS path
   *  too. */
  private def triggerAutoRunAwaited(dataSourceId: DataSourceId, user: AuthenticatedUser): Future[Vector[EvaluatedPipeline.Denied]] =
    if (autoRunTriggerService != null)
      autoRunTriggerService.triggerAutoRun(dataSourceId, user, Instant.now())
        .map(_.collect { case d: EvaluatedPipeline.Denied => d })
        .recover { case ex =>
          log.error(s"DataSourceService: triggerAutoRun failed for data source ${dataSourceId.value}", ex)
          Vector.empty
        }
    else Future.successful(Vector.empty)

  /** Max upload / URL-fetch size for text/PDF/image sources (HEL-215/214/216).
   *  HEL-881: hoisted to `ContentSourceSupport` so this manual-refresh path and
   *  the pipeline-engine run-path seam (`PipelineRunService`) read the same
   *  values rather than each keeping its own literal default that could
   *  silently diverge — unchanged in value from the pre-existing defaults
   *  defined here. */
  private def textMaxBytes: Long  = ContentSourceSupport.textMaxBytes
  private def pdfMaxBytes: Long   = ContentSourceSupport.pdfMaxBytes
  private def imageMaxBytes: Long = ContentSourceSupport.imageMaxBytes


  /** `tag`, when given, exact-matches (HEL-366 tasks.md 2.5) — `None` is the
   *  pre-existing unfiltered behavior. */
  def findAll(user: AuthenticatedUser, page: Page, tag: Option[String] = None): Future[PagedResult[DataSource]] =
    dataSourceRepo.findAll(user.id, page, tag)

  /** HEL-1258: the reference summary of EVERY data source the caller owns that has at least one reference --
   *  the same finder, kinds and visibility as the delete guard (`delete`), in a constant number of queries
   *  (one owned-id read + the finder's three), never one per source. A source the caller does not own is never
   *  in the id set, so no hidden reference count can be probed for someone else's source. Ordered by source id
   *  for a stable wire order. */
  def findReferenceSummaries(user: AuthenticatedUser): Future[Vector[(String, SourceReferences)]] =
    dataSourceRepo.findOwnedIds(user.id).flatMap { ids =>
      dataSourceRepo.findReferencesFor(ids, user).map(_.toVector.filter(!_._2.isEmpty).sortBy(_._1))
    }

  /** Owner-scoped single-resource read (HEL-661 design.md D3), added when `WorkspaceSearchService.
   *  getResource` needed a single-owned-resource fetch over `DataSourceRepository.findByIdOwned`
   *  and only `DataTypeService`/`MetricService` (both since retired by HEL-904) and `PipelineService`
   *  (via `findSummaryById`) exposed that shape at the service layer. */
  def findById(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    dataSourceRepo.findByIdOwned(id, user).map {
      case Some(ds) => Right(ds)
      case None     => Left(ServiceError.NotFound("Data source not found"))
    }


  def createStatic(req: StaticDataSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    DataSourceService.validateStatic(req, staticMaxRows) match {
      case Left(err) => Future.successful(Left(err))
      case Right(checked) =>
        val now      = Instant.now()
        val sourceId = DataSourceId(UUID.randomUUID().toString)
        val source   = DatasetSource(
          id        = sourceId,
          name      = req.name.trim,
          ownerId   = user.id,
          createdAt = now,
          updatedAt = now,
          tag       = checked.tag
        )
        // HEL-1074: the {columns, rows} payload is written into `dataset_rows` + `dataset_schema` (declared columns),
        // atomically alongside the `data_sources` insert (design.md Decision 7).
        dataSourceRepo.insertDatasetSource(source, checked.declaredColumns, checked.validatedRows, checked.fields, user).map { ds =>
          audit("data_source.create", Some(ds.id.value), user)
          Right(ds)
        }
    }


  def createCsv(
      name: String,
      bytes: Array[Byte],
      overrides: Vector[FieldOverridePayload],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    CsvLimits.violation(bytes) match {
      case Some(msg) => Future.successful(Left(ServiceError.PayloadTooLarge(msg)))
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
            dataSourceRepo.upsertInferredSchema(ds.id, fields, now, user).map { updated =>
              audit("data_source.create", Some(ds.id.value), user)
              Right(updated.getOrElse(ds))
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
  private def csvUrlErrorToServiceError(err: CsvUrlFetchError): ServiceError = err match {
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
          case Right(bytes) if CsvLimits.violation(bytes).isDefined =>
            Future.successful(Left(ServiceError.PayloadTooLarge(CsvLimits.message)))
          case Right(bytes) =>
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
                    dataSourceRepo.upsertInferredSchema(ds.id, fields, now, user).map { updated =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(updated.getOrElse(ds))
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
                    dataSourceRepo.upsertInferredSchema(ds.id, fields, now, user).map { updated =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(updated.getOrElse(ds))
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
  def createPdfUpload(
      name: String,
      bytes: Array[Byte],
      filename: String,
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    ingestPdf(name, filename, bytes, sourceUrl = None, user, tag)

  /** URL path: fetches the URL's raw bytes via `ContentSourceSupport.fetchUrl`
   *  and stores them exactly like an upload (`config.sourceUrl` set so
   *  refresh re-fetches instead of re-reading). */
  def createPdfUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
      case Left(err) =>
        Future.successful(Left(ServiceError.BadGateway(err)))
      case Right(bytes) =>
        ingestPdf(name, ContentSourceSupport.filenameFromUrl(url), bytes, sourceUrl = Some(url), user, tag)
    }

  /** The PDF connector's inferred field list: the shared `{content,
   *  filename, sizeBytes}` triple from `ContentSourceSupport.metadataFields`
   *  (untouched signature — see design.md's rebase-surface rationale) plus
   *  the PDF-specific `pageNumber`/`pageCount`/`characterCount` fields
   *  appended at this connector layer. */
  private def pdfFields(filename: String, sizeBytes: Long): Vector[DataField] =
    ContentSourceSupport.metadataFields(DataFieldType.StringBodyType, filename, sizeBytes) ++ Vector(
      DataField("pageNumber", "Page Number", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
      DataField("pageCount", "Page Count", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
      DataField("characterCount", "Character Count", DataFieldType.asString(DataFieldType.IntegerType), nullable = false)
    )

  /** Shared ingestion path for both PDF-source creation modes: extension
   *  validation, size enforcement, `PdfTextSupport.validate` (rejects
   *  corrupt/encrypted PDFs at ingest without doing a full text walk),
   *  `FileSystem` write at `pdf/<sourceId>.pdf`, and `inferred_schema` upsert
   *  via [[pdfFields]]. */
  private def ingestPdf(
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
      ContentSourceSupport.validateExtension(filename, ContentSourceSupport.PdfExtensions) match {
        case Left(msg) =>
          Future.successful(Left(ServiceError.BadRequest(msg)))
        case Right(ext) =>
          if (bytes.length.toLong > pdfMaxBytes)
            Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $pdfMaxBytes bytes")))
          else
            PdfTextSupport.validate(bytes) match {
              case Left(msg) =>
                Future.successful(Left(ServiceError.BadRequest(msg)))
              case Right(_) =>
                val now      = Instant.now()
                val sourceId = DataSourceId(UUID.randomUUID().toString)
                val filePath = s"pdf/${sourceId.value}.$ext"
                val source = PdfSource(
                  id        = sourceId,
                  name      = name.trim,
                  ownerId   = user.id,
                  createdAt = now,
                  updatedAt = now,
                  config    = PdfSourceConfig(filePath, sourceUrl),
                  tag       = validTag
                )
                compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createPdf") {
                  fileSystem.write(filePath, bytes).flatMap { _ =>
                  dataSourceRepo.insert(source, user).flatMap { ds =>
                    val fields = pdfFields(filename, bytes.length.toLong).map(f => SchemaField(f.name, f.dataType))
                    dataSourceRepo.upsertInferredSchema(ds.id, fields, now, user).map { updated =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(updated.getOrElse(ds))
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
  def createImageUpload(
      name: String,
      bytes: Array[Byte],
      filename: String,
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    ingestImage(name, filename, bytes, sourceUrl = None, user, tag)

  /** URL path: fetches the URL's raw bytes via `ContentSourceSupport.fetchUrl`
   *  and stores them exactly like an upload (`config.sourceUrl` set so
   *  refresh re-fetches instead of re-reading). */
  def createImageUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
      case Left(err) =>
        Future.successful(Left(ServiceError.BadGateway(err)))
      case Right(bytes) =>
        ingestImage(name, ContentSourceSupport.filenameFromUrl(url), bytes, sourceUrl = Some(url), user, tag)
    }

  /** Shared ingestion path for both image-source creation modes: extension
   *  validation, size enforcement, dimensions/MIME derivation via
   *  `ImageSourceSupport.dimensionsAndMime`, `FileSystem` write at
   *  `image/<sourceId>.<ext>`, and `inferred_schema` upsert via
   *  `ContentSourceSupport.metadataFields(BinaryRefType, ...)` plus
   *  `width`/`height`/`mimeType` appended locally (image-specific, not part
   *  of the generic content contract). */
  private def ingestImage(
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
      ContentSourceSupport.validateExtension(filename, ContentSourceSupport.ImageExtensions) match {
        case Left(msg) =>
          Future.successful(Left(ServiceError.BadRequest(msg)))
        case Right(ext) =>
          if (bytes.length.toLong > imageMaxBytes)
            Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $imageMaxBytes bytes")))
          else
            ImageSourceSupport.dimensionsAndMime(bytes, filename) match {
              case Left(msg) =>
                Future.successful(Left(ServiceError.BadRequest(msg)))
              case Right((width, height, mimeType)) =>
                val now      = Instant.now()
                val sourceId = DataSourceId(UUID.randomUUID().toString)
                val filePath = s"image/${sourceId.value}.$ext"
                val source = ImageSource(
                  id        = sourceId,
                  name      = name.trim,
                  ownerId   = user.id,
                  createdAt = now,
                  updatedAt = now,
                  config    = ImageSourceConfig(filePath, sourceUrl),
                  tag       = validTag
                )
                compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createImage") {
                  fileSystem.write(filePath, bytes).flatMap { _ =>
                  dataSourceRepo.insert(source, user).flatMap { ds =>
                    val fields = (ContentSourceSupport.metadataFields(DataFieldType.BinaryRefType, filename, bytes.length.toLong) ++
                      Vector(
                        DataField("width", "Width", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
                        DataField("height", "Height", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
                        DataField("mimeType", "MIME Type", DataFieldType.asString(DataFieldType.StringType), nullable = false)
                      )).map(f => SchemaField(f.name, f.dataType))
                    dataSourceRepo.upsertInferredSchema(ds.id, fields, now, user).map { updated =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(updated.getOrElse(ds))
                    }
                  }
                }
                }
            }
      }
    }


  def update(sourceId: DataSourceId, req: UpdateDataSourceRequest, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    DataSourceService.validateUpdate(req) match {
      case Left(err) =>
        Future.successful(Left(err))
      case Right(()) =>
        dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
          case None =>
            Future.successful(Left(ServiceError.NotFound("Data source not found")))
          case Some(source) =>
            val newName = req.name.map(_.trim).getOrElse(source.name)
            val now     = Instant.now()
            val updated = source match {
              case c: CsvSource    => c.copy(name = newName, updatedAt = now)
              case r: RestSource   => r.copy(name = newName, updatedAt = now)
              case s: SqlSource    => s.copy(name = newName, updatedAt = now)
              case s: DatasetSource => s.copy(name = newName, updatedAt = now)
              case t: TextSource   => t.copy(name = newName, updatedAt = now)
              case p: PdfSource    => p.copy(name = newName, updatedAt = now)
              case i: ImageSource  => i.copy(name = newName, updatedAt = now)
            }
            dataSourceRepo.update(updated, user).map {
              case None     => Left(ServiceError.NotFound("Data source not found"))
              case Some(ds) =>
                audit("data_source.update", Some(ds.id.value), user)
                Right(ds)
            }
        }
    }

  /** HEL-989 (owner ruling `any-reference`) widened by HEL-1252: 409s whenever ANY persisted config
   *  references `sourceId` -- a pipeline root, a join/lookup/union secondary input, an upsert target, or a
   *  form-panel binding (`DataSourceReferenceRepository`, design.md D1). Visible referencing resources are
   *  named; ones the caller cannot see are counted, never named.
   *
   *  Deleting a multi-root source used to succeed and silently cascade `pipeline_roots -> outputs -> panels`;
   *  a sole root made V99's `hel913_prevent_zero_root_pipelines` trigger raise (P0001); the config references
   *  have no FK and would dangle until run/analyze/submit time. The user removes the reference first.
   *
   *  The check runs BEFORE `deleteFileF` so a refused delete never destroys the backing file. The P0001
   *  recover in `deleteAfterPrecheck` covers only the TOCTOU window for a sole root added between check and
   *  delete; any other reference added in that window has no DB backstop (accepted, documented in the design). */
  def delete(sourceId: DataSourceId, user: AuthenticatedUser): Future[Either[DataSourceDeleteError, Unit]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(DataSourceDeleteError.plain(ServiceError.NotFound("Data source not found"))))
      case Some(source) =>
        dataSourceRepo.findReferences(sourceId, user).flatMap { refs =>
          if (!refs.isEmpty)
            Future.successful(Left(DataSourceDeleteError.conflict(referenceConflict(source, refs))))
          else
            deleteAfterPrecheck(sourceId, user, source)
        }
    }

  /** Extracted from `delete` (HEL-974): the actual delete, run once the any-reference check has cleared. */
  private def deleteAfterPrecheck(sourceId: DataSourceId, user: AuthenticatedUser, source: DataSource): Future[Either[DataSourceDeleteError, Unit]] = {
    // HEL-1434: the row goes FIRST; the object is removed only once the row delete succeeded, so a failing row delete
    // (the zero-root race below, or any other failure) leaves the row AND its file. The queue (V128) also enqueues the
    // key; the drain's later delete finds nothing, which is harmless.
    dataSourceRepo.delete(source.id, user).flatMap(deleted => if (deleted) { SqlPoolRegistry.default.evict(source.id); deleteBackingObject(source) } else Future.unit).map { _ =>
      audit("data_source.delete", Some(source.id.value), user)
      Right(())
    }.recover {
      case ex: PSQLException if isZeroRootViolation(ex) =>
        // HEL-1252 C2: the trigger text embeds the orphaned pipeline ids, which may be hidden from this caller --
        // log the source id and SQLSTATE only, never `ex` or its message.
        log.warn(s"DataSourceService.delete: race-path P0001 for source ${sourceId.value} (SQLSTATE ${ex.getSQLState}), mapping to conflict")
        Left(DataSourceDeleteError.conflict(referenceConflict(source, SourceReferences(Vector.empty, 1, Vector.empty, 0))))
    }.flatMap {
      // HEL-1497: chained OUTSIDE the zero-root `.recover` above so a cleanup problem can never be mapped to that
      // conflict; `removeUnadoptedConnector` cannot fail, and the outcome is the source delete's, unchanged.
      case right @ Right(_) => removeUnadoptedConnector(source, user).map(_ => right)
      case left             => Future.successful(left)
    }
  }

  /** HEL-1434: the stored object of a deleted csv/text/pdf/image source; never fails (best effort, the queue is the backstop). */
  private def deleteBackingObject(source: DataSource): Future[Unit] = {
    val path = source match {
      case c: CsvSource   => Some(c.config.path)
      case t: TextSource  => Some(t.config.path)
      case p: PdfSource   => Some(p.config.path)
      case i: ImageSource => Some(i.config.path)
      case _              => None
    }
    path.fold(Future.unit)(p => deleteStoredObject(p, "DataSourceService.delete").map(_ => ()))
  }

  /** HEL-1497 (Q1-Q3): after the SOURCE is gone (the dependents guard would refuse while it still references the
   *  Connector), removes the `rest_api` source's auto-created Connector if it is still unadopted and unreferenced.
   *  Awaited so the response follows the cleanup; never fails; skipped when no `ConnectorRepository` is wired. */
  private def removeUnadoptedConnector(source: DataSource, user: AuthenticatedUser): Future[Unit] =
    source match {
      case rest: RestSource if connectorCleanup != null =>
        Try(UUID.fromString(rest.config.connectorId)).toOption match {
          case Some(_) =>
            connectorCleanup
              .deleteIfUnadoptedImplicit(ConnectorId(rest.config.connectorId), user, s"DataSourceService.delete(source ${source.id.value})")
              .map(_ => ())
          case None =>
            log.warn(s"DataSourceService.delete: source ${source.id.value} has a non-UUID connector id, skipping connector cleanup")
            Future.unit
        }
      case _ => Future.unit
    }

  /** Task 3.2's defensive mapping: matches on SQLSTATE `P0001` (`raise_exception`) PLUS the
   *  `hel913_prevent_zero_root_pipelines` message signature, never on message text alone --
   *  a bare `P0001` could be raised by an unrelated future trigger, and matching only that would
   *  silently swallow it as this specific conflict. */
  private def isZeroRootViolation(ex: PSQLException): Boolean =
    Option(ex.getSQLState).contains("P0001") &&
      Option(ex.getMessage).exists(_.contains("HEL-913")) &&
      Option(ex.getMessage).exists(_.contains("zero roots"))

  /** HEL-987 evaluation-1.md CR1 / HEL-989 / HEL-1252: `resourceKind`/`resourceId`/`resourceName` identify the
   *  SOURCE being deleted (matching the teardown precedent), never a pipeline or panel. `reason` names each
   *  VISIBLE referencing pipeline and form panel by name and id; resources the caller cannot see are mentioned
   *  only as unnamed counts of RESOURCES (not reference edges) -- no hidden id or name can reach the body,
   *  because `SourceReferences` carries none. The race-path mapping (no lookup result in hand) passes one
   *  hidden pipeline, so its reason stays accurate and non-leaky. */
  private def referenceConflict(source: DataSource, refs: SourceReferences): DataSourceDeleteConflict = {
    // Remediation is tailored to the kinds present (hidden counts included), and the reason is a proper sentence.
    val fixes = Vector(
      if (refs.pipelines.nonEmpty || refs.hiddenPipelineCount > 0) Some("detach it in the pipeline editor") else None,
      if (refs.panels.nonEmpty || refs.hiddenPanelCount > 0) Some("unbind it from the form panel or delete the panel") else None
    ).flatten
    val reason =
      s"This source is still referenced by ${refs.describe}. Remove each reference first (${fixes.mkString(", or ")})."
    DataSourceDeleteConflict(
      resourceKind = "data_source", resourceId = source.id.value, resourceName = source.name,
      reason = reason,
      pipelines = refs.pipelines.map(p => DataSourceDeleteConflictPipeline(p.id, p.name, p.references)),
      panels = refs.panels.map(p => DataSourceDeleteConflictPanel(p.id, p.title, p.dashboardId, p.dashboardName)),
      hiddenPipelineCount = refs.hiddenPipelineCount,
      hiddenPanelCount = refs.hiddenPanelCount
    )
  }

  /** Unified refresh entry point. The route provides:
   *  - `None` for CSV — service re-reads the stored file.
   *  - `Some(payload)` for Static — service rewrites the stored config.
   *
   *  Mismatches (CSV with a payload, Static without one, other types) all map
   *  back to the same `400 BadRequest` shape that the pre-CS2b routes emitted. */
  def refresh(
      sourceId: DataSourceId,
      staticPayload: Option[StaticDataPayload],
      user: AuthenticatedUser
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
      case Some(c: CsvSource) =>
        refreshCsv(c, user)
      case Some(t: TextSource) =>
        refreshText(t, user)
      case Some(p: PdfSource) =>
        refreshPdf(p, user)
      case Some(i: ImageSource) =>
        refreshImage(i, user)
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("refresh is only supported for csv, static, text, pdf, and image sources")))
    }.map {
      case r @ Right(ds) =>
        audit("data_source.refresh", Some(ds.id.value), user)
        r
      case l => l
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
    if (invalidColumns.nonEmpty) {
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

  /** HEL-1121 design.md D6: precedence -- (1) a malformed `cursor`/`limit` query parameter is
   *  `400`, before any DB call; (2) the ACL-scoped source lookup (`findByIdOwned`, same as every
   *  other row route) is `404`; (3) the `dataset`-kind check is `400`; (4) success. `limit` is
   *  clamped to `Page.MaxLimit` (never rejected above the ceiling) and defaults to
   *  `Page.Default.limit` when absent (D3); a non-numeric, negative, or exactly-zero `limit` is
   *  rejected outright (D3: a `limit` of `0` would return zero rows per page while still
   *  reporting `nextCursor`/`total`, an infinite-loop trap). `cursor`, if present, must be a
   *  non-negative integer -- `0` is a valid `seq` value, not a sentinel for "unset" (D2 CR1). */
  def listRows(
      id:        DataSourceId,
      cursorRaw: Option[String],
      limitRaw:  Option[String],
      user:      AuthenticatedUser
  ): Future[Either[ServiceError, RowListResult]] =
    parseCursor(cursorRaw) match {
      case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(cursor) =>
        parseLimit(limitRaw) match {
          case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
          case Right(limit) =>
            dataSourceRepo.findByIdOwned(id, user).flatMap {
              case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
              case Some(_: DatasetSource) =>
                dataSourceRepo.listRows(id, cursor, limit, user).map {
                  case None       => Left(ServiceError.NotFound("Data source not found"))
                  case Some(page) => Right(RowListResult.fromRepositoryPage(page))
                }
              case Some(_) => Future.successful(Left(ServiceError.BadRequest("row listing is only supported for dataset sources")))
            }
        }
    }

  /** HEL-1122 design.md Decision 1: 404 via `findByIdOwned` (not found/not owned, same ACL
   *  convention as every other row route), 400 naming the actual kind for a non-`dataset`-kind
   *  source, 200 with the declared field list otherwise. */
  def getDatasetSchema(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, DatasetSchemaResponse]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(_: DatasetSource) =>
        dataSourceRepo.getDeclaredSchema(id, user).map {
          case None             => Left(ServiceError.NotFound("Data source not found"))
          case Some(declaration) => Right(DatasetSchemaResponse(declaration.map(DatasetFieldResponse.fromDomain)))
        }
      case Some(ds) => Future.successful(Left(ServiceError.BadRequest(s"declared schema is only available for dataset sources (this source is '${ds.kind}')")))
    }

  /** HEL-1095 design.md D2/D3/D4, `dataset-field-aggregate` spec.md: `GET
   *  /api/data-sources/:id/rows/aggregate`. Same ACL/error-ordering convention as
   *  `getDatasetSchema` above -- `findByIdOwned` 404, `400` for a non-`dataset`-kind source --
   *  plus two aggregate-specific `400`s: `op` unsupported (checked first -- no DB call needed to
   *  reject it) and `field` either undeclared or declared non-numeric (checked against the SAME
   *  declaration read `getDatasetSchema` uses, via `getDeclaredSchema`, so the two routes can
   *  never disagree about what's declared). The field's resolved POSITIONAL INDEX -- not its name
   *  -- is what `DataSourceRepository.aggregateField` actually needs (design.md Risks: the
   *  positional `dataset_rows.data` array). */
  def getFieldAggregate(
      id:    DataSourceId,
      field: String,
      op:    String,
      user:  AuthenticatedUser
  ): Future[Either[ServiceError, FieldAggregateResponse]] =
    if (op != "sum")
      Future.successful(Left(ServiceError.BadRequest(s"unsupported aggregate operation: '$op'")))
    else
      dataSourceRepo.findByIdOwned(id, user).flatMap {
        case None                   => Future.successful(Left(ServiceError.NotFound("Data source not found")))
        case Some(_: DatasetSource) =>
          dataSourceRepo.getDeclaredSchema(id, user).flatMap {
            case None => Future.successful(Left(ServiceError.NotFound("Data source not found")))
            case Some(declaration) =>
              declaration.indexWhere(_.name == field) match {
                case -1 =>
                  Future.successful(Left(ServiceError.BadRequest(s"field '$field' is not declared on this dataset")))
                case idx if declaration(idx).fieldType != DataFieldType.IntegerType && declaration(idx).fieldType != DataFieldType.FloatType =>
                  Future.successful(Left(ServiceError.BadRequest(s"field '$field' is not numeric and cannot be aggregated")))
                case idx =>
                  dataSourceRepo.aggregateField(id, idx, user).map(value => Right(FieldAggregateResponse(field, op, value)))
              }
          }
        case Some(ds) => Future.successful(Left(ServiceError.BadRequest(s"aggregation is only supported for dataset sources (this source is '${ds.kind}')")))
      }

  /** HEL-1124 design.md Decision 1/6: ACL via `findByIdOwned` (HEL-1002 404 shape, same as every
   *  sibling route), `400` for a non-`dataset`-kind source, delegates the actual
   *  migration/classification to `DataSourceRepository.updateDatasetSchema`, and maps its result
   *  to `200`/`400`(structural)/`409`(data-integrity). */
  def updateDatasetSchema(
      id:   DataSourceId,
      req:  UpdateDatasetSchemaRequest,
      user: AuthenticatedUser
  ): Future[Either[DataSourceSchemaUpdateError, DatasetSchemaUpdateResponse]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case None => Future.successful(Left(DataSourceSchemaUpdateError.plain(ServiceError.NotFound("Data source not found"))))
      case Some(_: DatasetSource) =>
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        dataSourceRepo.updateDatasetSchema(id, req.fields, req.confirmDrop, now, user).map {
          case None => Left(DataSourceSchemaUpdateError.plain(ServiceError.NotFound("Data source not found")))
          case Some(Left(DatasetSchemaMigration.SchemaUpdateRejection.Structural(messages))) =>
            Left(DataSourceSchemaUpdateError.plain(ServiceError.BadRequest(messages.mkString("; "))))
          case Some(Left(DatasetSchemaMigration.SchemaUpdateRejection.DataIntegrity(rejectedFields))) =>
            val body = SchemaUpdateConflictResponse(
              rejectedFields = rejectedFields.map(r => SchemaFieldRejection(r.name, r.reason)),
              message        = rejectedFields.map(r => s"${r.name}: ${r.reason}").mkString("; ")
            )
            Left(DataSourceSchemaUpdateError.conflict(body))
          case Some(Right(migration)) =>
            audit("data_source.schema.update", Some(id.value), user)
            Right(DatasetSchemaUpdateResponse(migration.newDeclaration.map(DatasetFieldResponse.fromDomain), migration.rowsMigrated))
        }
      case Some(_) =>
        Future.successful(Left(DataSourceSchemaUpdateError.plain(ServiceError.BadRequest("declared schema updates are only supported for dataset sources"))))
    }

  private def parseCursor(raw: Option[String]): Either[String, Option[Long]] = raw match {
    case None => Right(None)
    case Some(s) =>
      Try(s.toLong).toOption match {
        case Some(v) if v >= 0 => Right(Some(v))
        case _                 => Left(s"cursor must be a non-negative integer: '$s'")
      }
  }

  private def parseLimit(raw: Option[String]): Either[String, Int] = raw match {
    case None => Right(Page.Default.limit)
    case Some(s) =>
      Try(s.toInt).toOption match {
        case Some(v) if v > 0 => Right(math.min(v, Page.MaxLimit))
        case _                => Left(s"limit must be a positive integer: '$s'")
      }
  }

  /** Parses a request-supplied `updatedAt` value with the same `Instant.parse` convention every
   *  row-write response's `updatedAt` field round-trips through (design.md D4) -- `None` on any
   *  parse failure, mapped by callers to `400` before any DB call (D6 step 1). */
  private def parseInstant(raw: String): Option[Instant] =
    Try(Instant.parse(raw)).toOption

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
          case Right(bytes) if CsvLimits.violation(bytes).isDefined =>
            Future.successful(Left(ServiceError.PayloadTooLarge(CsvLimits.message)))
          case Right(bytes) =>
            fileSystem.write(source.config.path, bytes).flatMap(_ => finishCsvRefresh(source, bytes, user))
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


  def preview(sourceId: DataSourceId, limit: Int, user: AuthenticatedUser): Future[Either[ServiceError, CsvPreviewResponse]] = {
    val clampedLimit = math.max(1, math.min(500, limit))
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(s: DatasetSource) =>
        previewStatic(s).map(Right(_))
      case Some(c: CsvSource) =>
        previewCsv(c, clampedLimit)
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("preview is only supported for csv and static sources")))
    }
  }

  // HEL-1074: swapped off `readRawConfig`/`config` onto `dataset_rows` (Decision 9) -- `config`
  // is cleared to `{}` for every migrated `dataset`-kind source.
  private def previewStatic(source: DatasetSource): Future[CsvPreviewResponse] =
    dataSourceRepo.readDatasetRows(source.id).map {
      case None => CsvPreviewResponse(Vector.empty, Vector.empty)
      case Some(obj) =>
        val headers = obj.fields.get("columns")
          .map(_.convertTo[Vector[StaticColumnPayload]].map(_.name))
          .getOrElse(Vector.empty)
        val rows = obj.fields.get("rows")
          .map(_.convertTo[Vector[Vector[JsValue]]].map(_.map {
            case JsString(s)  => s
            case JsNumber(n)  => n.toString
            case JsBoolean(b) => b.toString
            case JsNull       => ""
            case other        => other.compactPrint
          }))
          .getOrElse(Vector.empty)
        CsvPreviewResponse(headers, rows)
    }

  private def previewCsv(source: CsvSource, limit: Int): Future[Either[ServiceError, CsvPreviewResponse]] =
    if (source.config.path.isEmpty)
      Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
    else
      fileSystem.read(source.config.path).map { bytes =>
        CsvLimits.violation(bytes) match {
          case Some(msg) => Left(ServiceError.PayloadTooLarge(msg)): Either[ServiceError, CsvPreviewResponse]
          case None =>
            val (headers, rows) = SchemaInferenceEngine.parseCsvRowsBytes(bytes, maxRows = limit)
            Right(CsvPreviewResponse(headers, rows))
        }
      }.recover {
        case _: java.nio.file.NoSuchFileException =>
          Left(ServiceError.NotFound("Data file not found; the source may need to be re-uploaded"))
        case _ =>
          Left(ServiceError.InternalError("Failed to read data file"))
      }


  /** Schema inference from a raw CSV byte array. The route layer is
   *  responsible for unmarshalling the multipart form. */
  def infer(bytes: Array[Byte]): Either[ServiceError, InferredSchemaResponse] =
    CsvLimits.violation(bytes) match {
      case Some(msg) => Left(ServiceError.PayloadTooLarge(msg))
      case None      => inferWithinLimits(bytes)
    }

  private def inferWithinLimits(bytes: Array[Byte]): Either[ServiceError, InferredSchemaResponse] =
    if (!DataSourceCsvSupport.isValidUtf8(bytes))
      Left(ServiceError.BadRequest("File must be UTF-8 encoded"))
    else {
      val schema = SchemaInferenceEngine.fromCsvBytes(bytes)
      val fields = schema.fields.map(f =>
        InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)
      ).toVector
      Right(InferredSchemaResponse(fields))
    }
}

object DataSourceService {
  /** HEL-1175: the fixed `409` text for a submit key already used by another submitter or panel; names no row, seq or user. */
  val SubmitKeyConflictMessage: String = "This submission key was already used for a different submission."

  /** HEL-1175: true only for a unique violation (SQLSTATE 23505) of the submit-key index; any other failure, including
   *  another unique constraint such as the per-dataset `seq`, is not a key conflict. */
  def isSubmitKeyConflict(t: Throwable): Boolean = t match {
    case e: PSQLException =>
      e.getSQLState == "23505" && Option(e.getServerErrorMessage).flatMap(m => Option(m.getConstraint)).contains("ux_dataset_rows_submit_key")
    case _ => false
  }

  /** HEL-1784 (design.md D2): the principal whose database context a form submit's source read and append run in. Used
   *  for the DB session only; `writer`'s source is kept so nothing downstream sees an unexpected audit source, and no
   *  token id is carried because this principal never authenticates anything. */
  def ownerContext(sourceOwner: UserId, writer: AuthenticatedUser): AuthenticatedUser =
    AuthenticatedUser(sourceOwner, source = writer.source, tokenId = None)

  /** HEL-1722: the request-only check of [[DataSourceService.update]] (a blank `name` is refused), as a pure function `update` calls
   *  FIRST, before its ownership lookup, and the patch-set resolver calls the same way, so a blank-name update of a source the caller
   *  does not own is the same 400 on both sides and nothing about the source is read. */
  def validateUpdate(req: UpdateDataSourceRequest): Either[ServiceError, Unit] =
    req.name match {
      case Some(n) if n.trim.isEmpty => Left(ServiceError.BadRequest("name must not be empty"))
      case _                         => Right(())
    }

  /** HEL-1638: the outcome of [[validateStatic]] -- everything `createStatic` writes, computed without touching the DB. */
  final case class StaticChecked(tag: Option[String], declaredColumns: Vector[DatasetFieldDeclaration], validatedRows: Vector[Vector[JsValue]], fields: Vector[SchemaField])

  /** HEL-1638: every pre-insert check of `createStatic` (name, row cap, tag, column types, defaults, row validation) as a
   *  pure function that `createStatic` itself calls, so the propose-time dry run cannot drift from it. `fields` is the
   *  registered schema, typed from the stored rows (`PipelineRowJson.staticColumnRuntimeType`, HEL-893 D2), not from the
   *  declared `columns[].type`. */
  def validateStatic(req: StaticDataSourceRequest, maxRows: Int): Either[ServiceError, StaticChecked] =
    if (req.name.trim.isEmpty) Left(ServiceError.BadRequest("name is required"))
    else if (req.rows.size > maxRows) Left(ServiceError.BadRequest(s"Payload exceeds the maximum of $maxRows rows"))
    else RequestValidation.validateTag(req.tag).left.map(ServiceError.BadRequest(_)).flatMap { tag =>
      // HEL-906 cycle 5: every column's `type` must resolve to a canonical DataFieldType; every bad column is named at once.
      val invalidColumns = req.columns.flatMap { col =>
        DataFieldType.validateAndCanonicalize(col.`type`) match {
          case Left(_)  => Some(col.name -> col.`type`)
          case Right(_) => None
        }
      }
      if (invalidColumns.nonEmpty) {
        val detail = invalidColumns.map { case (name, badType) => s"'$name': '$badType'" }.mkString(", ")
        Left(ServiceError.BadRequest(s"Invalid column type(s): $detail. Valid types: ${DataFieldType.CanonicalWireValues.mkString(", ")}"))
      } else {
        // HEL-1076 design.md Decision 1/6: the richer declaration (name/type/required/default); a default must satisfy its type.
        val declaredColumns = req.columns.map { c =>
          val fieldType = DataFieldType.fromString(DataFieldType.validateAndCanonicalize(c.`type`).getOrElse(c.`type`)).getOrElse(DataFieldType.StringType)
          DatasetFieldDeclaration(c.name, fieldType, c.required.getOrElse(false), c.default)
        }.toVector
        val defaultErrors = declaredColumns.flatMap(f => DatasetRowValidator.validateDefault(f).left.toOption)
        if (defaultErrors.nonEmpty) Left(ServiceError.BadRequest(defaultErrors.map(DatasetRowValidator.renderDefaultError).mkString("; ")))
        else DatasetRowValidator.validate(declaredColumns, req.rows) match {
          case Left(errors) => Left(ServiceError.BadRequest(errors.mkString("; ")))
          case Right(validatedRows) =>
            val fields = req.columns.zipWithIndex.map { case (col, i) =>
              val cells = validatedRows.map(_.lift(i).getOrElse(JsNull))
              SchemaField(col.name, PipelineRowJson.staticColumnRuntimeType(col.`type`, cells))
            }.toVector
            Right(StaticChecked(tag, declaredColumns, validatedRows, fields))
        }
      }
    }

  /** HEL-1100 design.md D6: the dataset row-count cap, promoted from a private val here to a
   *  public companion constant so `PipelineRunService`/`DataSourceRepository.applyWriteBacks`
   *  can share the SAME value rather than duplicating the literal `500`. Unchanged in value. */
  val DatasetMaxRows: Int = 500

  /** Parse a Vector[FieldOverridePayload] from raw JSON bytes (sent in the
   *  CSV upload multipart). Returns an empty vector on parse failure to
   *  match the pre-CS2b behaviour. */
  def parseFieldOverrides(jsonBytes: String): Vector[FieldOverridePayload] =
    Try(jsonBytes.parseJson.convertTo[Vector[FieldOverridePayload]]).toOption.getOrElse(Vector.empty)
}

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
    RowMutationResult(source, row.id, row.seq, row.updatedAt, row.data.parseJson.asInstanceOf[JsArray].elements, deniedPipelines)
}

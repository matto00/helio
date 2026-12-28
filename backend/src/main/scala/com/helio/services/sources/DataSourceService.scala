package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.domain.engine.{DatasetRowValidator, PipelineRowJson, RequestNameLimits, SchemaField}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.stream.Materializer
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.sources.{FieldOverridePayload, StaticDataSourceRequest, UpdateDataSourceRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, SchemaScope}
import com.helio.domain.connectors.SchemaUnit
import com.helio.infrastructure.persistence.sources.DataSourceReferenceRepository.SourceReferences
import com.helio.infrastructure.storage.FileSystem
import com.helio.services.pipelines.{AutoRunTriggerService, EvaluatedPipeline}
import SourceConfigParsing._
import spray.json._

import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.time.Instant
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
    private[sources] val dataSourceRepo: DataSourceRepository,
    private[sources] val fileSystem:     FileSystem,
    private[sources] val resolveHost:    String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    private[sources] val isBlocked:      (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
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
)(implicit private[sources] val ec: ExecutionContext, @annotation.unused mat: Materializer, private[sources] val system: ActorSystem[_])
    extends DataSourceCsvTextCreateOps
    with DataSourceBinaryCreateOps
    with DataSourceDeleteOps
    with DataSourceRefreshOps
    with DataSourceRowWriteOps
    with DataSourceRowReadOps
    with DataSourcePreviewOps {

  private[sources] val log = LoggerFactory.getLogger(getClass)

  private[sources] val staticMaxRows = DataSourceService.DatasetMaxRows

  private[sources] val connectorCleanup: ImplicitConnectorCleanup =
    if (connectorRepo == null) null else new ImplicitConnectorCleanup(dataSourceRepo, connectorRepo)

  private[sources] def audit(action: String, resourceId: Option[String], user: AuthenticatedUser, metadata: JsValue = JsObject.empty): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", resourceId, metadata)

  /** HEL-1494: runs a create chain that starts with a file write (write, row insert, schema upsert, audit) and, when it
   *  FAILS, removes what this request created before re-raising the original failure unchanged: first the row (by the
   *  fresh `sourceId`, owner-scoped; `false` when the insert never happened), then, only if the row step did not fail,
   *  the stored object at the fresh `filePath`. A row left with its file intact is consistent; a row left pointing at a
   *  deleted file would be a broken source. Only failed Futures are compensated (a `Left` passes through). A cleanup
   *  failure is logged (ids, path, exception class) and never replaces the original error. */
  private[sources] def compensatingFileCreate[A](sourceId: DataSourceId, filePath: String, user: AuthenticatedUser, context: String)(body: => Future[A]): Future[A] =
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
  private[sources] def deleteStoredObject(path: String, context: String): Future[Boolean] =
    StoredObjectCleanup.delete(fileSystem, path, context)

  /** HEL-1093 (design.md Decision 2): fire-and-forget from `deleteRow`'s successful-write branch
   *  ONLY, alongside `audit(...)` -- unchanged by HEL-1096 (owner ruling, design.md Non-Goals:
   *  `DELETE`'s `204`/no-body contract must not change). Wrapped in `.recover` that logs and
   *  swallows any exception -- a debounce-scheduling failure must never fail the write itself,
   *  exactly like `audit`'s own optional/no-op convention. */
  private[sources] def triggerAutoRunFireAndForget(dataSourceId: DataSourceId, user: AuthenticatedUser): Unit =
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
  private[sources] def triggerAutoRunAwaited(dataSourceId: DataSourceId, user: AuthenticatedUser): Future[Vector[EvaluatedPipeline.Denied]] =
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
  private[sources] def textMaxBytes: Long  = ContentSourceSupport.textMaxBytes
  private[sources] def pdfMaxBytes: Long   = ContentSourceSupport.pdfMaxBytes
  private[sources] def imageMaxBytes: Long = ContentSourceSupport.imageMaxBytes


  /** `tag`, when given, exact-matches (HEL-366 tasks.md 2.5) — `None` is the
   *  pre-existing unfiltered behavior. */
  def findAll(user: AuthenticatedUser, page: Page, tag: Option[String] = None): Future[PagedResult[DataSource]] =
    dataSourceRepo.findAll(user.id, page, tag)

  /** [[findAll]] with each source's column list, for the sources list route (HEL-2239: [[findAll]] itself reads none). See [[SourceListReads]]. */
  def listWithColumns(user: AuthenticatedUser, page: Page, tag: Option[String], unit: SchemaUnit): Future[Either[ServiceError, SourceListing]] =
    listReads.page(user, page, tag, unit)

  /** [[update]] answering with the source and its column list, as [[listWithColumns]] would. What the answer needs from the pool is claimed BEFORE the name
   *  is saved, so a refusal saves nothing. */
  def renameWithColumns(sourceId: DataSourceId, req: UpdateDataSourceRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, SourceListing]] =
    DataSourceService.validateUpdate(req) match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        listReads.claimOne(user, sourceId, unit).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(claimed) =>
            update(sourceId, req, user).flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(_)  => listReads.one(user, sourceId, unit, claimed)
            }
        }
    }

  private lazy val listReads = new SourceListReads(dataSourceRepo)

  private[sources] lazy val storedLists = new StoredSchemaLists(dataSourceRepo)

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
              case b: BigQuerySource => b.copy(name = newName, updatedAt = now)
              case g: GcsSource    => g.copy(name = newName, updatedAt = now)
              case x: S3Source     => x.copy(name = newName, updatedAt = now)
              case w: WebhookSource => w.copy(name = newName, updatedAt = now)
              case tw: TwitchSource => tw.copy(name = newName, updatedAt = now)
              case f: SnowflakeSource => f.copy(name = newName, updatedAt = now)
              case s: DatasetSource => s.copy(name = newName, updatedAt = now)
              case t: TextSource   => t.copy(name = newName, updatedAt = now)
              case p: PdfSource    => p.copy(name = newName, updatedAt = now)
              case i: ImageSource  => i.copy(name = newName, updatedAt = now)
            }
            // HEL-2239: no column list; each consumer that puts one on the wire says where it comes from.
            dataSourceRepo.update(updated, user).map {
              case None     => Left(ServiceError.NotFound("Data source not found"))
              case Some(ds) =>
                audit("data_source.update", Some(ds.id.value), user)
                Right(ds)
            }
        }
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
    else if (RequestNameLimits.problem(req.columns.map(_.name)).isDefined) Left(ServiceError.BadRequest(RequestNameLimits.Message)) // HEL-2221
    // HEL-2270: the names first, before any message that quotes one.
    else DatasetRowValidator.unstorableName(req.columns.map(_.name)).toLeft(()).flatMap(_ => RequestValidation.validateTag(req.tag))
      .left.map(ServiceError.BadRequest(_)).flatMap { tag =>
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

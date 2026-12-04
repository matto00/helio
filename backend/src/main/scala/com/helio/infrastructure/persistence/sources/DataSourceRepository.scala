package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.dashboards.{DashboardAccess, DashboardWriteAccessRevoked, DashboardWriteGuard, DashboardWriteSite}
import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.api.protocols.sources.{DataSourceConfigCodec, DatasetFieldDeclarationPayload}
import com.helio.domain.connectors.PagingEarlyStop
import com.helio.domain.engine.{DatasetRowValidator, DatasetSchemaMigration, PipelineRowJson, SchemaField, SchemaInferenceEngine}
import com.helio.domain.engine.DatasetSchemaMigration.{FieldEditSpec, MigrationResult, SchemaUpdateRejection}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import com.helio.domain.steps.{UpsertMode, UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.pipelines.{LockSite, PipelineDefinitionLocks, PipelineStepRepository}
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.collection.mutable

class DataSourceRepository(
    ctx: DbContext,
    locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced,
    dashboardWriteGuard: DashboardWriteGuard = DashboardWriteGuard.Enforced
)(implicit ec: ExecutionContext) {

  import DataSourceRepository._

  private val log = LoggerFactory.getLogger(getClass)

  private val table = TableQuery[DataSourceTable]

  private val referenceRepo = new DataSourceReferenceRepository(ctx)

  // HEL-822 design.md Decision 6 revised (CR5): once-per-process `warn` logging for a
  // sentinel-decoded row, keyed by source id, to avoid log-spamming every list call.
  private val warnedRowIds = ConcurrentHashMap.newKeySet[String]()

  private def warnOnce(sourceId: String, reason: String): Unit =
    if (warnedRowIds.add(sourceId))
      log.warn("rest_api data source {} decoded to a sentinel config ({}): row still listed, fetch will fail fast", sourceId, reason)

  /** Project a DB row into the typed ADT. Dispatch happens on the
   *  `source_type` column. Unknown kinds raise a loud
   *  `IllegalStateException` so a corrupt row doesn't silently fall through to
   *  `DatasetSource`. Legacy CSV configs that used
   *  `filePath` are mapped to the new `path` field at read time, preserving
   *  HEL-237's regression fix. */
  private def rowToDomain(row: DataSourceRow): DataSource = {
    val id         = DataSourceId(row.id)
    val ownerId    = UserId(row.ownerId.toString)
    row.sourceType match {
      case DataSourceKind.Csv =>
        val cfg = DataSourceConfigCodec.decodeCsv(row.config)
        CsvSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
      case DataSourceKind.RestApi =>
        val cfg = DataSourceConfigCodec.decodeRest(row.config) match {
          case Right(c) => c
          case Left(reason) =>
            // HEL-822 design.md Decision 6 revised (CR5): neither drop the row (it would
            // vanish from GET /api/sources) nor throw (one bad row fails the whole list
            // call). Sentinel `connectorId` fails fast at the Connector-resolution step on
            // any subsequent fetch/preview/refresh attempt (task 2.3), never silently
            // succeeding against nothing.
            val sentinel = if (reason == "legacy-unmigrated") "__unmigrated__" else "__malformed__"
            warnOnce(id.value, reason)
            RestApiConfig(connectorId = sentinel)
        }
        // HEL-1901: the construction line below is the one `RestSourceConstructionSiteSpec` names, so the stored warning is added by `copy` on the next line.
        RestSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
          .copy(pagingWarning = pagingWarningOf(row))
      case DataSourceKind.Sql =>
        val cfg = DataSourceConfigCodec.decodeSql(row.config)
        SqlSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
      case DataSourceKind.Static | DataSourceKind.Dataset =>
        // HEL-1074 migrated every stored `source_type` value from "static" to "dataset"; the
        // `DataSourceKind.Static` arm here is defensive only (no row is ever stored as "static"
        // post-migration/HEL-1073's rename) and is retained until that literal is fully retired.
        DatasetSource(id, row.name, ownerId, row.createdAt, row.updatedAt, row.tag, row.inferredSchema)
      case DataSourceKind.Text =>
        val cfg = DataSourceConfigCodec.decodeText(row.config)
        TextSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
      case DataSourceKind.Pdf =>
        val cfg = DataSourceConfigCodec.decodePdf(row.config)
        PdfSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
      case DataSourceKind.Image =>
        val cfg = DataSourceConfigCodec.decodeImage(row.config)
        ImageSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag, row.inferredSchema)
      case other =>
        throw new IllegalStateException(s"Unknown data source type in DB: '$other'")
    }
  }

  /** HEL-1901: the stored warning of a REST row; unreadable facts degrade to no warning, never to a failed list. */
  private def pagingWarningOf(row: DataSourceRow): Option[PagingWarning] =
    for {
      raw <- row.pagingWarning
      at  <- row.pagingObservedAt
      stop <- Try(PagingEarlyStop.fromFacts(raw.parseJson.asJsObject)).toOption
    } yield PagingWarning(stop, at)

  /** HEL-1901: sets or clears each REST source's paging warning from a run's conclusive observations, on the privileged
   *  pool (the run is already authorized; the writer may be an editor and the source is the owner's). A source's
   *  newest observation per id wins, and the row is only written when that observation is newer than the stored one
   *  (`paging_observed_at`), so a slow older read can neither resurrect a cleared warning nor clear a newer one. Does not
   *  touch `updated_at`. A source that is not a REST source (e.g. deleted) matches no row. */
  def applyPagingObservationsInternal(observations: Seq[PagingObservation]): Future[Unit] = {
    val newest = observations.groupBy(_.dataSourceId.value).values.map(_.maxBy(_.observedAt)).toVector
    if (newest.isEmpty) Future.unit
    else {
      val writes = newest.map { o =>
        val facts: Option[String] = o.stop.map(_.toFacts.compactPrint)
        val at = Timestamp.from(o.observedAt)
        sqlu"""UPDATE data_sources SET paging_warning = ${facts}::jsonb, paging_observed_at = $at
               WHERE id = ${o.dataSourceId.value} AND source_type = 'rest_api'
                 AND (paging_observed_at IS NULL OR paging_observed_at < $at)"""
      }
      ctx.withSystemContext(DBIO.sequence(writes)).map(_ => ())
    }
  }

  /** Flatten a typed ADT into a DB row. Each subtype emits its kind string and
   *  serialized config payload. DatasetSource stores `{}` to satisfy the
   *  `config` column NOT NULL constraint. */
  private def domainToRow(ds: DataSource): DataSourceRow = {
    val (kind, configJson) = ds match {
      case c: CsvSource    => (DataSourceKind.Csv,     DataSourceConfigCodec.encodeCsv(c.config))
      case r: RestSource   => (DataSourceKind.RestApi, DataSourceConfigCodec.encodeRest(r.config))
      case s: SqlSource    => (DataSourceKind.Sql,     DataSourceConfigCodec.encodeSql(s.config))
      // HEL-1074 design.md Decision 6: writes the canonical stored value "dataset" (not
      // "static") -- a new DatasetSource row would otherwise be rejected by the post-migration
      // `data_sources_source_type_check` constraint, which no longer accepts "static".
      case _: DatasetSource => (DataSourceKind.Dataset,  "{}")
      case t: TextSource   => (DataSourceKind.Text,    DataSourceConfigCodec.encodeText(t.config))
      case p: PdfSource    => (DataSourceKind.Pdf,     DataSourceConfigCodec.encodePdf(p.config))
      case i: ImageSource  => (DataSourceKind.Image,   DataSourceConfigCodec.encodeImage(i.config))
    }
    DataSourceRow(
      id             = ds.id.value,
      name           = ds.name,
      sourceType     = kind,
      config         = configJson,
      createdAt      = ds.createdAt,
      updatedAt      = ds.updatedAt,
      ownerId        = UUID.fromString(ds.ownerId.value),
      tag            = ds.tag,
      inferredSchema = ds.inferredSchema
    )
  }

  /** Owner-scoped, paginated list, optionally exact-matched on `tag` (HEL-366
   *  tasks.md 2.5). `tag = None` is the pre-existing unfiltered behavior. */
  def findAll(ownerId: UserId, page: Page, tag: Option[String] = None): Future[PagedResult[DataSource]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    val baseQuery = tag match {
      case Some(t) => table.filter(r => r.ownerId === ownerUuid && r.tag === t)
      case None    => table.filter(_.ownerId === ownerUuid)
    }
    val countAction = baseQuery.length.result
    // HEL-1022: the UI column is labeled "Updated", not "Created" -- sort on the field the
    // header actually names so an edited (not just newly-created) source sorts to the top.
    val sliceAction = baseQuery.sortBy(_.updatedAt.desc).drop(page.offset).take(page.limit).result
    ctx.withUserContext(ownerId.value)(
      for {
        total <- countAction
        rows  <- sliceAction
      } yield PagedResult(rows.map(rowToDomain).toVector, total, page.offset, page.limit)
    )
  }

  /** HEL-1258: ids of every data source the caller owns, no paging -- the id set the "Used by" reference
   *  summary is computed for. User context (RLS-honouring) PLUS the explicit `owner_id` predicate, the same
   *  scoping as [[findAll]], so it can never name a source the caller does not own. Projects only `id`. */
  def findOwnedIds(ownerId: UserId): Future[Set[String]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    ctx.withUserContext(ownerId.value)(table.filter(_.ownerId === ownerUuid).map(_.id).result).map(_.toSet)
  }

  /** Privileged unscoped read — no ACL check.
   *
   *  Permitted callers:
   *  - `ResourceTypeRegistry` resolver (resolves owner FOR the ACL check)
   *  - `PipelineRunService.submit` / `previewStep` (pipeline ACL is the gate)
   *  - `SparkJobSubmitter.applyStep` (JoinStep, background privileged path)
   *  - `InProcessPipelineEngine` step execution (ditto) */
  def findByIdInternal(id: DataSourceId): Future[Option[DataSource]] =
    ctx.withSystemContext(table.filter(_.id === id.value).result.headOption)
      .map(_.map(rowToDomain))

  /** HEL-1625: [[findByIdOwned]] for a set of ids in ONE statement -- the same user context and the same
   *  `owner_id` predicate, so a source the caller does not own is simply absent (indistinguishable from unknown).
   *  `data_sources.id` is `TEXT` and ids are compared as text, so any string is accepted (a malformed or
   *  differently-cased id simply matches nothing). Keyed by the id as stored. */
  def findByIdsOwned(ids: Set[DataSourceId], user: AuthenticatedUser): Future[Map[DataSourceId, DataSource]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val ownerUuid = UUID.fromString(user.id.value)
      val idStrings = ids.map(_.value)
      ctx.withUserContext(user.id.value)(
        table.filter(r => r.id.inSet(idStrings) && r.ownerId === ownerUuid).result
      ).map(_.map(rowToDomain).map(d => d.id -> d).toMap)
    }

  /** HEL-1625: [[findByIdInternal]] for a set of ids in ONE statement -- system context, no owner filter. Same
   *  permitted callers as [[findByIdInternal]] (access to the pipeline that names these ids is already established). */
  def findByIdsInternal(ids: Set[DataSourceId]): Future[Map[DataSourceId, DataSource]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val idStrings = ids.map(_.value)
      ctx.withSystemContext(table.filter(_.id.inSet(idStrings)).result)
        .map(_.map(rowToDomain).map(d => d.id -> d).toMap)
    }

  /** HEL-1206 design.md D2/D6 -- batched `id -> (name, canonical kind)` lookup for provenance: ONE
   *  query for any number of ids, projecting ONLY `id`/`name`/`source_type` so no `config`
   *  (credentials, connector ids, paths) is ever read on this path. An id that no longer exists is
   *  simply absent from the result. Privileged (system context): callers must already have
   *  cleared access to the Output whose chain named these ids. */
  def findNameKindsInternal(ids: Seq[String]): Future[Map[String, (String, String)]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else
      ctx.withSystemContext(
        table.filter(_.id.inSet(ids.toSet)).map(r => (r.id, r.name, r.sourceType)).result
      ).map(_.map { case (id, name, kind) => id -> (name -> DataSourceKind.canonicalize(kind)) }.toMap)

  /** HEL-265 CS2 seed: owner-scoped read. Introduced here so
    * `PipelineRepository.create` can verify the caller owns the source they
    * bind the new pipeline to. CS3 will broaden adoption across the
    * DataSourceService / SourceService surface and rename the unscoped
    * `findById` to `findByIdInternal`.
    *
    * Returns `None` for rows the caller does not own (existence and
    * authorization are indistinguishable at the API). */
  def findByIdOwned(id: DataSourceId, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      table.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption
    ).map(_.map(rowToDomain))
  }

  /** HEL-1503 (design.md D2): `findByIdOwned` as the given OWNER sees the source, without impersonating the owner's
    * session. System context; the explicit `owner_id` filter reproduces the owner's own view, so a source the owner
    * does not own reads as `None`. Used by the schema-drift baseline capture, which must store what the pipeline
    * owner's analyze compares against whoever submitted the run. */
  def findByIdOwnedByInternal(id: DataSourceId, ownerId: UserId): Future[Option[DataSource]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    // withSystemContext: the run is already authorized (admitted), and the owner_id filter below is the owner's view.
    ctx.withSystemContext(table.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption)
      .map(_.map(rowToDomain))
  }

  /** HEL-1092 design.md D7: grouped row count for a set of `dataset`-kind sources, for
   *  `PipelineCostEstimator`'s row estimate. One `count(*) ... GROUP BY data_source_id` over
   *  `dataset_rows` rather than N single-source queries. A source with zero rows (or not present
   *  in `ids`'s result) is simply absent from the returned map -- callers should treat a missing
   *  key as `0`, not `None`. Privileged (system context), same pool as `readDatasetRows` -- ACL is
   *  enforced earlier, by the caller resolving `ids` via `findByIdOwned` in the first place. */
  def countDatasetRows(ids: Seq[DataSourceId]): Future[Map[DataSourceId, Long]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val rowsTable = TableQuery[DatasetRowTable]
      val idValues  = ids.map(_.value).toSet
      val query = rowsTable
        .filter(r => r.dataSourceId.inSet(idValues))
        .groupBy(_.dataSourceId)
        .map { case (dsId, rows) => (dsId, rows.length) }
      ctx.withSystemContext(query.result).map(_.map { case (dsId, count) => DataSourceId(dsId) -> count.toLong }.toMap)
    }

  /** Insert a new data source row in user context.
   *
   *  The V35 RLS policy on `data_sources` evaluates `owner_id` against
   *  `app.current_user_id`, which `withUserContext` sets via SET LOCAL.
   *  The row's `owner_id` must equal `user.id` — callers are responsible for
   *  building the `DataSource` with the correct `ownerId` before calling this. */
  def insert(source: DataSource, user: AuthenticatedUser): Future[DataSource] =
    ctx.withUserContext(user.id.value)(insertRowAction(source)).map(_ => source)

  /** The `data_sources` row insert, with the domain-to-row conversion DEFERRED into the DBIO chain (HEL-1433 D1).
   *  `owner_id` is a non-optional UUID, so converting a malformed or empty owner throws; evaluated eagerly that would
   *  escape as a synchronous exception out of the caller (`withUserContext` takes its action by value). Deferring it
   *  keeps the pre-HEL-1433 failure mode: the caller gets a FAILED Future and no row is written. */
  private def insertRowAction(source: DataSource, inferredSchema: Option[Vector[SchemaField]] = None): DBIO[Int] =
    DBIO.successful(()).flatMap { _ =>
      val row = domainToRow(source)
      table += inferredSchema.fold(row)(schema => row.copy(inferredSchema = schema))
    }

  /** Update name + config + updatedAt in user context.
   *
   *  The `source_type` column is immutable (discriminator is part of identity);
   *  subtype changes go through a delete-then-insert flow. The V35 RLS USING
   *  clause on `data_sources` restricts this update to rows owned by the caller,
   *  adding a DB-layer backstop to the app-layer ACL enforced before this call. */
  def update(source: DataSource, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val configJson = source match {
      case c: CsvSource    => DataSourceConfigCodec.encodeCsv(c.config)
      case r: RestSource   => DataSourceConfigCodec.encodeRest(r.config)
      case s: SqlSource    => DataSourceConfigCodec.encodeSql(s.config)
      case _: DatasetSource => "{}"
      case t: TextSource   => DataSourceConfigCodec.encodeText(t.config)
      case p: PdfSource    => DataSourceConfigCodec.encodePdf(p.config)
      case i: ImageSource  => DataSourceConfigCodec.encodeImage(i.config)
    }
    val action = table
      .filter(_.id === source.id.value)
      .map(r => (r.name, r.config, r.updatedAt))
      .update((source.name, configJson, source.updatedAt))
      .andThen(table.filter(_.id === source.id.value).result.headOption)
      .map(_.map(rowToDomain))
    ctx.withUserContext(user.id.value)(action)
  }

  /** Read the raw stored `config` JSON for a DatasetSource (or any source).
   *
   *  Privileged: callers are background engine paths (pipeline ACL is the gate
   *  at submission) or system paths without a user context. Bypasses RLS via
   *  the privileged pool, which is correct for these callers. */
  def readRawConfig(id: DataSourceId): Future[Option[String]] =
    ctx.withSystemContext(table.filter(_.id === id.value).map(_.config).result.headOption)

  /** Delete a data source row in user context.
   *
   *  The V35 RLS USING clause restricts this DELETE to rows owned by the caller
   *  (`app.current_user_id` == `owner_id`), adding a DB-layer backstop.
   *  The app-layer ACL check (`findByIdOwned`) is still performed by callers
   *  before this method is invoked. */
  def delete(id: DataSourceId, user: AuthenticatedUser): Future[Boolean] = {
    val owned = table.filter(r => r.id === id.value && r.ownerId === UUID.fromString(user.id.value))
    // HEL-1498: the cascade through pipeline_roots reaches the Outputs (and their panels) bound to this source's
    // roots, so once the owner check finds the row, lock those panels in id order before the DELETE.
    // HEL-1629: the protocol order for a writer whose cascade reaches pipelines other users own. (0) the source row FOR UPDATE
    // first: a root add's FK key-share on it conflicts, so the set of pipelines rooted on it is frozen before it is read.
    // (1) the panels. (3) every pipeline rooted on the source, read and locked in one privileged statement because the
    // source's owner cannot see, under RLS, a pipeline another user owns.
    val action = owned.map(_.id).result.headOption.flatMap {
      case None      => DBIO.successful(0)
      case Some(sid) =>
        locks.choose(LockSite.SourceDeleteSourceRow, owned.map(_.id).forUpdate.result.map(_ => ()), DBIO.successful(())) andThen
          PanelRowLocks.lockForDeletion(dataSources = Seq(sid)) andThen
          locks.lockPipelinesRootedOn(LockSite.SourceDelete, Nil, Seq(sid)) andThen
          owned.delete
    }
    ctx.withUserContext(user.id.value)(action.transactionally).map(_ > 0)
  }

  /** HEL-1796: what a patch-set `dataSource` create wrote, as stored, read right after the create returns on the applier's
   *  own RLS context: the source's `created_at` (one value stamped on the source and on every row it created) and its
   *  declared `dataset_schema` text. `None` when the source is not visible. */
  def readCreatedDatasetStamp(id: DataSourceId, user: AuthenticatedUser): Future[Option[(Instant, Option[String])]] =
    ctx.withUserContext(user.id.value)(
      table.filter(_.id === id.value).map(r => (r.createdAt, r.datasetSchema)).result.headOption
    )

  /** HEL-1796: what has happened to a dataset source's rows and schema since `threshold`, for the patch-set undo's
   *  later-work guard. Counts only (never a row value or id), on the privileged pool so RLS cannot hide a row, like
   *  [[DataSourceReferenceRepository]]. `appended`: rows created after it; `edited`: rows created at or before it and
   *  updated after it. `None` when the source does not exist. Detection is by timestamps, never `seq` (append reuses
   *  `seq` after a delete; replace and schema migration renumber). A separate read from the row-write methods. */
  def datasetLaterWork(id: DataSourceId, threshold: Instant): Future[Option[DatasetLaterWork]] = {
    val rowsT = TableQuery[DatasetRowTable].filter(_.dataSourceId === id.value)
    val action = for {
      source   <- table.filter(_.id === id.value).map(r => (r.datasetSchema, r.updatedAt)).result.headOption
      appended <- rowsT.filter(_.createdAt > threshold).length.result
      edited   <- rowsT.filter(r => r.createdAt <= threshold && r.updatedAt > threshold).length.result
    } yield source.map { case (schema, updatedAt) => DatasetLaterWork(appended, edited, schema, updatedAt) }
    ctx.withSystemContext(action)
  }

  /** HEL-1252: every persisted reference to `id` (pipeline roots, join/lookup/union secondary inputs,
   *  upsert targets, form-panel bindings) as seen by `user`: visible referencing resources by identity, hidden
   *  ones as unnamed counts. Supersedes HEL-989's roots-only `rootReferences`; see
   *  [[DataSourceReferenceRepository]] for the privileged-read / explicit-visibility contract. */
  def findReferences(id: DataSourceId, user: AuthenticatedUser): Future[DataSourceReferenceRepository.SourceReferences] =
    referenceRepo.find(Set(id.value), user.id.value).map(_.getOrElse(id.value, DataSourceReferenceRepository.SourceReferences(Vector.empty, 0, Vector.empty, 0)))

  /** HEL-1258: [[findReferences]] for a set of ids in ONE finder call (3 queries for any N). */
  def findReferencesFor(ids: Set[String], user: AuthenticatedUser): Future[Map[String, DataSourceReferenceRepository.SourceReferences]] =
    referenceRepo.find(ids, user.id.value)

  /** HEL-822 design.md Decision 5 (revised, skeptic round 4 CR2): the `dependentCount` seam's
   *  real implementation — no `user` parameter, since by the time it runs inside
   *  `ConnectorRepository.delete`, ownership of the Connector has already been verified
   *  (`findByIdOwned`), and a `data_sources` row can only ever be created referencing a
   *  `connectorId` the creating user already owns — so any row whose
   *  `config->>'connectorId'` matches is guaranteed, by construction, to belong to the same
   *  owner. Runs under `ctx.withSystemContext` (the privileged pool) — safe here because it
   *  returns only a count, never row content. */
  def countRestSourcesReferencing(connectorId: ConnectorId): Future[Int] = {
    // JSONB-extract `config->>'connectorId'` — plain Slick (not slick-pg) has no typed JSONB
    // operator over this String-mapped column, so this is a targeted raw-SQL query rather than
    // a Slick query-DSL filter.
    val action = sql"""select count(*) from data_sources
                        where source_type = ${DataSourceKind.RestApi}
                          and config ->> 'connectorId' = ${connectorId.value}""".as[Int].head
    ctx.withSystemContext(action)
  }

  /** HEL-822 design.md Decision 7 (revised, round-3 CR6 — corrects the earlier design's
   *  reference to a non-existent `updateConfig`). Used ONLY by the startup migration
   *  (`RestSourceConnectorMigration`), never by any request-driven path — runs under
   *  `ctx.withSystemContext` (privileged pool, no request-scoped user available), an
   *  explicit, named RLS-context choice for a credential-bearing migration. */
  /** HEL-822: all `rest_api` rows, regardless of owner, raw config — feeds
   *  `RestSourceConnectorMigration`'s startup scan. Privileged (system context); the
   *  migration itself decides per-row whether/how to touch a row (owned,
   *  malformed, already-migrated). */
  def findAllRestApiRawInternal(): Future[Vector[(String, UUID, String, String)]] =
    ctx.withSystemContext(table.filter(_.sourceType === DataSourceKind.RestApi).result)
      .map(_.map(r => (r.id, r.ownerId, r.name, r.config)).toVector)

  def updateConfigInternal(id: DataSourceId, config: String): Future[Boolean] =
    ctx.withSystemContext(
      table.filter(_.id === id.value).map(r => (r.config, r.updatedAt)).update((config, Instant.now()))
    ).map(_ > 0)

  /** HEL-904 (design.md line 92): writes the source's own `inferred_schema` column,
   *  replacing both `DataSourceService.upsertSourceDataType` and `SourceService`'s
   *  second upsert — there is no longer a companion `DataType` row to keep in sync,
   *  the schema lives directly on the source. In user context (RLS-gated write). */
  def upsertInferredSchema(id: DataSourceId, schema: Vector[SchemaField], updatedAt: Instant, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val action = table
      .filter(_.id === id.value)
      .map(r => (r.inferredSchema, r.updatedAt))
      .update((schema, updatedAt))
      .andThen(table.filter(_.id === id.value).result.headOption)
      .map(_.map(rowToDomain))
    ctx.withUserContext(user.id.value)(action)
  }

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
        val declaration = schemaColOpt.map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]]).getOrElse(Vector.empty)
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
  ): DBIO[DataSourceId] = {
    val columnOrder: Vector[String] = {
      val seen = mutable.LinkedHashSet.empty[String]
      rows.foreach(r => r.keys.foreach(seen += _))
      seen.toVector
    }
    val jsObjects       = rows.map(r => JsObject(r.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })).toVector
    val inferredByName  = SchemaInferenceEngine.inferShallowFromJsObjects(jsObjects).map(f => f.name -> f.dataType).toMap
    val declaredColumns = columnOrder.map(n => DatasetFieldDeclaration(n, inferredByName.getOrElse(n, DataFieldType.StringType), required = false, default = None))
    val mappedRows      = rows.map(r => columnOrder.map(n => PipelineRowJson.anyToJsValue(r.getOrElse(n, null)))).toVector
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

  /** HEL-1077 design.md D1: `SELECT id FROM data_sources WHERE id = ? FOR UPDATE`, RLS-scoped
   *  under the caller's user context. Serializes every write to a given source (append, PUT
   *  replace, and refresh's replace) against every other concurrent write to the SAME source --
   *  the single shared choke point that closes the refresh-races-append and
   *  concurrent-appends-jointly-exceed-the-limit races (design.md Risks). Returns `DBIO[Unit]`
   *  (not the row) -- every caller re-reads whatever columns it actually needs immediately after,
   *  inside the same transaction, so the lock and the read are never accidentally decoupled. */
  private def lockSource(id: DataSourceId): DBIO[Unit] =
    sql"SELECT id FROM data_sources WHERE id = ${id.value} FOR UPDATE".as[String].map(_ => ())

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
    val allCells = existingRows.map(r => r.data.parseJson.asInstanceOf[JsArray].elements) ++ inserted.map(r => r.data.parseJson.asInstanceOf[JsArray].elements)
    val inferredSchema = declaration.zipWithIndex.map { case (field, i) =>
      val cells = allCells.map(_.lift(i).getOrElse(JsNull))
      SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
    }
    for {
      _      <- rowsTable ++= inserted
      _      <- table.filter(_.id === id.value).map(r => (r.inferredSchema, r.updatedAt)).update((inferredSchema, updatedAt))
      dsOpt  <- table.filter(_.id === id.value).result.headOption
    } yield (dsOpt.map(rowToDomain).get, inserted)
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
              } yield Some(Right((dsOpt.map(rowToDomain).get, newRows)))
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
      allCells       = remainingRows.map(r => r.data.parseJson.asInstanceOf[JsArray].elements)
      inferredSchema = declaration.zipWithIndex.map { case (field, i) =>
        val cells = allCells.map(_.lift(i).getOrElse(JsNull))
        SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
      }
      _     <- table.filter(_.id === sourceId.value).map(r => (r.inferredSchema, r.updatedAt)).update((inferredSchema, newUpdatedAt))
      dsOpt <- table.filter(_.id === sourceId.value).result.headOption
    } yield dsOpt.map(rowToDomain).get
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
        val dataRows = rows.flatMap(_._2).map(_.parseJson)
        JsObject("columns" -> columns, "rows" -> JsArray(dataRows.toVector))
      }
    }
  }

  /** HEL-1122 design.md Decision 1: read a `dataset`-kind source's declared column list
   *  (`dataset_schema`) under the caller's own RLS context -- same ACL story as every other row
   *  route (the service layer's `findByIdOwned` establishes ownership before this is ever
   *  called; this method itself just needs `withUserContext` so RLS still applies as a
   *  regression check, per `project_rls_testing_parity_gap`). Returns `None` only when no
   *  `data_sources` row with this id is visible under RLS for this user -- a `dataset`-kind
   *  source with an empty declaration still returns `Some(Vector.empty)`. */
  def getDeclaredSchema(id: DataSourceId, user: AuthenticatedUser): Future[Option[Vector[DatasetFieldDeclaration]]] = {
    val query = table.filter(_.id === id.value).map(_.datasetSchema).result.headOption
    ctx.withUserContext(user.id.value)(query).map { schemaColOpt =>
      schemaColOpt.map(_.map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]]).getOrElse(Vector.empty))
    }
  }

  /** HEL-1587 design D2 (b): [[getDeclaredSchema]] with an explicit `owner_id` predicate, for the public form-schema read. The
   *  public caller is anonymous, so the read runs in the FORM OWNER's context (`ownerId`) on the app pool; this predicate
   *  makes "the dataset belongs to the form's owner" hold under ANY database role, not only under RLS (which a BYPASSRLS
   *  test or admin role would skip). `None` for a missing dataset or one `ownerId` does not own. */
  def getDeclaredSchemaOwnedBy(id: DataSourceId, ownerId: UserId): Future[Option[Vector[DatasetFieldDeclaration]]] = {
    val query = table.filter(d => d.id === id.value && d.ownerId === UUID.fromString(ownerId.value)).map(_.datasetSchema).result.headOption
    ctx.withUserContext(ownerId.value)(query).map { schemaColOpt =>
      schemaColOpt.map(_.map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]]).getOrElse(Vector.empty))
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

  /** HEL-1124 design.md Decision 1/2/4: `PATCH /api/data-sources/:id/schema`'s write path.
   *  Reuses `lockSource` exactly like `appendRows`/`replaceRows` -- everything from the
   *  re-read of the CURRENT declaration/rows through the final write happens inside one locked
   *  transaction, closing the check-then-act race Decision 5 relies on. Returns `None` for a
   *  nonexistent source id (mirrors every other row-mutating method's not-found contract);
   *  `Left` for either a structural (`400`) or data-integrity (`409`) rejection; `Right` with
   *  the persisted declaration and `rowsMigrated` count. */
  def updateDatasetSchema(
      id:          DataSourceId,
      newFields:   Vector[DatasetFieldDeclarationPayload],
      confirmDrop: Boolean,
      updatedAt:   Instant,
      user:        AuthenticatedUser
  ): Future[Option[Either[SchemaUpdateRejection, MigrationResult]]] = {
    val rowsTable = TableQuery[DatasetRowTable]
    val action = for {
      _            <- lockSource(id)
      schemaColOpt <- table.filter(_.id === id.value).map(_.datasetSchema).result.headOption
      result <- schemaColOpt match {
        case None => DBIO.successful(None)
        case Some(schemaCol) =>
          val oldDeclaration = schemaCol
            .map(_.parseJson.convertTo[Vector[DatasetFieldDeclaration]])
            .getOrElse(Vector.empty)
          resolveEditSpecs(newFields) match {
            case Left(structuralErrors) =>
              DBIO.successful(Some(Left(SchemaUpdateRejection.Structural(structuralErrors))))
            case Right(edits) =>
              rowsTable.filter(_.dataSourceId === id.value).sortBy(_.seq).result.flatMap { existingRowRows =>
                val existingRows = existingRowRows.map(r => r.data.parseJson.asInstanceOf[JsArray].elements).toVector
                DatasetSchemaMigration.plan(oldDeclaration, existingRows, edits, confirmDrop) match {
                  case Left(rejection) => DBIO.successful(Some(Left(rejection)))
                  case Right(migration) =>
                    persistMigrationAction(id, migration, updatedAt).map(r => Some(Right(r)))
                }
              }
          }
      }
    } yield result
    ctx.withUserContext(user.id.value)(action)
  }

  /** Converts the wire payload to `DatasetSchemaMigration.FieldEditSpec`, rejecting (structurally,
   *  `400`) an unparseable `type` string or a `default` that doesn't satisfy its own declared
   *  type (design.md Decision 3: checked regardless of row count). Collects every error rather
   *  than stopping at the first, matching Step A's own "collect all" discipline. */
  private def resolveEditSpecs(newFields: Vector[DatasetFieldDeclarationPayload]): Either[Vector[String], Vector[FieldEditSpec]] = {
    val errors = ArrayBuffer.empty[String]
    val specs = newFields.map { f =>
      val fieldType = DataFieldType.validateAndCanonicalize(f.`type`) match {
        case Right(canonical) => DataFieldType.fromString(canonical)
        case Left(err) =>
          errors += s"field '${f.name}': $err"
          None
      }
      val required = f.required.getOrElse(false)
      val default  = f.default.map(_.getOrElse(JsNull))
      fieldType.map { t =>
        val spec = FieldEditSpec(f.name, f.previousName, t, required, default)
        DatasetRowValidator.validateDefault(DatasetFieldDeclaration(spec.name, spec.fieldType, spec.required, spec.default)) match {
          case Left(e)  => errors += DatasetRowValidator.renderDefaultError(e)
          case Right(()) => ()
        }
        spec
      }
    }
    if (errors.nonEmpty) Left(errors.toVector) else Right(specs.flatten)
  }

  /** Decision 8: re-validates `migration.migratedRows` against `migration.newDeclaration`,
   *  PASS/FAIL ONLY -- `DatasetRowValidator.validate`'s own `Right` payload is discarded, never
   *  persisted (round-2 CR4: its default-backfilling behavior is correct for create-time
   *  validation but would silently backfill a cell Step D deliberately left untouched, e.g. a
   *  pure rename/retype). `Left` means Steps A-D produced an internally-inconsistent migration --
   *  an implementation bug, not a caller-facing rejection (those are already handled by
   *  `DatasetSchemaMigration.plan`'s own `Left`) -- so this rolls back the whole transaction via
   *  a thrown exception rather than returning a value, matching Slick's standard
   *  transaction-abort-on-exception behavior. `private[sources]` (not `private`) so
   *  `DataSourceRepositoryListRowsAndSchemaSpec` can exercise this safety net directly with a deliberately
   *  inconsistent `MigrationResult`, bypassing `plan` entirely (design.md Decision 8's test (a)). */
  private[sources] def persistMigrationAction(
      id:        DataSourceId,
      migration: MigrationResult,
      updatedAt: Instant
  ): DBIO[MigrationResult] = {
    val rowsTable = TableQuery[DatasetRowTable]
    DatasetRowValidator.validate(migration.newDeclaration, migration.migratedRows) match {
      case Left(errs) =>
        DBIO.failed(new IllegalStateException(
          s"HEL-1124 Decision 8 safety net: migrated rows violate the new declaration -- ${errs.mkString("; ")}"
        ))
      case Right(_) =>
        val newRows = migration.migratedRows.zipWithIndex.map { case (row, idx) =>
          DatasetRowRow(UUID.randomUUID().toString, id.value, idx.toLong, JsArray(row).compactPrint, updatedAt, updatedAt)
        }
        val inferredSchema = migration.newDeclaration.zipWithIndex.map { case (field, i) =>
          val cells = migration.migratedRows.map(_.lift(i).getOrElse(JsNull))
          SchemaField(field.name, PipelineRowJson.staticColumnRuntimeType(DataFieldType.asString(field.fieldType), cells))
        }
        for {
          _ <- rowsTable.filter(_.dataSourceId === id.value).delete
          _ <- rowsTable ++= newRows
          _ <- table.filter(_.id === id.value)
                 .map(r => (r.datasetSchema, r.inferredSchema, r.updatedAt))
                 .update((Some(migration.newDeclaration.toJson.compactPrint), inferredSchema, updatedAt))
        } yield migration
    }
  }

  /** Test-only entry point (`private[sources]`) for Decision 8's safety-net test: runs
   *  `persistMigrationAction` for a deliberately-constructed `MigrationResult` inside its own
   *  locked transaction, bypassing `DatasetSchemaMigration.plan` entirely -- proves the
   *  transaction actually rolls back rather than committing a violating row. */
  private[sources] def applyMigrationForTest(
      id:        DataSourceId,
      migration: MigrationResult,
      updatedAt: Instant,
      user:      AuthenticatedUser
  ): Future[MigrationResult] =
    ctx.withUserContext(user.id.value)(lockSource(id).andThen(persistMigrationAction(id, migration, updatedAt)))
}

object DataSourceRepository {

  /** HEL-1796: the result of [[DataSourceRepository.datasetLaterWork]]. */
  final case class DatasetLaterWork(appended: Int, edited: Int, schemaText: Option[String], sourceUpdatedAt: Instant)


  /** HEL-1078 design.md D5/D6: the four (PATCH: five, including `ValidationFailed`) distinguishable
   *  outcomes of `patchRow`/`deleteRow` other than success -- a sealed trait rather than a nested
   *  `Either`/`Option` so the service layer's `match` can never accidentally conflate two of them
   *  (task 1.3). `DELETE` never produces `ValidationFailed`; sharing one trait rather than two
   *  near-identical ones keeps the repository's mutation methods symmetric. */
  sealed trait RowMutationFailure
  object RowMutationFailure {
    case object SourceNotFound extends RowMutationFailure
    case object RowNotFound extends RowMutationFailure
    final case class ValidationFailed(message: String) extends RowMutationFailure
    final case class StalePrecondition(currentUpdatedAt: Instant) extends RowMutationFailure
  }

  /** HEL-1121 design.md D1/D2: one page of `listRows` -- `rows` are the trimmed, in-order
   *  `DatasetRowRow`s (never the raw `limit + 1` probe result), `nextCursor` is `None` at the
   *  end of the row set (never a JSON `null` -- the service/protocol layers preserve this as a
   *  genuinely absent `Option`, D2), and `total` is the source's full row count as of this
   *  request (D7: not pinned for a caller's whole paging session). */
  final case class RowListPage(rows: Vector[DatasetRowRow], nextCursor: Option[Long], total: Int)

  /** HEL-1175: the idempotency key of a form submit with who sent it and through which panel. */
  final case class SubmitKeyStamp(key: UUID, userId: UserId, panelId: PanelId)

  /** HEL-1175: a keyed append either wrote a new row or replayed the one already recorded for the key. */
  sealed trait KeyedAppend { def ds: DataSource; def row: DatasetRowRow }
  object KeyedAppend {
    final case class Appended(ds: DataSource, row: DatasetRowRow) extends KeyedAppend
    final case class Replayed(ds: DataSource, row: DatasetRowRow) extends KeyedAppend
  }

  /** HEL-1087 design.md D3: the two distinguishable failure shapes of `appendBuiltRow` — a
   *  sealed trait (not a bare `String`/`Either`) so `DataSourceService.appendFormRow` can map
   *  each to the right `FormSubmitError` shape without re-parsing a message. `FieldErrors` carries
   *  `FormSubmission.buildRow`'s own structured failures; `RowLimitExceeded` mirrors
   *  `appendRowsAction`'s existing plain-string row-count-bound message (never field-attributed —
   *  no single field caused it). */
  sealed trait FormRowBuildFailure
  object FormRowBuildFailure {
    final case class FieldErrors(errors: Vector[DatasetRowValidator.FieldError]) extends FormRowBuildFailure
    final case class RowLimitExceeded(message: String) extends FormRowBuildFailure
    /** HEL-1175: the submit key is already recorded for another submitter or another panel. */
    case object KeyConflict extends FormRowBuildFailure
    /** HEL-1898: the submitter's dashboard grant was gone (or no longer an editor's) when the append re-checked it; nothing was written. */
    final case class AccessRefused(access: DashboardAccess) extends FormRowBuildFailure
  }

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  /** Maps Scala String ↔ PostgreSQL JSONB. The PostgreSQL JDBC driver accepts
   *  setString / getString for JSONB columns, so the conversion is identity at
   *  the Scala level; the type exists to mark JSONB-backed columns explicitly
   *  in table definitions. */
  implicit val jsonbStringType: BaseColumnType[String] =
    MappedColumnType.base[String, String](s => s, s => s)

  /** HEL-904: `data_sources.inferred_schema` JSONB column, the same `SchemaField`
   *  wire shape `OutputRepository` uses for `outputs.schema`. */
  implicit val schemaFieldsColumnType: BaseColumnType[Vector[SchemaField]] =
    MappedColumnType.base[Vector[SchemaField], String](
      _.toJson.compactPrint,
      _.parseJson.convertTo[Vector[SchemaField]]
    )

  case class DataSourceRow(
      id: String,
      name: String,
      sourceType: String,
      config: String,
      createdAt: Instant,
      updatedAt: Instant,
      ownerId: UUID,
      tag: Option[String] = None,
      inferredSchema: Vector[SchemaField] = Vector.empty,
      // HEL-1901 (V151): the facts of a paged read's early stop and when that read was observed; `pagingObservedAt` is
      // set for clean reads too (the guard against an older observation overwriting a newer one).
      pagingWarning: Option[String] = None,
      pagingObservedAt: Option[Instant] = None
  )

  // Constructor param renamed `slickTag` (not `tag`) — this table declares its
  // own `tag` *column* (HEL-366), which would otherwise shadow Slick's own
  // `Tag` constructor parameter of the same name.
  class DataSourceTable(slickTag: Tag) extends Table[DataSourceRow](slickTag, "data_sources") {
    def id         = column[String]("id", O.PrimaryKey)
    def name       = column[String]("name")
    def sourceType = column[String]("source_type")
    def config     = column[String]("config")(jsonbStringType)
    def createdAt  = column[Instant]("created_at")
    def updatedAt  = column[Instant]("updated_at")
    def ownerId    = column[UUID]("owner_id")
    def tag        = column[Option[String]]("tag")
    def inferredSchema = column[Vector[SchemaField]]("inferred_schema")
    // HEL-1074 design.md Decision 9: deliberately NOT part of `DataSourceRow`/the `*` projection
    // (and so not exposed through `rowToDomain`/the `DataSource` ADT) -- `readDatasetRows` reads
    // this raw column directly, exactly like `readRawConfig` does for `config`. Nullable: NULL
    // for every non-`dataset` source kind.
    def datasetSchema = column[Option[String]]("dataset_schema")

    def pagingWarning    = column[Option[String]]("paging_warning")
    def pagingObservedAt = column[Option[Instant]]("paging_observed_at")

    def * = (id, name, sourceType, config, createdAt, updatedAt, ownerId, tag, inferredSchema, pagingWarning, pagingObservedAt).mapTo[DataSourceRow]
  }

  /** HEL-1074: a single row of `dataset_rows` (a "dataset"-kind source's row payload, one JSONB
   *  array value per row, positionally aligned to the owning source's `dataset_schema` --
   *  design.md Decision 3). Deliberately its own table/row type, not folded into `DataSourceRow`
   *  -- a dataset source can have zero-to-many rows, unlike every other 1:1 source column. */
  case class DatasetRowRow(
      id:           String,
      dataSourceId: String,
      seq:          Long,
      data:         String,
      createdAt:    Instant,
      updatedAt:    Instant
  )

  class DatasetRowTable(slickTag: Tag) extends Table[DatasetRowRow](slickTag, "dataset_rows") {
    def id           = column[String]("id", O.PrimaryKey)
    def dataSourceId = column[String]("data_source_id")
    def seq          = column[Long]("seq")
    def data         = column[String]("data")(jsonbStringType)
    def createdAt    = column[Instant]("created_at")
    def updatedAt    = column[Instant]("updated_at")

    def * = (id, dataSourceId, seq, data, createdAt, updatedAt).mapTo[DatasetRowRow]
  }

  /** Parse a raw `{columns, rows}` JSON string into a `JsObject`, defaulting to empty on any
   *  non-object shape. HEL-1074: no `main` caller reads this off `data_sources.config` anymore
   *  (that store is retired for `dataset`-kind sources) -- the in-process engine, Spark
   *  submitter, and `previewStatic` all read `dataset_rows`/`dataset_schema` via
   *  `readDatasetRows` instead, which already returns a `JsObject` of this exact shape. Kept
   *  as a small parsing helper for tests (and for `PipelineRowJson.parseStaticRows`'s
   *  `raw: String`-taking overload, which pre-migration test fixtures still exercise). */
  def parseStaticPayload(raw: String): JsObject =
    JsonParser(raw) match {
      case obj: JsObject => obj
      case _             => JsObject.empty
    }

  /** Read the CSV path from a stored config string. Tolerates both the
   *  current `path` key and the legacy `filePath` key (HEL-237 regression
   *  fix). Returns `None` if neither is present. */
  def csvPathFromRawConfig(raw: String): Option[String] =
    JsonParser(raw) match {
      case obj: JsObject =>
        obj.fields.get("path").orElse(obj.fields.get("filePath")).collect {
          case JsString(p) => p
        }
      case _ => None
    }
}

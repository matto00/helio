package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.dashboards.{DashboardAccess, DashboardWriteGuard}
import com.helio.api.protocols.sources.{BigQueryConfigCodec, DataSourceConfigCodec, GcsConfigCodec, S3ConfigCodec, TwitchConfigCodec, SnowflakeConfigCodec, WebhookConfigCodec}
import com.helio.domain.connectors.PagingEarlyStop
import com.helio.domain.engine.{DatasetRowValidator, PipelineRowJson, SchemaField}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineDefinitionLocks
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

class DataSourceRepository(
    private[sources] val ctx: DbContext,
    private[sources] val locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced,
    private[sources] val dashboardWriteGuard: DashboardWriteGuard = DashboardWriteGuard.Enforced,
    // HEL-606: what a webhook source in `incremental` mode keeps at most.
    private[sources] val storedRowsCap: StoredRowsCap = StoredRowsCap.Default
)(implicit private[sources] val ec: ExecutionContext)
    extends DataSourceReadOps
    with DataSourceStoredSchemaOps
    with DataSourceListPageOps
    with DataSourceWriteOps
    with DataSourceWriteBackOps
    with DataSourceAppendOps
    with DataSourceRowOps
    with DataSourceSchemaOps
    with DataSourceWebhookOps
    with DataSourceRowAppendOps
    with DataSourceWebhookStoreOps
    with DataSourceWebhookModeOps
    with DataSourceWebhookSigningOps
    with DataSourceSqlSyncOps
    with DataSourceSqlSettingsOps {

  import DataSourceRepository._

  private val log = LoggerFactory.getLogger(getClass)

  private[sources] val table = TableQuery[DataSourceTable]

  private[sources] val referenceRepo = new DataSourceReferenceRepository(ctx)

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
  private[sources] def rowToDomain(row: DataSourceRow): DataSource = {
    val id         = DataSourceId(row.id)
    val ownerId    = UserId(row.ownerId.toString)
    row.sourceType match {
      case DataSourceKind.Csv =>
        val cfg = DataSourceConfigCodec.decodeCsv(row.config)
        CsvSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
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
        RestSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
          .copy(pagingWarning = pagingWarningOf(row))
      case DataSourceKind.Sql =>
        val cfg = DataSourceConfigCodec.decodeSql(row.config)
        SqlSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
      case DataSourceKind.BigQuery =>
        BigQuerySource(id, row.name, ownerId, row.createdAt, row.updatedAt, BigQueryConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.Gcs =>
        GcsSource(id, row.name, ownerId, row.createdAt, row.updatedAt, GcsConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.S3 =>
        S3Source(id, row.name, ownerId, row.createdAt, row.updatedAt, S3ConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.Snowflake =>
        SnowflakeSource(id, row.name, ownerId, row.createdAt, row.updatedAt, SnowflakeConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.Webhook =>
        WebhookSource(id, row.name, ownerId, row.createdAt, row.updatedAt, WebhookConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.Twitch =>
        TwitchSource(id, row.name, ownerId, row.createdAt, row.updatedAt, TwitchConfigCodec.decode(row.config), row.tag)
      case DataSourceKind.Static | DataSourceKind.Dataset =>
        // HEL-1074 migrated every stored `source_type` value from "static" to "dataset"; the
        // `DataSourceKind.Static` arm here is defensive only (no row is ever stored as "static"
        // post-migration/HEL-1073's rename) and is retained until that literal is fully retired.
        DatasetSource(id, row.name, ownerId, row.createdAt, row.updatedAt, row.tag)
      case DataSourceKind.Text =>
        val cfg = DataSourceConfigCodec.decodeText(row.config)
        TextSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
      case DataSourceKind.Pdf =>
        val cfg = DataSourceConfigCodec.decodePdf(row.config)
        PdfSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
      case DataSourceKind.Image =>
        val cfg = DataSourceConfigCodec.decodeImage(row.config)
        ImageSource(id, row.name, ownerId, row.createdAt, row.updatedAt, cfg, row.tag)
      case other =>
        throw new IllegalStateException(s"Unknown data source type in DB: '$other'")
    }
  }

  /** HEL-1901: the stored warning of a REST row; unreadable facts degrade to no warning, never to a failed list. */
  private def pagingWarningOf(row: DataSourceRow): Option[PagingWarning] =
    for {
      raw <- row.pagingWarning
      at  <- row.pagingObservedAt
      stop <- Try(PagingEarlyStop.fromFacts(StoredJson.parse(raw).asJsObject)).toOption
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
  private[sources] def domainToRow(ds: DataSource): DataSourceRow = {
    val (kind, configJson) = ds match {
      case c: CsvSource    => (DataSourceKind.Csv,     DataSourceConfigCodec.encodeCsv(c.config))
      case r: RestSource   => (DataSourceKind.RestApi, DataSourceConfigCodec.encodeRest(r.config))
      case s: SqlSource    => (DataSourceKind.Sql,     DataSourceConfigCodec.encodeSql(s.config))
      case b: BigQuerySource => (DataSourceKind.BigQuery, BigQueryConfigCodec.encode(b.config))
      case g: GcsSource      => (DataSourceKind.Gcs, GcsConfigCodec.encode(g.config))
      case x: S3Source       => (DataSourceKind.S3, S3ConfigCodec.encode(x.config))
      case w: WebhookSource  => (DataSourceKind.Webhook, WebhookConfigCodec.encode(w.config))
      case t: TwitchSource   => (DataSourceKind.Twitch, TwitchConfigCodec.encode(t.config))
      case f: SnowflakeSource => (DataSourceKind.Snowflake, SnowflakeConfigCodec.encode(f.config))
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
      tag            = ds.tag
    )
  }

  /** HEL-1077 design.md D1: `SELECT id FROM data_sources WHERE id = ? FOR UPDATE`, RLS-scoped
   *  under the caller's user context. Serializes every write to a given source (append, PUT
   *  replace, and refresh's replace) against every other concurrent write to the SAME source --
   *  the single shared choke point that closes the refresh-races-append and
   *  concurrent-appends-jointly-exceed-the-limit races (design.md Risks). Returns whether the source
   *  still exists (not the row) -- every caller re-reads whatever columns it actually needs immediately
   *  after, inside the same transaction, so the lock and the read are never accidentally decoupled. */
  private[sources] def lockSource(id: DataSourceId): DBIO[Boolean] =
    sql"SELECT id FROM data_sources WHERE id = ${id.value} FOR UPDATE".as[String].map(_.nonEmpty)
}

object DataSourceRepository {

  /** HEL-2238 D4: where a spec watches stored `inferred_schema` reads. `fullParseHook` is called with the stored text each time the column mapper below parses a
   *  whole list; `projectedReadHook` with the source id and its owner's id each time [[DataSourceStoredSchemaOps.readStoredSchemas]] reads
   *  one. Both are no-ops in production; a spec sets them to count only the lists it seeded (suites of one JVM run side by side, so a bare counter would count
   *  other suites' reads). */
  private[helio] object SchemaParseCounters {
    @volatile var fullParseHook: String => Unit                  = _ => ()
    @volatile var projectedReadHook: (String, String) => Unit    = (_, _) => ()
  }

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
      { text => SchemaParseCounters.fullParseHook(text); StoredJson.parse(text).convertTo[Vector[SchemaField]] }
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

    // HEL-2239 D1: `inferredSchema` is NOT in `*`: a whole-row read must never parse the stored column list (a Sleeper-sized one is ~390 MiB). The column
    // is selected explicitly where it is written, and by the projected reads of `DataSourceStoredSchemaOps`.
    def * = (id, name, sourceType, config, createdAt, updatedAt, ownerId, tag, pagingWarning, pagingObservedAt).mapTo[DataSourceRow]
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
   *  (that store is retired for `dataset`-kind sources) -- the in-process engine
   *  and `previewStatic` both read `dataset_rows`/`dataset_schema` via
   *  `readDatasetRows` instead, which already returns a `JsObject` of this exact shape. Kept
   *  as a small parsing helper for tests (and for `PipelineRowJson.parseStaticRows`'s
   *  `raw: String`-taking overload, which pre-migration test fixtures still exercise). */
  def parseStaticPayload(raw: String): JsObject =
    StoredJson.parse(raw) match {
      case obj: JsObject => obj
      case _             => JsObject.empty
    }

  /** Read the CSV path from a stored config string. Tolerates both the
   *  current `path` key and the legacy `filePath` key (HEL-237 regression
   *  fix). Returns `None` if neither is present. */
  def csvPathFromRawConfig(raw: String): Option[String] =
    StoredJson.parse(raw) match {
      case obj: JsObject =>
        obj.fields.get("path").orElse(obj.fields.get("filePath")).collect {
          case JsString(p) => p
        }
      case _ => None
    }
}

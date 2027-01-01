package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceResponse, FieldOverridePayload, InferredFieldResponse, InferredSchemaResponse}
import com.helio.domain.model.{AuthenticatedUser, DataFieldType, DataSource, InferredSchema, RestApiConfig, SqlSourceConfig}
import com.helio.domain.connectors.{ConnectorDriver, ConnectorResolveContext, RestApiConnectorDriver, RestPagination, SchemaUnit, SqlConnectorDriver, SqlRowsClaim}
import com.helio.domain.engine.{SchemaField, SchemaInferenceEngine, SourceReadLimits}
import com.helio.infrastructure.persistence.sources.{ColumnsWrite, DataSourceRepository}
import spray.json.JsObject

import java.net.InetAddress
import java.time.Instant
import scala.collection.immutable.TreeSet
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Shared create-time envelope construction (HEL-468), replacing the two structurally-identical
 *  copies that used to live inline in `SourceService.createSql`/`createRest`. Generic over any
 *  `ConnectorDriver[Config]` implementation (HEL-449's SPI) — a connector gets a correct, diagnosable
 *  `CreateSourceResponse` by construction, with no per-connector envelope logic needed. See
 *  `ConnectorDriver.scala`'s trait doc comment ("Fetch-error envelope" block) for the contract this
 *  implements, and `SchemaInferenceFacade` for the sibling HEL-473 precedent this follows for
 *  layering (services/, not domain/, because `CreateSourceResponse`/`AuthenticatedUser` are
 *  api-protocol/infrastructure-adjacent types domain must never depend on). */
object CreateSourceEnvelope {

  /** Calls `connector.inferSchema(config)` and builds the `CreateSourceResponse` envelope:
   *  `Left(err)` forwards `err` unmodified into `fetchError` (no re-wrapping, re-prefixing, or
   *  truncation — HEL-311 curation already happened inside the connector's `inferSchema`); `Right
   *  (schema)` projects fields via `SchemaInferenceFacade.toSchemaFields`, writes them straight
   *  onto the source's own `inferred_schema` column (`DataSourceRepository.upsertInferredSchema`,
   *  HEL-904 — no companion `DataType` row anymore), and returns the envelope wrapped with
   *  `fetchError = None`. `now` is threaded in (rather than computed fresh here) so the inserted
   *  `DataSource`'s timestamps and the schema write share the exact same instant, matching the
   *  pre-refactor behavior exactly. */
  def build[Config](
      connector:      ConnectorDriver[Config],
      config:         Config,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      overrides:      Map[String, FieldOverridePayload] = Map.empty,
      // HEL-952 design.md Decision 4a (round-3 CR2): forwarded to `connector.inferSchema` so a
      // SourceService-level override (e.g. a test admitting a known test host) actually reaches
      // the `SqlConnectorDriver.connect` call this method's `inferSchema` eventually triggers —
      // without this, the override is passed but never used.
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      previous: Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[CreateSourceResponse] =
    envelope(connector.inferSchema(config, ConnectorResolveContext.Owned(user), resolveHost, isBlocked), source, now, dataSourceRepo, user, overrides, previous = previous)
      .map(_.response)

  /** HEL-2321: [[build]] over an inference the caller already started (a BigQuery edit's description, which is not the create's read). */
  def buildFrom(
      inference:      Future[Either[String, InferredSchema]],
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      previous:       Option[DataSource => Future[DataSource]]
  )(implicit ec: ExecutionContext): Future[CreateSourceResponse] =
    envelope(inference, source, now, dataSourceRepo, user, Map.empty, previous = previous).map(_.response)

  /** HEL-2215 D3: [[build]] for a REST source, its column list charged to the request's `unit` (mirrors [[buildSql]]; no trait change). */
  def buildRest(
      connector:      RestApiConnectorDriver,
      config:         RestApiConfig,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      unit:           SchemaUnit,
      overrides:      Map[String, FieldOverridePayload] = Map.empty,
      previous:       Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[CreateSourceResponse] =
    buildRestWritten(connector, config, source, now, dataSourceRepo, user, unit, overrides, previous).map(_.response)

  /** HEL-2238 D3: [[buildRest]] that also hands back the column list it wrote (beside the response, which is unchanged). */
  def buildRestWritten(
      connector:      RestApiConnectorDriver,
      config:         RestApiConfig,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      unit:           SchemaUnit,
      overrides:      Map[String, FieldOverridePayload] = Map.empty,
      previous:       Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[Created] =
    envelope(connector.inferSchema(config, ConnectorResolveContext.Owned(user), unit), source, now, dataSourceRepo, user, overrides, Some(unit), previous)

  /** HEL-2000 D2: [[build]] for a SQL source, whose schema read takes its own rows-pool claim from `claim` (no `ConnectorDriver` trait change). */
  def buildSql(
      config:         SqlSourceConfig,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      resolveHost:    String => Try[Array[InetAddress]],
      isBlocked:      (String, InetAddress) => Boolean,
      claim:          SqlRowsClaim,
      previous:       Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[CreateSourceResponse] =
    buildSqlWritten(config, source, now, dataSourceRepo, user, resolveHost, isBlocked, claim, previous).map(_.response)

  /** HEL-2238 D3: [[buildSql]] that also hands back the column list it wrote. */
  def buildSqlWritten(
      config:         SqlSourceConfig,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      resolveHost:    String => Try[Array[InetAddress]],
      isBlocked:      (String, InetAddress) => Boolean,
      claim:          SqlRowsClaim,
      previous:       Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[Created] =
    envelope(SqlConnectorDriver.inferSchema(config, ConnectorResolveContext.Owned(user), resolveHost, isBlocked, claim), source, now, dataSourceRepo, user, Map.empty, previous = previous)

  /** HEL-2279 D8: [[buildSqlWritten]] for an `incremental` source: the same 100-row sample, saved under the source lock and merged
   *  into the columns of stored rows ([[DataSourceRepository.saveSqlColumns]]). `unreadable` is what the check of the cursor column
   *  could not read: it is the answer's `fetchError` and no sample is taken. */
  def buildSqlIncremental(
      config:         SqlSourceConfig,
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      resolveHost:    String => Try[Array[InetAddress]],
      isBlocked:      (String, InetAddress) => Boolean,
      claim:          SqlRowsClaim,
      unreadable:     Option[String],
      previous:       Option[DataSource => Future[DataSource]] = None
  )(implicit ec: ExecutionContext): Future[Created] = {
    val sample = unreadable.fold(SqlConnectorDriver.execute(config, SqlConnectorDriver.SchemaReadRows, resolveHost, isBlocked, claim = claim))(
      message => Future.successful(Left(message)))
    sample.flatMap { read =>
      val untyped = read.fold(_ => Nil, rows => SchemaInferenceEngine.fieldsAndUntyped(rows.map(JsObject(_)), Set.empty)._2)
      val inference = read.flatMap(rows => SchemaInferenceEngine.inferSchemaFromRows(SqlConnectorDriver.toRows(rows)))
      envelope(Future.successful(inference), source, now, dataSourceRepo, user, Map.empty,
        previous = previous, save = Some(fields => dataSourceRepo.saveSqlColumns(user, source.id, config, fields, TreeSet.from(untyped), now)))
    }
  }

  /** HEL-2238 D3: a created source's response and, beside it (never a field of it: the JSON and `CreateSourceResponse`'s equality stay as they are), the column
   *  list the save wrote to `inferred_schema`; `None` when nothing was written (a fetch error, a busy save). A request that creates a root and then a pipeline over it
   *  passes this list on, so the pipeline create does not read it back. */
  final case class Created(response: CreateSourceResponse, written: Option[Vector[SchemaField]])

  private def envelope(
      inference:      Future[Either[String, InferredSchema]],
      source:         DataSource,
      now:            Instant,
      dataSourceRepo: DataSourceRepository,
      user:           AuthenticatedUser,
      overrides:      Map[String, FieldOverridePayload],
      saveUnit:       Option[SchemaUnit] = None,
      // HEL-2239 D6: a config edit's answer on a path that saved no new list carries the list the source already had, read only here. A create has none.
      previous:       Option[DataSource => Future[DataSource]] = None,
      // HEL-2279: a save of its own in place of `upsertInferredSchema`; `Left` is a `fetchError`.
      save:           Option[Vector[SchemaField] => Future[Either[String, ColumnsWrite]]] = None
  )(implicit ec: ExecutionContext): Future[Created] = {
    // HEL-2330: `about` is the source to answer with, which after a refused save is not the one the read began with.
    def unchanged(fetchError: String, about: DataSource): Future[Created] =
      previous.fold(Future.successful(about))(_(about)).map { kept =>
        Created(CreateSourceResponse(source = DataSourceResponse.fromDomain(kept, kept.inferredSchema), inferredSchema = None, fetchError = Some(fetchError)), None)
      }
    inference.flatMap {
      case Left(err) => unchanged(err, source)
      case Right(schema) =>
        val fields = SchemaInferenceFacade.toSchemaFields(schema, overrides)
        // HEL-2215 D7: a REST save takes the save stage's sub-charge on the request's unit around the write; a refusal is the busy `fetchError`, nothing is written.
        val write = () => dataSourceRepo.upsertInferredSchema(source, fields, now, user)
        val written = save.fold(
          saveUnit.fold(write().map(Right(_): Either[String, ColumnsWrite]))(_.saving(fields.size, fields.iterator.map(_.name.length.toLong).sum)(write()))
        )(_(fields))
        def answer(saved: DataSource, stored: Option[Vector[SchemaField]]): Created =
          Created(CreateSourceResponse(
            source         = DataSourceResponse.fromDomain(saved, saved.inferredSchema),
            inferredSchema = Some(InferredSchemaResponse(schema.fields.map(f => {
              val ov = overrides.get(f.name)
              InferredFieldResponse(
                f.name,
                ov.map(_.displayName).getOrElse(f.displayName),
                ov.map(_.dataType).getOrElse(DataFieldType.asString(f.dataType)),
                f.nullable
              )
            }).toVector, pagingNotice = pagingNotice(schema))),
            fetchError   = None,
            // HEL-583: a prefix or glob read composes its own advisory (it read exactly what a run reads, and states no total).
            rowCapNotice = schema.readNotice.orElse(rowCapNotice(schema, SourceReadLimits.rowCap(source).getOrElse(SourceReadLimits.DefaultRowCap)))
          ), stored)

        // The refused save drops the inferred list (nothing below holds `schema` or `fields`) before the previous one is read.
        written.map {
          case Left(busy)                                   => Left((busy, source))
          case Right(ColumnsWrite.SettingsChanged(current)) => Left((ColumnReadAnswer.ChangedWhileRead, current))
          case Right(ColumnsWrite.Stored(saved))            => Right(Some(answer(saved, Some(fields))))
          case Right(ColumnsWrite.NotFound)                 => Right(None)
        }.flatMap {
          case Left((fetchError, about)) => unchanged(fetchError, about)
          case Right(Some(created))      => Future.successful(created)
          // The source was gone by the time of the save: a config edit reads the list again (and finds it gone); a create answers as before.
          case Right(None)               => previous.fold(Future.successful(answer(source, None)))(_(source).map(answer(_, None)))
        }
    }
  }

  /** HEL-1013 D9: non-blocking; the driver sets `looksPaged` only for an unconfigured response. */
  private def pagingNotice(schema: InferredSchema): Option[String] =
    RestPagination.noticeFor(schema.looksPaged)

  /** HEL-861 (design D6): a forward-looking advisory composed generically from whatever the
   *  connector's `inferSchema` measured -- compares against the created source's EFFECTIVE
   *  cap (`SourceReadLimits.rowCap`: its `rowCap` or the default, never a literal) so the cap can never desynchronize from the message. `None` when the
   *  connector couldn't measure a total (SQL) or the total is under the cap. No second fetch --
   *  this is composed purely from the already-computed `schema.observedRowCount`. */
  private def rowCapNotice(schema: InferredSchema, cap: Int): Option[String] =
    schema.observedRowCount.collect {
      case count if count > cap =>
        // HEL-861 (skeptic-final-1, non-blocking item a): "already holds" overstated a
        // point-in-time inference measurement as a standing fact -- a REST source can grow
        // or shrink between inference and any later run. "held ... when its schema was
        // inferred" says only what was actually measured.
        s"This source held $count rows when its schema was inferred, more than the " +
          s"$cap-row run cap. Pipeline runs over this source " +
          s"will be truncated to $cap rows."
    }
}

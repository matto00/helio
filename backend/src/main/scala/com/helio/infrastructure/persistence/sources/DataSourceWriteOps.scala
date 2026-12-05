package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.domain.engine.SchemaField
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.LockSite
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceWriteOps { self: DataSourceRepository =>

  import DataSourceRepository._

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
  private[sources] def insertRowAction(source: DataSource, inferredSchema: Option[Vector[SchemaField]] = None): DBIO[Int] =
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
}

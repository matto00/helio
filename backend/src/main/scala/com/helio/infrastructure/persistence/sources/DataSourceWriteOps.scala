package com.helio.infrastructure.persistence.sources

import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.api.protocols.sources.{BigQueryConfigCodec, DataSourceConfigCodec, GcsConfigCodec, S3ConfigCodec, TwitchConfigCodec, SnowflakeConfigCodec, WebhookConfigCodec}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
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
import scala.util.{Failure, Success, Try}

/** HEL-562 D9: `deleteUnrooted` found a root left on the source. */
final class SourceStillRooted extends RuntimeException("a pipeline still has a root on the source")

/** Why `DataSourceRepository.update` wrote nothing. */
sealed trait DataSourceUpdateRefusal

object DataSourceUpdateRefusal {
  case object NotFound           extends DataSourceUpdateRefusal
  case object TlsWeakenedByToken extends DataSourceUpdateRefusal
  /** HEL-2279: a SQL source's query edit met another sync mode or cursor column than it read. */
  case object SyncSettingsMoved extends DataSourceUpdateRefusal
}

/** What `DataSourceRepository.upsertInferredSchema` did. */
sealed trait ColumnsWrite

object ColumnsWrite {
  final case class Stored(source: DataSource) extends ColumnsWrite
  /** A setting that shapes the columns changed after the read began; nothing was written. `current` carries no column list. */
  final case class SettingsChanged(current: DataSource) extends ColumnsWrite
  case object NotFound extends ColumnsWrite
}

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
      val r = domainToRow(source)
      // HEL-2239 D1: `*` carries no column list, so the insert names the column itself.
      table.map(t => (t.id, t.name, t.sourceType, t.config, t.createdAt, t.updatedAt, t.ownerId, t.tag, t.pagingWarning, t.pagingObservedAt, t.inferredSchema)) +=
        ((r.id, r.name, r.sourceType, r.config, r.createdAt, r.updatedAt, r.ownerId, r.tag, r.pagingWarning, r.pagingObservedAt, inferredSchema.getOrElse(source.inferredSchema)))
    }

  /** Update name + config + updatedAt in user context.
   *
   *  The `source_type` column is immutable (discriminator is part of identity);
   *  subtype changes go through a delete-then-insert flow. The V35 RLS USING
   *  clause on `data_sources` restricts this update to rows owned by the caller,
   *  adding a DB-layer backstop to the app-layer ACL enforced before this call.
   *
   *  A SQL source's row is locked and read first, because `source` was built from an earlier read: [[SqlTlsMode.refusedForToken]]
   *  is decided on it, and HEL-2279 D8, this write never changes `syncMode`, `cursorColumn` or, on an incremental source, the query
   *  (`writeSqlSettings` does, deciding about the stored rows). A query edit that meets another mode or column than it read is
   *  refused, never dropped. */
  def update(source: DataSource, user: AuthenticatedUser): Future[Either[DataSourceUpdateRefusal, DataSource]] = {
    val configJson = source match {
      case c: CsvSource    => DataSourceConfigCodec.encodeCsv(c.config)
      case r: RestSource   => DataSourceConfigCodec.encodeRest(r.config)
      case s: SqlSource    => DataSourceConfigCodec.encodeSql(s.config)
      case b: BigQuerySource => BigQueryConfigCodec.encode(b.config)
      case g: GcsSource      => GcsConfigCodec.encode(g.config)
      case x: S3Source       => S3ConfigCodec.encode(x.config)
      case w: WebhookSource  => WebhookConfigCodec.encode(w.config)
      case tw: TwitchSource  => TwitchConfigCodec.encode(tw.config)
      case f: SnowflakeSource => SnowflakeConfigCodec.encode(f.config)
      case _: DatasetSource => "{}"
      case t: TextSource   => DataSourceConfigCodec.encodeText(t.config)
      case p: PdfSource    => DataSourceConfigCodec.encodePdf(p.config)
      case i: ImageSource  => DataSourceConfigCodec.encodeImage(i.config)
    }
    val row = table.filter(_.id === source.id.value)
    // HEL-606 D1: a webhook source's config is only written by the mode switch, under the source lock. Writing back the copy this caller read
    // earlier could put an old mode back.
    def write(config: String): DBIO[Either[DataSourceUpdateRefusal, DataSource]] = {
      val columns = source match {
        case _: WebhookSource => row.map(r => (r.name, r.updatedAt)).update((source.name, source.updatedAt))
        case _                => row.map(r => (r.name, r.config, r.updatedAt)).update((source.name, config, source.updatedAt))
      }
      columns.andThen(row.result.headOption).map(_.map(rowToDomain).toRight(DataSourceUpdateRefusal.NotFound))
    }
    val action: DBIO[Either[DataSourceUpdateRefusal, DataSource]] = source match {
      case s: SqlSource =>
        row.map(_.config).forUpdate.result.headOption.flatMap {
          case None => DBIO.successful(Left(DataSourceUpdateRefusal.NotFound))
          case Some(locked) =>
            val stored = DataSourceConfigCodec.decodeSql(locked)
            val moved  = stored.syncMode != s.config.syncMode || stored.cursorColumn != s.config.cursorColumn
            if (SqlTlsMode.refusedForToken(user, stored, s.config.tlsMode)) DBIO.successful(Left(DataSourceUpdateRefusal.TlsWeakenedByToken))
            else if (moved && stored.query != s.config.query) DBIO.successful(Left(DataSourceUpdateRefusal.SyncSettingsMoved))
            else
              write(DataSourceConfigCodec.encodeSql(s.config.copy(syncMode = stored.syncMode, cursorColumn = stored.cursorColumn,
                query = if (stored.incremental) stored.query else s.config.query)))
        }
      case _ => write(configJson)
    }
    ctx.withUserContext(user.id.value)(action)
  }

  /** HEL-2281: a rename writes the name and the time only, so it cannot put back a config read before another edit. */
  def rename(id: DataSourceId, name: String, updatedAt: Instant, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val row    = table.filter(_.id === id.value)
    val action = row.map(r => (r.name, r.updatedAt)).update((name, updatedAt)).andThen(row.result.headOption).map(_.map(rowToDomain))
    ctx.withUserContext(user.id.value)(action)
  }

  /** Delete a data source row in user context.
   *
   *  The V35 RLS USING clause restricts this DELETE to rows owned by the caller
   *  (`app.current_user_id` == `owner_id`), adding a DB-layer backstop.
   *  The app-layer ACL check (`findByIdOwned`) is still performed by callers
   *  before this method is invoked. */
  def delete(id: DataSourceId, user: AuthenticatedUser): Future[Boolean] = deleteOwned(id, user, onlyUnrooted = false)

  /** HEL-562 D9: [[delete]] that fails, writing nothing, when any pipeline still has a root on the source (checked under the
   *  source row's lock), so the account deletion's cascade can never reach another user's pipeline. */
  def deleteUnrooted(id: DataSourceId, user: AuthenticatedUser): Future[Boolean] = deleteOwned(id, user, onlyUnrooted = true)

  private def deleteOwned(id: DataSourceId, user: AuthenticatedUser, onlyUnrooted: Boolean): Future[Boolean] = {
    val owned = table.filter(r => r.id === id.value && r.ownerId === UUID.fromString(user.id.value))
    // HEL-1498: the cascade through pipeline_roots reaches the Outputs (and their panels) bound to this source's
    // roots, so once the owner check finds the row, lock those panels in id order before the DELETE.
    // HEL-1629: the protocol order for a writer whose cascade reaches pipelines other users own. (0) the source row FOR UPDATE
    // first: a root add's FK key-share on it conflicts, so the set of pipelines rooted on it is frozen before it is read.
    // (1) the panels. (3) every pipeline rooted on the source, read and locked in one privileged statement because the
    // source's owner cannot see, under RLS, a pipeline another user owns.
    val action = owned.map(r => (r.id, r.sourceType, r.config)).result.headOption.flatMap {
      case None      => DBIO.successful(0)
      case Some((sid, sourceType, config)) =>
        locks.choose(LockSite.SourceDeleteSourceRow, owned.map(_.id).forUpdate.result.map(_ => ()), DBIO.successful(())) andThen
          PanelRowLocks.lockForDeletion(dataSources = Seq(sid)) andThen
          locks.lockPipelinesRootedOn(LockSite.SourceDelete, Nil, Seq(sid)).flatMap { rooted =>
            if (onlyUnrooted && rooted > 0) DBIO.failed(new SourceStillRooted)
            else
              // HEL-2271: a signing secret is found through the source's link row, so it goes BEFORE the source does.
              WebhookSigningSecretDeletion.ofSource(sid) andThen
                owned.delete.flatMap(n => deleteSourceCredential(n, sourceType, config))
          }
    }
    ctx.withUserContext(user.id.value)(action.transactionally).map(_ > 0)
  }

  /** HEL-527 (BigQuery), HEL-564 (`gcs`): a keyed source's encrypted key is deleted in the SAME transaction as its row, so no key row outlives its
   *  source. The kinds and how to find their key row are `SourceCredentialLinks`' map. Built from the public `ConnectorCredentialTable` (no
   *  repository instance is needed, so no construction site can skip it). Three paths remove a `data_sources` row, and each removes the key: this
   *  [[delete]], `WorkspaceTeardownRepository`'s tagged teardown (same transaction), and a user's deletion, which cascades both tables (V92). */
  private def deleteSourceCredential(deleted: Int, sourceType: String, config: String): DBIO[Int] =
    if (deleted > 0)
      SourceCredentialLinks.credentialUuid(sourceType, config) match {
        case Some(credentialId) =>
          TableQuery[ConnectorCredentialRepository.ConnectorCredentialTable].filter(_.id === credentialId).delete.map(_ => deleted)
        case None => DBIO.successful(deleted)
      }
    else DBIO.successful(deleted)

  /** HEL-527: inserts a source together with its encrypted key in ONE user-context transaction, so a failed source insert leaves no key row
   *  and a failed key insert leaves no source. `build` makes the source from the new credential's id. The credential repository is a
   *  parameter (never a defaulted field), so no construction site can silently skip the key. A missing master key fails the Future with
   *  `ConnectorCredentialEncryptionFailed` before anything is written. */
  def insertWithCredential[S <: DataSource](
      user: AuthenticatedUser,
      credentialRepo: ConnectorCredentialRepository,
      keyJson: String,
      sourceId: DataSourceId,
      kind: String = DataSourceKind.BigQuery
  )(
      build: ConnectorCredentialId => S
  ): Future[S] =
    credentialRepo.insertAction(user.id, SourceCredentialLinks.credentialName(kind, sourceId.value), keyJson) match {
      case Left(err) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case Right((credentialInsert, meta)) =>
        Try(build(meta.id)) match {
          case Failure(e)      => Future.failed(e)
          case Success(source) =>
            ctx.withUserContext(user.id.value)(credentialInsert.andThen(insertRowAction(source)).transactionally).map(_ => source)
        }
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
   *  the schema lives directly on the source. In user context (RLS-gated write).
   *
   *  HEL-2330: `readWith` is the source as the columns were read; nothing is written when a setting that shapes them has changed since. */
  def upsertInferredSchema(readWith: DataSource, schema: Vector[SchemaField], updatedAt: Instant, user: AuthenticatedUser): Future[ColumnsWrite] = {
    val row = table.filter(_.id === readWith.id.value)
    // HEL-2215 D7: the row is read back WITHOUT `inferred_schema` (a Sleeper-sized column parses to ~375 MiB) and answered with the vector just written;
    // every other field still comes from the database.
    val write: DBIO[ColumnsWrite] = row
      .map(r => (r.inferredSchema, r.updatedAt))
      .update((schema, updatedAt))
      .andThen(row.result.head)
      .map(r => ColumnsWrite.Stored(DataSourceColumns.attach(rowToDomain(r), schema)))
    // FOR UPDATE: a plain select would see the old settings while another instance's edit is uncommitted, and the update would then follow it.
    val action: DBIO[ColumnsWrite] = row.forUpdate.result.headOption.flatMap {
      case None => DBIO.successful(ColumnsWrite.NotFound)
      case Some(locked) =>
        val current = rowToDomain(locked)
        if (ColumnSettings.same(readWith, columnConfig(readWith), columnConfig(current))) write
        else DBIO.successful(ColumnsWrite.SettingsChanged(current))
    }
    ctx.withUserContext(user.id.value)(action)
  }

  /** A config as its stored row reads back, so an in-memory source and its row never differ by spelling alone. */
  private def columnConfig(source: DataSource): String = domainToRow(rowToDomain(domainToRow(source))).config
}

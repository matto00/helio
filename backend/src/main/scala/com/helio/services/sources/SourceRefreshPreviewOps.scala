package com.helio.services.sources

import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.domain.connectors.{ConnectorResolveContext, FetchOutcome, ObjectPreviewRows, RestPagination, SchemaUnit, SqlConnectorDriver}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.api.protocols.sources.{InferredFieldResponse, InferredSchemaResponse, NewestObjectResponse, PreviewSourceResponse}
import com.helio.domain.engine.SourceReadLimitException
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import spray.json._

import java.time.Instant

import scala.concurrent.Future
import scala.util.{Failure, Success}

private[sources] trait SourceRefreshPreviewOps { self: SourceService =>

  /** HEL-904 (design.md line 92): returns the refreshed `DataSource` itself (its
   *  `inferredSchema` column now carries the re-inferred fields) rather than a
   *  companion `DataType` — there is no companion type anymore. */
  def refresh(sourceId: DataSourceId, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, DataSource]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("DataSource not found")))
      case Some(s: SqlSource) if s.config.incremental =>
        refreshSqlRows(s, user, unit)
      case Some(s: SqlSource) =>
        refreshSql(s, user)
      case Some(r: RestSource) =>
        refreshRest(r, user, unit)
      case Some(b: BigQuerySource) =>
        refreshBigQuery(b, user)
      case Some(g: GcsSource) =>
        refreshGcs(g, user)
      case Some(x: S3Source) =>
        refreshS3(x, user)
      case Some(f: SnowflakeSource) =>
        refreshSnowflake(f, user)
      case Some(_: WebhookSource) =>
        Future.successful(Left(ServiceError.BadRequest(SourceWebhookOps.NothingToFetch)))
      case Some(t: TwitchSource) =>
        refreshTwitch(t, user)
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("refresh is only supported for rest_api, sql, bigquery, gcs, s3, twitch and snowflake sources via this endpoint")))
    }.map {
      case r @ Right(_) =>
        audit(Some(sourceId.value), user, "data_source.refresh")
        r
      case l => l
    }

  private lazy val sqlSync = new SqlSyncService(dataSourceRepo, sqlResolveHost, sqlIsBlocked)

  /** HEL-2279 D2, D9: a refresh of an incremental source is a sync, which saves the merged columns in its own transaction. */
  private def refreshSqlRows(source: SqlSource, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, DataSource]] =
    sqlSync.sync(source, sqlRowsClaim).transformWith {
      case Success(_) =>
        dataSourceRepo.findByIdOwned(source.id, user).flatMap {
          case None        => Future.successful(Left(ServiceError.NotFound("Data source not found")))
          case Some(saved) => storedLists.held(saved, SchemaScope.Owned(user), unit)
        }
      case Failure(e: SourceReadLimitException) =>
        Future.successful(Left(SourceReadRefusal.fromThrowable(e, e.getMessage).getOrElse(ServiceError.UnprocessableEntity(e.getMessage))))
      case Failure(e: IllegalArgumentException) => Future.successful(Left(SourceReadRefusal.connectorFailure(e.getMessage)))
      case Failure(e)                           => Future.failed(e)
    }

  private def previewSqlRows(source: SqlSource, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] =
    // HEL-2279: once synced, the newest stored rows, so what just arrived is in sight; before that the database's first rows.
    dataSourceRepo.readSyncedSqlRows(source.id, Some(PreviewRows)).flatMap {
      case Some(stored) => previewStored(source, stored, user)
      case None         => previewSql(source, user)
    }

  private def refreshSql(source: SqlSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    SqlConnectorDriver.inferSchemaPooled(source, sqlResolveHost, sqlIsBlocked, claim = sqlRowsClaim).flatMap {
      case Left(err) =>
        // HEL-311: `err` is already a generic, curated category message
        // (SqlConnectorDriver logs the raw JDBC cause server-side) — pass through
        // as-is rather than double-wrapping with a redundant prefix.
        Future.successful(Left(SourceReadRefusal.connectorFailure(err)))
      case Right(schema) =>
        dataSourceRepo.upsertInferredSchema(source, SchemaInferenceFacade.toSchemaFields(schema), Instant.now(), user).map(ColumnReadAnswer.refresh)
    }

  private def refreshRest(source: RestSource, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, DataSource]] =
    connector.inferSchema(source.config, ConnectorResolveContext.Owned(user), unit).flatMap {
      case Left(err) =>
        // HEL-311: `err` is already a generic, curated category message
        // (RestApiConnectorDriver logs the raw cause server-side) — pass through
        // as-is rather than double-wrapping with a redundant prefix.
        Future.successful(Left(SourceReadRefusal.connectorFailure(err)))
      case Right(schema) =>
        val now    = Instant.now()
        val fields = SchemaInferenceFacade.toSchemaFields(schema)
        // HEL-2215 D7: the save stage's sub-charge is held on the request's unit around the write; a pool without room for it is the busy refusal.
        unit.saving(fields.size, fields.iterator.map(_.name.length.toLong).sum)(dataSourceRepo.upsertInferredSchema(source, fields, now, user)).map {
          case Left(busy)   => Left(SourceReadRefusal.connectorFailure(busy))
          case Right(write) => ColumnReadAnswer.refresh(write)
        }
    }

  def preview(sourceId: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("DataSource not found")))
      case Some(s: SqlSource) if s.config.incremental =>
        previewSqlRows(s, user)
      case Some(s: SqlSource) =>
        previewSql(s, user)
      case Some(r: RestSource) =>
        previewRest(r, user)
      case Some(b: BigQuerySource) =>
        previewBigQuery(b)
      case Some(g: GcsSource) =>
        previewGcs(g)
      case Some(x: S3Source) =>
        previewS3(x)
      case Some(f: SnowflakeSource) =>
        previewSnowflake(f)
      case Some(w: WebhookSource) =>
        previewWebhook(w, user)
      case Some(t: TwitchSource) =>
        previewTwitch(t)
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("preview is only supported for rest_api, sql, bigquery, gcs, s3, webhook, twitch and snowflake sources via this endpoint")))
    }

  /** HEL-587 D7: a `gcs` or `s3` preview, which names the object a newest read picked. `preview` above has checked the caller owns the source. */
  private[sources] def objectPreview(outcome: FetchOutcome): PreviewSourceResponse =
    PreviewSourceResponse(outcome.rows, Vector.empty, outcome.newestObject.map(o => NewestObjectResponse(o.key, o.writtenAt.toString)))

  private def previewSql(source: SqlSource, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] =
    SqlConnectorDriver.executePooled(source, maxRows = 10, sqlResolveHost, sqlIsBlocked, claim = sqlRowsClaim).map {
      case Left(err) =>
        // HEL-311: `err` is already a generic, curated category message
        // (SqlConnectorDriver logs the raw JDBC cause server-side) — pass through
        // as-is rather than double-wrapping with a redundant prefix.
        Left(SourceReadRefusal.connectorFailure(err))
      case Right(rows) =>
        // HEL-904: companion-type computed fields are retired (ticket.md item 8 — "the
        // computed_fields concept is deleted"); preview no longer evaluates them.
        Right(PreviewSourceResponse(SqlConnectorDriver.toRows(rows), Vector.empty))
    }

  private def previewRest(source: RestSource, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] =
    // HEL-1012 D5: the head of rows is extracted INSIDE the large-read permit (`fetchExtract`), so the full body and parsed document are
    // released only once the 10 displayed rows exist. HEL-311: a `Left` is already a curated category message, passed through as-is.
    // HEL-2285: these are the rows schema detection reads of the same reply, so the columns are its columns and no further request is made.
    connector.fetchExtract(source.config, ConnectorResolveContext.Owned(user))(json => connector.rowsForConfig(json, source.config).flatMap(ObjectPreviewRows(_, PreviewRows))).map {
      case Left(err)   => Left(SourceReadRefusal.namedConnectorFailure(err, source.name)) // HEL-1961: a limit message names the source
      case Right(rows) => Right(PreviewSourceResponse(rows, Vector.empty))
    }

  private[sources] def toInferredSchema(schema: InferredSchema): InferredSchemaResponse = {
    val fields = schema.fields.map(f =>
      InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)
    ).toVector
    InferredSchemaResponse(fields, pagingNotice = RestPagination.noticeFor(schema.looksPaged), readNotice = schema.readNotice)
  }
}

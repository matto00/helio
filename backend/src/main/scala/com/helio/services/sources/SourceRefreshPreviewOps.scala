package com.helio.services.sources

import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.domain.connectors.{ConnectorResolveContext, FetchOutcome, RestPagination, SchemaUnit, SqlConnectorDriver}
import com.helio.domain.engine.JsonFlattener
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.api.protocols.sources.{InferredFieldResponse, InferredSchemaResponse, NewestObjectResponse, PreviewSourceResponse}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import spray.json._

import java.time.Instant

import scala.concurrent.Future

private[sources] trait SourceRefreshPreviewOps { self: SourceService =>

  /** HEL-904 (design.md line 92): returns the refreshed `DataSource` itself (its
   *  `inferredSchema` column now carries the re-inferred fields) rather than a
   *  companion `DataType` — there is no companion type anymore. */
  def refresh(sourceId: DataSourceId, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, DataSource]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("DataSource not found")))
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

  private def refreshSql(source: SqlSource, user: AuthenticatedUser): Future[Either[ServiceError, DataSource]] =
    SqlConnectorDriver.inferSchemaPooled(source, sqlResolveHost, sqlIsBlocked, claim = sqlRowsClaim).flatMap {
      case Left(err) =>
        // HEL-311: `err` is already a generic, curated category message
        // (SqlConnectorDriver logs the raw JDBC cause server-side) — pass through
        // as-is rather than double-wrapping with a redundant prefix.
        Future.successful(Left(SourceReadRefusal.connectorFailure(err)))
      case Right(schema) =>
        val now = Instant.now()
        upsertInferredSchema(source, schema, now, user).map {
          case Some(ds) => Right(ds)
          case None     => Left(ServiceError.NotFound("Data source not found"))
        }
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
        unit.saving(fields.size, fields.iterator.map(_.name.length.toLong).sum)(dataSourceRepo.upsertInferredSchema(source.id, fields, now, user)).map {
          case Left(busy)       => Left(SourceReadRefusal.connectorFailure(busy))
          case Right(Some(ds))  => Right(ds)
          case Right(None)      => Left(ServiceError.NotFound("Data source not found"))
        }
    }

  def preview(sourceId: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, PreviewSourceResponse]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("DataSource not found")))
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
        previewWebhook(w)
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
    connector.fetchExtract(source.config, ConnectorResolveContext.Owned(user))(json => connector.rowsForConfig(json, source.config).flatMap(previewHead)).map {
      case Left(err)   => Left(SourceReadRefusal.namedConnectorFailure(err, source.name)) // HEL-1961: a limit message names the source
      case Right(rows) => Right(PreviewSourceResponse(rows, Vector.empty))
    }

  /** HEL-599 D5 / HEL-1015 D1/D6: the 10 displayed rows, flattened over the classification of the FULL batch (classifying only the displayed rows
   *  would re-create the three-way divergence with inference, which always classifies over the full batch). A broken `rootSelector` is a `Left`
   *  upstream. Non-object rows pass through unchanged, as in `jsRowToRow`. A batch whose nested names are over the limit is the limit's `Left` (HEL-2205). */
  private def previewHead(jsRows: Vector[JsValue]): Either[String, Vector[JsValue]] =
    JsonFlattener.detectMapPaths(jsRows.collect { case o: JsObject => o }).map { mapPaths =>
      jsRows.take(10).map {
        case obj: JsObject => JsonFlattener.flattenJsObject(obj, mapPaths)
        case other         => other
      }
    }

  /** HEL-904 (design.md line 92): writes the re-inferred schema straight onto the source's own
   *  `inferred_schema` column via `DataSourceRepository.upsertInferredSchema` — there is no
   *  companion `DataType` row to find-or-create anymore. */
  private def upsertInferredSchema(source: DataSource, schema: InferredSchema, now: Instant, user: AuthenticatedUser): Future[Option[DataSource]] =
    dataSourceRepo.upsertInferredSchema(source.id, SchemaInferenceFacade.toSchemaFields(schema), now, user)

  private[sources] def toInferredSchema(schema: InferredSchema): InferredSchemaResponse = {
    val fields = schema.fields.map(f =>
      InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)
    ).toVector
    InferredSchemaResponse(fields, pagingNotice = RestPagination.noticeFor(schema.looksPaged), readNotice = schema.readNotice)
  }
}

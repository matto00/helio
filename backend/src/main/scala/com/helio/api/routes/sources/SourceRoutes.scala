package com.helio.api.routes.sources

import com.helio.api.http.BodyDecodeErrors
import com.helio.api.routes.{SchemaResponse, SchemaShells, ServiceResponse}
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.api.protocols.IdParsing.DataSourceIdSegment
import com.helio.api.protocols.sources.{BigQueryCreateSourceRequest, GcsCreateSourceRequest, S3CreateSourceRequest, TwitchCreateSourceRequest, SnowflakeCreateSourceRequest, WebhookCreateSourceRequest}
import com.helio.domain.connectors.{SchemaUnit, SchemaUnits}
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.services.sources.SourceService
import spray.json._

import scala.concurrent.{ExecutionContextExecutor, Future}
import scala.util.{Failure, Success, Try}

/** Thin HTTP shell for `/api/sources` create.
 *  Dispatches REST vs SQL based on the JSON payload's `type` discriminator;
 *  all logic in [[SourceService]]. */
final class SourceRoutes(
    sourceService: SourceService,
    user: AuthenticatedUser,
    // HEL-2215 D3: where this route gets the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  /** How every create answers (HEL-2240): the column list once, streamed. Only a REST create charges the request's schema unit, which is then held
   *  until the bytes are written (HEL-2215). SQL is handed the unit but opens no schema claim; BigQuery, GCS, S3 and webhook are not handed it. */
  private def answerCreate(create: SchemaUnit => Future[Either[ServiceError, CreateSourceResponse]]): Route =
    schemaHold(schemaUnits, user.id.value) { unit =>
      ServiceResponse.run(create(unit))(resp => SchemaResponse(StatusCodes.Created, SchemaShells.created(resp)))
    }

  /** HEL-2279 D8: an incremental SQL source's state and "start over", owner only. Here, ahead of `SourcePreviewRoutes`, so neither
   *  counts against its source-fetch rate limit: they read and write Helio's own rows only. */
  private val sqlSyncRoutes: Route =
    concat(
      path(DataSourceIdSegment / "sync-state") { id =>
        get(ServiceResponse.run(sourceService.sqlSyncState(id, user))(identity))
      },
      path(DataSourceIdSegment / "stored-rows") { id =>
        delete(ServiceResponse.runNoContent(sourceService.startSqlSourceOver(id, user)))
      }
    )

  val routes: Route =
    pathPrefix("sources") {
      sqlSyncRoutes ~ pathEndOrSingleSlash {
        post {
          entity(as[JsValue]) { json =>
            val typeStr = json.asJsObject.fields.get("type")
              .collect { case JsString(s) => s }
              .getOrElse(DataSourceKind.RestApi)

            if (typeStr == DataSourceKind.BigQuery) {
              // HEL-527: its own dispatch, so a `bigquery` body can never fall through to the REST decode below.
              Try(json.convertTo[BigQueryCreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createBigQuery(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.Gcs) {
              // HEL-564: its own dispatch too; the service checks the `gcsSource` flag before it parses or stores anything.
              Try(json.convertTo[GcsCreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createGcs(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.S3) {
              // HEL-568: its own dispatch too; the service checks the `s3Source` flag before it parses or stores anything.
              Try(json.convertTo[S3CreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createS3(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.Snowflake) {
              // HEL-542: its own dispatch too; the service checks the `snowflakeSource` flag before it parses or stores anything.
              Try(json.convertTo[SnowflakeCreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createSnowflake(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.Webhook) {
              // HEL-604: its own dispatch; the service checks the `webhookSource` flag before anything is stored.
              Try(json.convertTo[WebhookCreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createWebhook(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.Twitch) {
              // HEL-2257: its own dispatch; the service checks the `twitchSource` flag before it stores anything.
              Try(json.convertTo[TwitchCreateSourceRequest]) match {
                case Success(request) => answerCreate(_ => sourceService.createTwitch(request, user))
                case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else if (typeStr == DataSourceKind.Sql) {
              Try(json.convertTo[SqlCreateSourceRequest]) match {
                case Success(request) =>
                  answerCreate(sourceService.createSql(request, user, _))
                case Failure(e) => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            } else {
              Try(json.convertTo[CreateSourceRequest]) match {
                case Success(request) if request.config.connectorId.isEmpty && request.config.url.isDefined =>
                  // HEL-828 design.md Decision 1 (revised): bare-`url` create is retired at
                  // THIS wire boundary (POST /api/sources) only — SourceService.createRest
                  // itself is untouched and still synthesizes an implicit Connector for
                  // internal callers (PipelineProposalService's inline-source resolution,
                  // reachable via the MCP propose/apply-pipeline tools, which never touch this
                  // HTTP route). A direct-to-wire bare-url request is rejected here instead.
                  complete(
                    StatusCodes.BadRequest,
                    ErrorResponse(
                      "connectorId is required — a bare url is no longer accepted on POST /api/sources. Create a Connector first (POST /api/connectors), then pass its id as connectorId."
                    )
                  )
                case Success(request) =>
                  answerCreate(sourceService.createRest(request, user, _))
                case Failure(e) => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
              }
            }
          }
        }
      }
    }
}

package com.helio.api.routes.sources

import com.helio.api.http.{BodyDecodeErrors, RateLimitDirective}
import com.helio.api.routes.{SchemaResponse, SchemaShells, ServiceResponse}
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directive0, Directives}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.api.protocols.IdParsing.DataSourceIdSegment
import com.helio.api.protocols.sources.{BigQueryInferRequest, GcsInferRequest, S3InferRequest, SnowflakeInferRequest}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model._
import com.helio.services.sources.{SourceService, SourceWebhookOps}
import spray.json._

import scala.concurrent.ExecutionContextExecutor
import scala.util.{Failure, Success, Try}

/** Thin HTTP shell for `/api/sources/infer|test|:id/preview|:id/refresh` for the
 *  REST + SQL surface. All logic in [[SourceService]].
 *
 *  `rateLimitDirective`/`rateLimitPerWindow` (HEL-505 design.md Decision 6, both nullable/`0`-
 *  defaulted so every pre-existing fixture that constructs this class positionally keeps
 *  compiling): the tighter per-user source-fetch limit is applied INSIDE `pathPrefix("sources")`
 *  -- after that prefix has already matched -- never wrapped externally around this whole
 *  `.routes` value. An external wrap would run the rate-limit check (and consume budget) for
 *  EVERY request reaching that point in `ApiRoutes`'s outer `concat`, including ones this class's
 *  own `pathPrefix` ultimately rejects (e.g. `/api/pipelines/...` falling through toward
 *  `PipelineRoutes`), since a Pekko directive runs before the inner route's own match/reject is
 *  known -- caught by this ticket's own route-level test after an external-wrap first attempt
 *  made `analyze` (never intentionally wrapped) start 429ing too. */
final class SourcePreviewRoutes(
    sourceService: SourceService,
    user: AuthenticatedUser,
    rateLimitDirective: RateLimitDirective = null,
    rateLimitPerWindow: Int = 0,
    // HEL-2215 D3: where this route gets the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  private def rateLimited: Directive0 =
    if (rateLimitDirective != null) rateLimitDirective.rateLimit(rateLimitPerWindow) else pass

  val routes: Route =
    pathPrefix("sources") {
      rateLimited {
      concat(
        path("infer") {
          post {
            entity(as[JsValue]) { json =>
              val typeStr = json.asJsObject.fields.get("type")
                .collect { case JsString(s) => s }
                .getOrElse(DataSourceKind.RestApi)

              if (typeStr == DataSourceKind.Webhook) {
                complete(StatusCodes.BadRequest, ErrorResponse(SourceWebhookOps.NothingToFetch))
              } else if (typeStr == DataSourceKind.BigQuery) {
                Try(json.convertTo[BigQueryInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.inferBigQuery(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Gcs) {
                Try(json.convertTo[GcsInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.inferGcs(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.S3) {
                Try(json.convertTo[S3InferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.inferS3(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Twitch) {
                // HEL-2257: fixed columns, so a `403` while off and a `400` while on; nothing is decoded or read.
                ServiceResponse.run(sourceService.refuseTwitchProbe[JsValue](user))(identity)
              } else if (typeStr == DataSourceKind.Snowflake) {
                Try(json.convertTo[SnowflakeInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.inferSnowflake(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Sql) {
                Try(json.convertTo[SqlInferRequest]) match {
                  case Success(request) =>
                    ServiceResponse.run(sourceService.inferSql(request))(identity)
                  case Failure(e) =>
                    complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else {
                Try(json.convertTo[RestApiConfigPayload]) match {
                  case Success(payload) =>
                    // HEL-2215 D4: the column list is streamed from the response and the unit is held until its bytes are written.
                    schemaHold(schemaUnits, user.id.value) { unit =>
                      ServiceResponse.run(sourceService.inferRest(payload, user, unit))(r => SchemaResponse(StatusCodes.OK, SchemaShells.inferred(r)))
                    }
                  case Failure(e) =>
                    complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              }
            }
          }
        },
        path("test") {
          post {
            entity(as[JsValue]) { json =>
              val typeStr = json.asJsObject.fields.get("type")
                .collect { case JsString(s) => s }
                .getOrElse(DataSourceKind.RestApi)

              if (typeStr == DataSourceKind.Webhook) {
                complete(StatusCodes.BadRequest, ErrorResponse(SourceWebhookOps.NothingToFetch))
              } else if (typeStr == DataSourceKind.BigQuery) {
                Try(json.convertTo[BigQueryInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.testBigQuery(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Gcs) {
                Try(json.convertTo[GcsInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.testGcs(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.S3) {
                Try(json.convertTo[S3InferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.testS3(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Twitch) {
                ServiceResponse.run(sourceService.refuseTwitchProbe[JsValue](user))(identity)
              } else if (typeStr == DataSourceKind.Snowflake) {
                Try(json.convertTo[SnowflakeInferRequest]) match {
                  case Success(request) => ServiceResponse.run(sourceService.testSnowflake(request, user))(identity)
                  case Failure(e)       => complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else if (typeStr == DataSourceKind.Sql) {
                Try(json.convertTo[SqlInferRequest]) match {
                  case Success(request) =>
                    ServiceResponse.run(sourceService.testSql(request))(identity)
                  case Failure(e) =>
                    complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              } else {
                Try(json.convertTo[RestApiConfigPayload]) match {
                  case Success(payload) =>
                    ServiceResponse.run(sourceService.testRest(payload, user))(identity)
                  case Failure(e) =>
                    complete(StatusCodes.BadRequest, ErrorResponse(BodyDecodeErrors.clientMessage(e)))
                }
              }
            }
          }
        },
        path(DataSourceIdSegment / "refresh") { id =>
          post {
            // HEL-904: `refresh` now returns the `DataSource` itself (its `inferredSchema`
            // column carries the re-inferred fields) — there is no companion `DataType`.
            // HEL-2215 D4: the source's column list is streamed from the response and the unit is held until its bytes are written.
            schemaHold(schemaUnits, user.id.value) { unit =>
              ServiceResponse.run(sourceService.refresh(id, user, unit))(ds => SchemaResponse(StatusCodes.OK, SchemaShells.source(DataSourceResponse.fromDomain(ds, ds.inferredSchema))))
            }
          }
        },
        path(DataSourceIdSegment / "preview") { id =>
          get {
            ServiceResponse.run(sourceService.preview(id, user))(identity)
          }
        }
      )
      }
    }
}

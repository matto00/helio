package com.helio.api.routes.sources

import com.helio.api.http.{CsvUploadGate, DatasetBody, RateLimitDirective}
import com.helio.api.routes.{SchemaResponse, SchemaShells, ServiceResponse}
import com.helio.api.routes.SchemaHold.schemaHold
import com.helio.domain.connectors.SchemaUnits
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{Multipart, StatusCodes}
import org.apache.pekko.http.scaladsl.server.{Directive0, Directives}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.Sink
import com.helio.api._
import com.helio.api.protocols.IdParsing.DataSourceIdSegment
import com.helio.domain.model._
import com.helio.services.sources.{CsvLimits, DataSourceService, SourceSampleService}
import com.helio.services.ServiceError

import scala.concurrent.ExecutionContextExecutor
import scala.concurrent.duration.DurationInt

/** Thin HTTP shell for `/api/data-sources/:id/refresh|preview|sample` and
 *  `/api/data-sources/infer`. All logic lives in [[DataSourceService]].
 *
 *  `rateLimitDirective`/`rateLimitPerWindow` (HEL-505 design.md Decision 6, both nullable/`0`-
 *  defaulted so every pre-existing fixture keeps compiling): mirrors `SourcePreviewRoutes`'s own
 *  doc -- applied INSIDE `pathPrefix("data-sources")`, never wrapped externally, so an unrelated
 *  request (e.g. `/api/pipelines/...`) that merely reaches this point in `ApiRoutes`'s outer
 *  `concat` before falling through is never charged against this budget. */
final class DataSourcePreviewRoutes(
    dataSourceService: DataSourceService,
    user: AuthenticatedUser,
    rateLimitDirective: RateLimitDirective = null,
    rateLimitPerWindow: Int = 0,
    uploadGate: Option[CsvUploadGate] = None,
    // HEL-1628: null in fixtures that predate the sample endpoint; the route is then simply not mounted.
    sampleService: SourceSampleService = null,
    // HEL-2239: the unit a refresh's previous list is claimed on (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext
  private implicit val mat: Materializer                         = SystemMaterializer(system).materializer

  private val csvGate: CsvUploadGate = uploadGate.getOrElse(new CsvUploadGate(Int.MaxValue))

  private def rateLimited: Directive0 =
    if (rateLimitDirective != null) rateLimitDirective.rateLimit(rateLimitPerWindow) else pass

  val routes: Route =
    pathPrefix("data-sources") {
      rateLimited {
      concat(
        path(DataSourceIdSegment / "refresh") { sourceId =>
          post {
            // Static refresh accepts a payload body; CSV refresh has no body.
            // Try the static unmarshaller first; on rejection fall through to
            // the bodyless CSV path. The service decides what to do based on
            // the source type and whether a body was provided.
            // HEL-2239 D6: the answer carries the list; it is streamed and the unit that holds it is kept until the bytes are written.
            schemaHold(schemaUnits, user.id.value) { unit =>
              def refreshed(payload: Option[StaticDataPayload]) =
                ServiceResponse.run(dataSourceService.refresh(sourceId, payload, user, unit))(ds =>
                  SchemaResponse(StatusCodes.OK, SchemaShells.source(DataSourceResponse.fromDomain(ds, ds.inferredSchema))))
              concat(
                entity(DatasetBody.of[StaticDataPayload])(payload => refreshed(Some(payload))),
                refreshed(None)
              )
            }
          }
        },
        path(DataSourceIdSegment / "preview") { sourceId =>
          get {
            parameter("limit".as[Int].optional) { limitOpt =>
              ServiceResponse.run(dataSourceService.preview(sourceId, limitOpt.getOrElse(10), user))(identity)
            }
          }
        },
        // HEL-1628: inside this class's `rateLimited` scope, so a sample is charged to the same per-user
        // source-fetch bucket as `/preview`. It goes through SourceSampleService, never PipelineRunService, so
        // the pipeline-run guard is not reachable from here.
        path(DataSourceIdSegment / "sample") { sourceId =>
          get {
            // HEL-1648: `pipelineId` is the optional pipeline scope; a bad value is just another 404 in the service.
            // HEL-2288: `load=true` is the user's request to read a source that is billed per read; no effect for others.
            parameters("pipelineId".optional, "load".optional) { (raw, load) =>
              val pipelineId = raw.filter(SourceSampleService.isPlausiblePipelineId).map(PipelineId(_))
              if (sampleService == null) reject
              else ServiceResponse.run(sampleService.sample(sourceId, user, pipelineId, load.contains("true")))(identity)
            }
          }
        },
        path("infer") {
          post {
            csvGate.csvUpload() {
            entity(as[Multipart.FormData]) { formData =>
              val collectedF =
                formData.parts
                  .mapAsync(1)(p => p.entity.toStrict(60.seconds, CsvLimits.entityLimitBytes).map(e => p.name -> e.data))
                  .runWith(Sink.seq)
              onSuccess(collectedF) { parts =>
                val partsMap = parts.toMap
                partsMap.get("file").map(_.toArray) match {
                  case None =>
                    complete(StatusCodes.BadRequest, ErrorResponse("file is required"))
                  case Some(bytes) =>
                    dataSourceService.infer(bytes) match {
                      case Right(resp)                              => complete(resp)
                      case Left(ServiceError.BadRequest(m))         => complete(StatusCodes.BadRequest, ErrorResponse(m))
                      case Left(ServiceError.PayloadTooLarge(m))    => complete(StatusCodes.RequestEntityTooLarge, ErrorResponse(m))
                      case Left(other)                              => complete(StatusCodes.InternalServerError, ErrorResponse(other.message))
                    }
                }
              }
            }
            }
          }
        }
      )
      }
    }
}

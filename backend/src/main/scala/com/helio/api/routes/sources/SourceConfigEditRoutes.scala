package com.helio.api.routes.sources

import com.helio.api._
import com.helio.api.protocols.sources.{PatchDataSourceRequest, SourceConfigEditProtocol}
import com.helio.api.routes.{SchemaResponse, SchemaShells, ServiceResponse, SourceListBody}
import org.apache.pekko.http.scaladsl.marshalling.ToResponseMarshallable
import com.helio.api.routes.SchemaHold.schemaHold
import com.helio.domain.connectors.{SchemaUnits, SqlSyncMessages}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId}
import com.helio.services.ServiceError
import com.helio.services.sources.{DataSourceService, SourceConfigEditService}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1907 (design.md D1/D4): the handler of `PATCH /api/data-sources/:id`, owned by one class so the route that decodes the body is the
 *  route that applies it. `DataSourceRoutes` delegates its PATCH here, so no earlier name-only handler can shadow `config`.
 *
 *  A body with no `config` is the rename it always was: the same service call and the same `DataSourceResponse`. A body with `config` goes
 *  to [[SourceConfigEditService]] and answers the create response shape. */
final class SourceConfigEditRoutes(
    dataSourceService: DataSourceService,
    configEdit:        Option[SourceConfigEditService],
    user:              AuthenticatedUser,
    // HEL-2215 D3: where this route gets the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits:       SchemaUnits = SchemaUnits.production
) extends Directives
    with JsonProtocols {
  import SourceConfigEditProtocol.patchDataSourceRequestFormat

  def patch(sourceId: DataSourceId): Route =
    entity(as[PatchDataSourceRequest]) { req =>
      (req.config, configEdit) match {
        case (None, _) if req.clearStoredRows.contains(true) =>
          ServiceResponse.run(Future.successful[Either[ServiceError, Unit]](Left(ServiceError.BadRequest(SqlSyncMessages.ClearWithoutChange))))(_ => StatusCodes.NoContent)
        case (None, _) =>
          // HEL-2239 D5: the answer carries the list, written as the sources list writes it.
          (schemaHold(schemaUnits, user.id.value) & extractExecutionContext) { (unit, routeExecutor) =>
            implicit val ec: ExecutionContext = routeExecutor
            ServiceResponse.run(dataSourceService.renameWithColumns(sourceId, UpdateDataSourceRequest(req.name), user, unit)) { listing =>
              SourceListBody.held(listing).fold[ToResponseMarshallable](SourceListBody.chunkedOne(listing))(_.head)
            }
          }
        case (Some(_), Some(service)) =>
          // HEL-2215 D4: the response carries the column list (once, HEL-2240); it is streamed and the unit is held until its bytes are written.
          schemaHold(schemaUnits, user.id.value) { unit =>
            ServiceResponse.run(service.patch(sourceId, req, user, unit))(response => SchemaResponse(StatusCodes.OK, SchemaShells.created(response)))
          }
        case (Some(_), None) =>
          ServiceResponse.run(Future.successful[Either[ServiceError, Unit]](Left(ServiceError.BadRequest("config edits are not available"))))(_ => StatusCodes.NoContent)
      }
    }
}

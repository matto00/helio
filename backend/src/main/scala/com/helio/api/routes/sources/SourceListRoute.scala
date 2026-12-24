package com.helio.api.routes.sources

import com.helio.api._
import com.helio.api.routes.{ServiceResponse, SourceListBody}
import com.helio.api.routes.SchemaHold.schemaHold
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model._
import com.helio.services.sources.DataSourceService
import org.apache.pekko.http.scaladsl.marshalling.ToResponseMarshallable
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

import scala.concurrent.ExecutionContext

/** The handler of `GET /api/data-sources`, mounted by [[DataSourceRoutes]]. */
final class SourceListRoute(
    dataSourceService: DataSourceService,
    user:              AuthenticatedUser,
    schemaUnits:       SchemaUnits
)(implicit ec: ExecutionContext)
    extends Directives
    with JsonProtocols {

  val route: Route =
    parameters(
      "offset".as[Int].withDefault(Page.Default.offset),
      "limit".as[Int].withDefault(Page.Default.limit),
      "tag".optional
    ) { (offsetRaw, limitRaw, tag) =>
      if (offsetRaw < 0)
        complete(StatusCodes.BadRequest, ErrorResponse("offset must not be negative"))
      else {
        val page = Page(offset = offsetRaw, limit = math.min(limitRaw, Page.MaxLimit))
        // HEL-2239 D5: a wide page is streamed and the unit is held until its bytes are written; an ordinary one takes none.
        schemaHold(schemaUnits, user.id.value) { unit =>
          ServiceResponse.run(dataSourceService.listWithColumns(user, page, tag, unit)) { listing =>
            SourceListBody.held(listing).fold[ToResponseMarshallable](SourceListBody.chunkedPage(listing, page.offset, page.limit))(items =>
              PagedResult(items, listing.total, page.offset, page.limit))
          }
        }
      }
    }
}

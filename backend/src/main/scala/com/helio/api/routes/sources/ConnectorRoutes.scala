package com.helio.api.routes.sources

import com.helio.domain.connectors.{ConnectorBrandRegistry, ConnectorRegistry}
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.domain.model._

/** Thin HTTP shell for `GET /api/connector-types` (HEL-484; HEL-825 moved this from
 *  `/api/connectors`) and `GET /api/connector-brands` (HEL-2181). No repository or service dependency — it wraps the
 *  static `ConnectorRegistry.all` / `ConnectorBrandRegistry.all` in their wire response types. `user` is unused but kept for signature
 *  parity with every other route class in the authenticated tree (`ApiRoutes.scala` mounts this
 *  alongside `DataSourceRoutes`/`SourceRoutes`, all of which take the authenticated caller even
 *  where per-user filtering doesn't apply). */
final class ConnectorRoutes(user: AuthenticatedUser) extends Directives with JsonProtocols {

  val routes: Route =
    concat(
      pathPrefix("connector-types") {
        pathEndOrSingleSlash {
          get {
            complete(ConnectorRegistry.all.map(ConnectorMetadataResponse.fromDomain))
          }
        }
      },
      // HEL-2181: the picker's tiles; the logo-usage record stays server-side.
      pathPrefix("connector-brands") {
        pathEndOrSingleSlash {
          get {
            complete(ConnectorBrandRegistry.all.map(ConnectorBrandResponse.fromDomain))
          }
        }
      }
    )
}

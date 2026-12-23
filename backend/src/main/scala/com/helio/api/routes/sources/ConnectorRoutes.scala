package com.helio.api.routes.sources

import com.helio.domain.connectors.{ConnectorBrandRegistry, ConnectorRegistry}
import com.helio.services.features.FeatureGate
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.domain.model._

/** Thin HTTP shell for `GET /api/connector-types` (HEL-484; HEL-825 moved this from
 *  `/api/connectors`) and `GET /api/connector-brands` (HEL-2181). No repository or service dependency beyond the feature gate — it wraps the
 *  static `ConnectorRegistry.all` / `ConnectorBrandRegistry` in their wire response types. The brand list is filtered for the caller's feature
 *  flags in one place, `ConnectorBrandRegistry.visible` (HEL-2216 D8); `connector-types` never lists a flagged brand and is unchanged. */
final class ConnectorRoutes(user: AuthenticatedUser, featureGate: FeatureGate) extends Directives with JsonProtocols {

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
            onSuccess(featureGate.evaluatorFor(user.id)) { isOn =>
              complete(ConnectorBrandRegistry.visible(isOn).map(ConnectorBrandResponse.fromDomain))
            }
          }
        }
      }
    )
}

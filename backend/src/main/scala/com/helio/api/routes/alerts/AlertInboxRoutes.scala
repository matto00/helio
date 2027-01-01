package com.helio.api.routes.alerts

import com.helio.api.JsonProtocols
import com.helio.api.protocols.alerts._
import com.helio.api.routes.ServiceResponse
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.alerts.AlertInboxService
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

/** Thin HTTP shell for `/api/alert-inbox`. All logic in [[AlertInboxService]]. A prefix of its own, because
 *  `/api/alerts/:id` would take `inbox` as an id. */
final class AlertInboxRoutes(service: AlertInboxService, user: AuthenticatedUser) extends Directives with JsonProtocols {

  val routes: Route =
    pathPrefix("alert-inbox") {
      concat(
        pathEndOrSingleSlash {
          get {
            parameter("before".optional) { before =>
              ServiceResponse.run(service.list(user, before))(AlertInboxListResponse.fromDomain)
            }
          }
        },
        path("status") {
          get {
            parameter("since".optional) { since =>
              ServiceResponse.run(service.status(user, since))(AlertInboxStatusResponse.fromDomain)
            }
          }
        },
        path("announce") {
          post {
            entity(as[AlertInboxAnnounceRequest]) { request =>
              ServiceResponse.run(service.announce(user, request.since))(AlertInboxAnnounceResponse.fromDomain)
            }
          }
        },
        path("read-all") {
          post {
            entity(as[AlertInboxReadAllRequest]) { request =>
              ServiceResponse.run(service.readAll(user, request.upTo))(AlertInboxStatusResponse.fromDomain)
            }
          }
        },
        path(Segment / "read") { eventId =>
          post {
            ServiceResponse.run(service.markRead(user, eventId))(AlertInboxStatusResponse.fromDomain)
          }
        },
        path(Segment / "dismiss") { eventId =>
          post {
            ServiceResponse.run(service.dismiss(user, eventId))(AlertInboxStatusResponse.fromDomain)
          }
        }
      )
    }
}

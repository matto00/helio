package com.helio.api.routes.alerts

import com.helio.domain.model.AuthenticatedUser
import com.helio.services.alerts.{AlertEventService, AlertInboxService, AlertRuleService}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

/** The three alert route families, mounted together. The inbox needs no optional repository. */
final class AlertRouteGroup(
    alertRuleService: Option[AlertRuleService],
    alertEventService: Option[AlertEventService],
    alertInboxService: AlertInboxService
)(implicit system: ActorSystem[_])
    extends Directives {

  def routes(user: AuthenticatedUser): Route =
    concat(
      alertRuleService.fold(reject: Route)(svc => new AlertRuleRoutes(svc, user).routes),
      alertEventService.fold(reject: Route)(svc => new AlertEventRoutes(svc, user).routes),
      new AlertInboxRoutes(alertInboxService, user).routes
    )
}

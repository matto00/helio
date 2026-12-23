package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.AuthenticatedUser
import com.helio.api.routes.ask.AskRoutes
import com.helio.api.routes.patchsets.RefinementRoutes
import com.helio.api.routes.proposals.DashboardAuthoringRoutes
import com.helio.api.routes.assistant.{AssistantConversationRoutes, AssistantModelRoutes, AssistantProposalOutcomeRoutes}
import com.helio.infrastructure.persistence.auth.UserPreferenceRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.services.assistant.{AssistantProposalOutcomeService, ProposalApplyHooks}
import scala.concurrent.ExecutionContextExecutor
import scala.concurrent.duration.FiniteDuration

/** HEL-2043: the assistant's three route families (conversations, proposal outcomes, models) and the outcome service they share,
 *  moved out of `ApiRoutesTree` unchanged (the same classes, the same arguments, the same order) so the tree stays under the file
 *  budget. `ApiRoutesTree` mounts `routes(authenticatedUser)` where the three used to be listed. */
private[api] final class AssistantRouteGroup(
    pipelines: ApiRoutesPipelineWiring,
    services: ApiRoutesServiceWiring,
    dashboardRepo: DashboardRepository,
    pipelineRepo: PipelineRepository,
    userPreferenceRepo: UserPreferenceRepository,
    converseRequestTimeout: FiniteDuration,
    proposalApplyHooks: ProposalApplyHooks,
    schemaUnits: SchemaUnits
)(implicit system: ActorSystem[_])
    extends Directives {

  import pipelines._
  import services._

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private val assistantProposalOutcomeService = AssistantProposalOutcomeService.wired(
    assistantConversationService, assistantProposalOutcomeRepo, proposalService, pipelineProposalService,
    combinedProposalService, patchSetApplyService, dashboardRepo, pipelineRepo, proposalApplyHooks, schemaUnits
  )

  def routes(authenticatedUser: AuthenticatedUser): Route =
    concat(
      // HEL-663: /api/assistant-conversations. HEL-665 (reopened composer ticket)
      // design.md D3/D4: assistantServiceOpt is passed in as an independently
      // nullable dependency — only the POST /:id/converse route checks it and
      // degrades to its own 503 when it's None.
      new AssistantConversationRoutes(
        assistantConversationService, assistantServiceOpt, chatAccessService, authenticatedUser,
        assistantModelPolicy, userId => userPreferenceRepo.getPreferences(userId).map(_.assistantModel),
        converseRequestTimeout, corsSettings, assistantProposalOutcomeService.outcomes(_, _)
      ).routes,
      new AssistantProposalOutcomeRoutes(assistantProposalOutcomeService, chatAccessService, authenticatedUser).routes,
      new AssistantModelRoutes(
        assistantModelPolicy, chatAccessService, authenticatedUser,
        userId => userPreferenceRepo.getPreferences(userId).map(_.assistantModel)
      ).routes
    )

  /** Dashboard authoring, ask-the-data and refinement: the three routes that follow the workspace routes in the tree. */
  def authoringRoutes(authenticatedUser: AuthenticatedUser): Route =
    concat(
      // HEL-392: mounted UNCONDITIONALLY (unlike the `.fold(reject)`-gated route
      // families above) — a missing ANTHROPIC_API_KEY must degrade this specific
      // route to a clean 503, not a bare 404 that looks like the path doesn't exist
      // (task 4.2). DashboardAuthoringRoutes itself handles the `None` case.
      new DashboardAuthoringRoutes(dashboardAuthoringServiceOpt, authenticatedUser, Some(chatAccessService)).routes,
      // HEL-1745: mounted UNCONDITIONALLY (a missing key is a 503, not a 404); signed-in dashboard/Output grantees only.
      new AskRoutes(askDataServiceOpt, askAccess, chatAccessService, assistantModelPolicy, authenticatedUser).routes,
      // HEL-411: mounted UNCONDITIONALLY, same reasoning as DashboardAuthoringRoutes
      // above — a missing ANTHROPIC_API_KEY/DbContext must degrade this route to a
      // clean 503, not a bare 404. RefinementRoutes itself handles the `None` case.
      new RefinementRoutes(refinementServiceOpt, authenticatedUser, Some(chatAccessService)).routes
    )
}

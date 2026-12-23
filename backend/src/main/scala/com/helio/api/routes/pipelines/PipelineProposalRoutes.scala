package com.helio.api.routes.pipelines

import com.helio.api.routes.{SchemaResponse, SchemaShells, ServiceResponse}
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
// HEL-383: PipelineProposal isn't re-exported via the `com.helio.api` package
// object yet (HEL-379 added the protocol trait but no route consumed it until
// now) — import directly from its authoritative package.
import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.api.protocols.proposals.ProposalValidateResponse
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.pipelines.PipelineProposalService

import scala.concurrent.ExecutionContextExecutor

/** `POST /api/pipelines/apply-proposal` (HEL-383).
 *
 *  Applies a reviewed pipeline proposal — the atomic apply path for
 *  `PipelineProposal` (HEL-379). Validation + creation + rollback live in
 *  [[PipelineProposalService]], which composes the existing source/pipeline/
 *  run services (no direct DB access, RLS enforced). Mirrors
 *  `DashboardProposalRoutes`'s structure exactly. */
final class PipelineProposalRoutes(
    proposalService: PipelineProposalService,
    user: AuthenticatedUser,
    // HEL-2215 D3: where these routes get the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    pathPrefix("pipelines") {
      // HEL-1638 (D4): the propose-side dry run (see CombinedProposalRoutes for why it has no rate-limit directive of its own).
      path("validate-proposal") {
        post {
          entity(as[PipelineProposal]) { proposal =>
            ServiceResponse.run(schemaUnits.scoped(user.id.value)(unit => proposalService.validate(proposal, user, unit)).map(_.map(_ => ProposalValidateResponse(valid = true)))) {
              response => StatusCodes.OK -> response
            }
          }
        }
      } ~
      path("apply-proposal") {
        post {
          entity(as[PipelineProposal]) { proposal =>
            // HEL-2215 D4c: stays chunked, each source's column list spliced in from its vector; the unit is held until the last chunk is written.
            schemaHold(schemaUnits, user.id.value) { unit =>
              ServiceResponse.run(proposalService.apply(proposal, user, unit)) { response =>
                SchemaResponse.chunked(StatusCodes.Created, SchemaShells.applied(response))
              }
            }
          }
        }
      }
    }
}

package com.helio.api.routes.patchsets

import com.helio.api.routes.ServiceResponse
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.patchsets.PatchSet
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.patchsets.{PatchSetApplyService, PatchSetPreviewService}

import scala.concurrent.ExecutionContextExecutor

/** `POST /api/patch-sets/apply` (HEL-406) + `POST /api/patch-sets/preview`
 *  (HEL-408, design.md D5 — added to this EXISTING file alongside `/apply`,
 *  no new route file).
 *
 *  Applies/previews a reviewed `PatchSet` (HEL-403) — thin route shell,
 *  mirrors `CombinedProposalRoutes.scala`'s structure exactly.
 *  `PatchSetApplyService`/`PatchSetPreviewService` hold all the
 *  pre-validation/forward-apply/rollback (or, for preview, projection)
 *  logic (no direct DB access here, RLS enforced via the same
 *  `AccessChecker`/repo lookups every mutated resource's real route uses).
 *  A NEW top-level `patch-sets` prefix (mirrors `proposals`, HEL-387's D6) —
 *  shares no path space with any existing route. */
final class PatchSetRoutes(
    patchSetApplyService: PatchSetApplyService,
    patchSetPreviewService: PatchSetPreviewService,
    user: AuthenticatedUser,
    // HEL-2215 D3: where these routes get the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    pathPrefix("patch-sets") {
      path("apply") {
        post {
          entity(as[PatchSet]) { patchSet =>
            // HEL-2239 D7: the unit is held until the response, which carries the column lists, is marshalled.
            schemaHold(schemaUnits, user.id.value) { unit =>
              ServiceResponse.run(patchSetApplyService.apply(patchSet, user, unit)) { response =>
                StatusCodes.OK -> response
              }
            }
          }
        }
      } ~
      path("preview") {
        post {
          entity(as[PatchSet]) { patchSet =>
            schemaHold(schemaUnits, user.id.value) { unit =>
              ServiceResponse.run(patchSetPreviewService.preview(patchSet, user, unit)) { response =>
                StatusCodes.OK -> response
              }
            }
          }
        }
      }
    }
}

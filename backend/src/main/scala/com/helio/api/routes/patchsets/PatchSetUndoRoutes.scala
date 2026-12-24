package com.helio.api.routes.patchsets

import com.helio.api.routes.ServiceResponse
import com.helio.api.routes.SchemaHold.schemaHold
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.IdParsing.PatchSetApplicationIdSegment
import com.helio.domain.model.AuthenticatedUser
import com.helio.domain.connectors.SchemaUnits
import com.helio.services.patchsets.PatchSetUndoService

import scala.concurrent.ExecutionContextExecutor

/** `POST /api/patch-sets/:id/undo` (HEL-413 design.md D6) — a NEW route, mounted beside the
 *  existing `PatchSetRoutes` (own file since the id is a `PatchSetApplicationId` path segment,
 *  unlike `apply`/`preview`'s bare `PatchSet`-in-body shape). Thin route shell — all pre-
 *  validation/conflict-check/restore logic lives in `PatchSetUndoService`. */
final class PatchSetUndoRoutes(
    patchSetUndoService: PatchSetUndoService,
    user: AuthenticatedUser,
    // HEL-2239: where this route gets the request's schema unit (production: the shared rows pool); a spec injects its own.
    schemaUnits: SchemaUnits = SchemaUnits.production
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    pathPrefix("patch-sets" / PatchSetApplicationIdSegment / "undo") { applicationId =>
      post {
        // HEL-2239 D7: the unit is held until the response, which carries the column lists, is marshalled.
        schemaHold(schemaUnits, user.id.value) { unit =>
          ServiceResponse.run(patchSetUndoService.undo(applicationId, user, unit)) { response =>
            StatusCodes.OK -> response
          }
        }
      }
    }
}

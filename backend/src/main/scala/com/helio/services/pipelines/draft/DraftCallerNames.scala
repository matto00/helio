package com.helio.services.pipelines.draft

import com.helio.api.protocols.pipelines.DraftSaveRequest
import com.helio.domain.engine.RequestNameLimits
import com.helio.services.ServiceError

/** HEL-2221: the ids and client ids a public draft save names (steps, parents, roots, outputs) are checked once for names that share a hash code,
 *  before any map is keyed by them. An undo restore (`allowExplicitIds`) replays stored ids and never refuses. */
private[draft] object DraftCallerNames {

  /** Each name as sent AND trimmed: the planner keys most of them by their trimmed form (a padded id hashes differently raw), the client-id maps by the raw one.
   *  A name equal to its trim counts once (the check counts distinct strings). */
  def names(req: DraftSaveRequest): Vector[String] = {
    val raw =
      req.steps.flatMap(s => s.id.toVector ++ s.clientId ++ s.parentStepId ++ s.parentClientId ++ s.rootId ++ s.rootClientId) ++
        req.outputs.flatMap(o => o.id.toVector ++ o.clientId ++ o.nodeStepId ++ o.nodeStepClientId ++ o.rootId ++ o.rootClientId) ++
        req.roots.getOrElse(Vector.empty).flatMap(r => r.id.toVector ++ r.clientId ++ r.sourceId)
    raw ++ raw.map(_.trim)
  }

  def check(req: DraftSaveRequest, allowExplicitIds: Boolean): Either[ServiceError, Unit] =
    if (allowExplicitIds) Right(())
    else RequestNameLimits.problem(names(req)).fold[Either[ServiceError, Unit]](Right(()))(m => Left(ServiceError.BadRequest(m)))
}

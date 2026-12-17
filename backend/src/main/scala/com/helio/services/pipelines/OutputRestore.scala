package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.domain.model.{AuthenticatedUser, Output, OutputId}
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineWriteAccessRevoked}
import spray.json.JsObject

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2176 D1a: puts an Output back to journaled prior state (an undo of an Output `update`, and the mid-apply rollback of one).
 *
 *  The stored config is REPLACED, never merged: `OutputService.update` shallow-merges a config patch into the live config, so
 *  a top-level key the apply added would survive a restore written through it. The prior config is normalised once
 *  (`LegacyOutputFormat.normaliseRestored`, V117 then V118) and written verbatim. No validation: restoring stored state is
 *  never refused (HEL-1313 D9). Goes through `updateOwned`, so the RLS owner write and the HEL-1882 owner/editor check apply
 *  and a revoked caller gets NotFound with nothing written. `recorded` runs the `output.update` audit line and the backfill. */
private[pipelines] object OutputRestore {

  def restorePrior(
      outputRepo: OutputRepository,
      id:          OutputId,
      priorName:   String,
      priorConfig: JsObject,
      user:        AuthenticatedUser,
      recorded:    Output => Unit
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, (Output, JsObject)]] =
    outputRepo.findById(id, user).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound("Output not found")))
      case Some(output) =>
        val config = LegacyOutputFormat.normaliseRestored(output.kind, priorConfig)
        outputRepo.updateOwned(id, user, Some(priorName), Some(config)).recover { case PipelineWriteAccessRevoked(_) => None }.flatMap {
          case None => Future.successful(Left(ServiceError.NotFound("Output not found")))
          case Some(updated) =>
            recorded(updated)
            outputRepo.findConfigById(id, user).map(cfg => Right((updated, cfg.getOrElse(JsObject.empty))))
        }
    }
}

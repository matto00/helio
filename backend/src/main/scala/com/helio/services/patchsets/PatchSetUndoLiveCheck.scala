package com.helio.services.patchsets

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.engine.PipelineAnalyzeService
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository.JournaledEdit
import com.helio.services.ServiceError
import com.helio.services.pipelines.{LiveAddition, LiveScheduleGuard}
import spray.json._
import spray.json.DefaultJsonProtocol._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2258 D9: an undo that would put an excluded step or source back on a live pipeline is refused before it changes
 *  anything. An undo restores by re-creating deleted steps and re-writing updated ones; each is judged here. The step
 *  COUNT is judged on the definition the whole undo results in, which also loses the steps the set had created. */
private[patchsets] object PatchSetUndoLiveCheck {

  /** What one edit's undo adds back or switches on again, on `pipelineId`. */
  private final case class Restored(pipelineId: String, addition: LiveAddition)

  def refusal(edits: Vector[JournaledEdit], user: AuthenticatedUser, ctx: PatchSetUndoContext)(implicit ec: ExecutionContext): Future[Option[ServiceError]] = {
    val guard = new LiveScheduleGuard(ctx.pipelineRepo, ctx.pipelineStepRepo, ctx.dataSourceRepo)
    Future.traverse(edits)(restoredBy(_, ctx)).map(_.flatten).flatMap { restored =>
      val byPipeline = restored.groupBy(_.pipelineId).toVector.map { case (pipelineId, all) =>
        val additions = all.map(_.addition)
        pipelineId -> LiveAddition(stepOps = additions.flatMap(_.stepOps), stepSourceIds = additions.flatMap(_.stepSourceIds))
      }
      byPipeline.foldLeft(Future.successful(Option.empty[ServiceError])) { case (found, (pipelineId, addition)) =>
        found.flatMap {
          case Some(err) => Future.successful(Some(err))
          case None =>
            ctx.pipelineRepo.findByIdShared(PipelineId(pipelineId), Some(user)).flatMap {
              case None           => Future.successful(None) // the undo's own checks answer for a pipeline that is gone
              case Some(pipeline) =>
                ctx.pipelineStepRepo.listByPipelineInternal(pipeline.id).flatMap { steps =>
                  val now   = steps.map(s => s.id.value -> s.enabled).toMap
                  val added = enabledCount(afterUndo(pipelineId, now, edits)) - enabledCount(now)
                  guard.check(pipeline, user, addition.copy(addedSteps = added)).map(_.left.toOption)
                }
            }
        }
      }
    }
  }

  private def enabledCount(steps: Map[String, Boolean]): Int = steps.count(_._2)

  /** Step id to enabled, as the undo of `edits` (walked in reverse, as the undo walks them) leaves `pipelineId`. */
  private def afterUndo(pipelineId: String, now: Map[String, Boolean], edits: Vector[JournaledEdit]): Map[String, Boolean] =
    edits.reverse.foldLeft(now) { (steps, edit) =>
      (edit.targetKind, edit.op, edit.priorState) match {
        case ("pipelineStep", "create", _) => edit.newId.fold(steps)(steps - _)
        case ("pipelineStep", "delete", Some(json)) =>
          Prior.read(deletedStep(json)).filter(_.pipelineId == pipelineId).fold(steps)(p => steps.updated(p.id, p.enabled))
        case ("pipelineStep", "update", Some(json)) =>
          Prior.read(json.asJsObject).filter(p => steps.contains(p.id)).fold(steps)(p => steps.updated(p.id, p.enabled))
        case _ => steps
      }
    }

  private def deletedStep(json: JsValue): JsObject = {
    val obj = json.asJsObject
    obj.fields.get("step").filter(_ => obj.fields.contains("boundOutputs")).getOrElse(json).asJsObject
  }

  private def restoredBy(edit: JournaledEdit, ctx: PatchSetUndoContext)(implicit ec: ExecutionContext): Future[Option[Restored]] =
    (edit.targetKind, edit.op, edit.priorState) match {
      case ("pipelineStep", "delete", Some(json)) =>
        Future.successful(Prior.read(deletedStep(json)).filter(_.enabled).map(p =>
          Restored(p.pipelineId, LiveAddition(stepOps = Seq(p.kind), stepSourceIds = p.source.toSeq))
        ))
      case ("pipelineStep", "update", Some(json)) =>
        Prior.read(json.asJsObject).filter(_.enabled).fold(Future.successful(Option.empty[Restored])) { prior =>
          ctx.pipelineStepRepo.findByIdInternal(PipelineStepId(prior.id)).map(_.map { live =>
            val enabling   = !live.enabled
            val liveSource = PipelineAnalyzeService.secondarySourceIdOf(live.kind, PipelineStepConfigCodec.encode(live))
            Restored(prior.pipelineId, LiveAddition(
              stepOps = if (enabling) Seq(prior.kind) else Nil,
              stepSourceIds = (if (enabling) prior.source else prior.source.filterNot(liveSource.contains)).toSeq
            ))
          })
        }
      case _ => Future.successful(None)
    }

  /** The fields of a journaled `PipelineStepResponse` the rules need. */
  private final case class Prior(id: String, pipelineId: String, kind: String, enabled: Boolean, source: Option[String])

  private object Prior {
    def read(step: JsObject): Option[Prior] =
      for {
        id         <- step.fields.get("id").map(_.convertTo[String])
        pipelineId <- step.fields.get("pipelineId").map(_.convertTo[String])
        kind       <- step.fields.get("type").map(_.convertTo[String])
      } yield Prior(
        id, pipelineId, kind,
        enabled = step.fields.get("enabled").forall(_.convertTo[Boolean]),
        source = step.fields.get("config").flatMap(c => PipelineAnalyzeService.secondarySourceIdOf(kind, c.compactPrint))
      )
  }
}

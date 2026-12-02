package com.helio.services.pipelines.draft

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository.PipelineStepRow
import com.helio.services.ServiceError
import com.helio.services.pipelines.{PipelineCreatePreflight, StepConfigWritePolicy}
import spray.json._

import scala.util.{Failure, Success, Try}

/** The step-config half of [[DraftDiff.plan]] (split out of it, HEL-1766): the stored `config` text each step would have,
 *  and the parsed-JSON comparison that decides whether a config changed. */
private[draft] object DraftStepConfigs {

  private def bad(message: String): Left[ServiceError, Nothing] = Left(ServiceError.BadRequest(message))

  /** The stored `config` text each step would have: validated (strict, then decode) and lane clientIds rewritten to real ids,
   *  then encoded. A surviving step whose draft config is the stored config is not re-validated (an unchanged legacy config
   *  must still save), but any step whose config differs, and every new step, is. `restoring` (draft-save undo, HEL-1766)
   *  writes back previously stored configs, so it applies [[StepConfigWritePolicy.RestorePriorStored]]. */
  def normalize(
      steps: Vector[DraftDiff.Resolved],
      curSteps: Map[String, PipelineStepRow],
      clientIds: Map[String, String],
      restoring: Boolean
  ): Either[ServiceError, Map[String, String]] = {
    val policy = if (restoring) StepConfigWritePolicy.RestorePriorStored else StepConfigWritePolicy.ClientWrite
    steps.foldLeft[Either[ServiceError, Vector[(String, String)]]](Right(Vector.empty)) { (acc, r) =>
      acc.flatMap { done =>
        val rawDraft = r.req.config.compactPrint
        val one: Either[ServiceError, (String, String)] = curSteps.get(r.id) match {
          case Some(cur) if !r.created && cur.op != r.req.`type` =>
            bad(s"Step '${r.key}': cannot change type from '${cur.op}' to '${r.req.`type`}'; remove it and add a new step")
          case Some(cur) if !r.created && sameConfig(cur.config, rawDraft) =>
            Right(r.id -> cur.config)
          case Some(cur) if !r.created =>
            validatedConfig(r, rawDraft, clientIds, policy).map { encoded =>
              // Semantically unchanged (the stored text is an older encoding of the same typed config): keep the stored text.
              val storedAgain = PipelineStepConfigCodec.decode(cur.op, cur.config).toOption.flatMap(c => Try(PipelineStepConfigCodec.encodeConfig(c)).toOption)
              r.id -> (if (storedAgain.exists(sameConfig(_, encoded))) cur.config else encoded)
            }
          case _ => validatedConfig(r, rawDraft, clientIds, policy).map(r.id -> _)
        }
        one.map(done :+ _)
      }
    }.map(_.toMap)
  }

  private def validatedConfig(r: DraftDiff.Resolved, raw: String, clientIds: Map[String, String], policy: StepConfigWritePolicy): Either[ServiceError, String] =
    StepConfigWritePolicy.problem(policy, r.req.`type`, raw) match {
      case Some(problem) => bad(s"Step '${r.key}': $problem")
      case None =>
        PipelineStepConfigCodec.decode(r.req.`type`, raw) match {
          case Failure(_) => bad(s"Step '${r.key}': Invalid '${r.req.`type`}' config")
          case Success(typed) =>
            PipelineCreatePreflight.rewriteLaneClientId(typed, id => clientIds.get(id).orElse(Some(id))).left.map(unresolved =>
              ServiceError.BadRequest(s"Step '${r.key}': lane reference '$unresolved' does not resolve"): ServiceError
            ).flatMap(rewritten => Try(PipelineStepConfigCodec.encodeConfig(rewritten)).toEither.left.map(_ =>
              ServiceError.BadRequest(s"Step '${r.key}': Invalid '${r.req.`type`}' config"): ServiceError
            ))
        }
    }

  /** Parsed raw JSON equality (never a tolerant decode/re-encode first, which would equate a flat filter with an empty one). */
  def sameConfig(storedOrEncoded: String, other: String): Boolean =
    (Try(storedOrEncoded.parseJson), Try(other.parseJson)) match {
      case (Success(a), Success(b)) => a == b
      case _                        => storedOrEncoded == other
    }
}

package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalStepRequest, PipelineProposal, PipelineProposalSource}
import com.helio.domain.engine.RequestNameLimits
import com.helio.services.ServiceError
import spray.json._

/** HEL-2221: the client ids of a proposal are caller-chosen and are keyed into hashed sets and maps by the validate, apply and analyze paths, so
 *  more than 8 of them sharing a hash code is refused (400, like a duplicate client id) before any such collection is built. */
private[pipelines] object ProposalClientIds {

  private def refusal(problem: Option[String]): Either[ServiceError, Unit] =
    problem.fold[Either[ServiceError, Unit]](Right(()))(m => Left(ServiceError.BadRequest(m)))

  def check(steps: Vector[CreatePipelineTransactionalStepRequest], roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] =
    refusal(RequestNameLimits.problem(steps.map(_.clientId) ++ roots.flatMap(_.clientId)))

  /** `analyze-proposal` never runs `validateStructure` or `validateStatic`, so it checks here what its sibling paths check: the client ids, and ONE union of
   *  every inline static root's column names and every step config's object keys and string leaves (column names and config names feed the same schema). */
  def checkAnalyze(proposal: PipelineProposal): Either[ServiceError, Unit] =
    check(proposal.steps, proposal.roots).flatMap { _ =>
      val columns = proposal.roots.flatMap(_.staticConfig).flatMap(_.columns.map(c => JsString(c.name): JsValue))
      refusal(RequestNameLimits.jsonProblem(JsArray(columns ++ proposal.steps.map(_.config))))
    }
}

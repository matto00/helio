package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, OutputAnalyzeResponse}
import com.helio.domain.engine.{PipelineAnalyzeService, SchemaField}
import com.helio.domain.model.OutputKind
import com.helio.services.ServiceError
import spray.json.JsObject

/** Each proposed Output's `fieldMapping` check of a dry-analyze. Split out of `PipelineProposalAnalyze` (HEL-2239). */
private[pipelines] final class ProposalOutputAnalyses(support: PipelineServiceSupport) {

  import support.{outputAddress, validateOutputFieldMapping}

  /** HEL-914 task 6b.4a: every proposed Output's fieldMapping is validated grounded at that
   *  Output's OWN node -- a step-bound Output against `projections`' `outputSchema` (which,
   *  for a rejoin/`join`-kind node, `PipelineAnalyzeService.analyzeNodes` already derives from
   *  BOTH incoming lanes, not just the parent lane -- reused here verbatim, never re-derived);
   *  a root-bound Output against that root's own schema, resolved the same
   *  `nodeStepClientId`-absent/`rootClientId`-present/single-root-implicit rules
   *  `resolveOutputRootIndex` enforces for the real (persisting) create path -- kept as a
   *  parallel, proposal-scoped resolver here since `resolveOutputRootIndex` operates over
   *  `CreatePipelineRootRequest`, not `PipelineProposalSource`. */
  def apply(
      outputs:       Vector[CreatePipelineTransactionalOutputRequest],
      steps:         Vector[CreatePipelineTransactionalStepRequest],
      rootKeys:      Vector[String],
      schemasByRoot: Map[String, Vector[SchemaField]],
      projections:   Map[String, PipelineAnalyzeService.AnalyzedStep]
  ): Either[ServiceError, Vector[OutputAnalyzeResponse]] = {
    val stepClientIds = steps.map(_.clientId).toSet
    outputs.zipWithIndex.foldLeft[Either[ServiceError, Vector[OutputAnalyzeResponse]]](Right(Vector.empty)) {
      case (Left(err), _) => Left(err)
      case (Right(acc), (output, idx)) =>
        one(output, idx, stepClientIds, rootKeys, schemasByRoot, projections).map(acc :+ _)
    }
  }

  private def one(
      output:        CreatePipelineTransactionalOutputRequest,
      idx:           Int,
      stepClientIds: Set[String],
      rootKeys:      Vector[String],
      schemasByRoot: Map[String, Vector[SchemaField]],
      projections:   Map[String, PipelineAnalyzeService.AnalyzedStep]
  ): Either[ServiceError, OutputAnalyzeResponse] = {
    val address = outputAddress(idx)
    output.nodeStepClientId match {
      case Some(clientId) if !stepClientIds.contains(clientId) =>
        Left(ServiceError.BadRequest(
          s"$address: references unresolvable nodeStepClientId '$clientId' -- it must be a step's clientId in this same request"
        ))
      case nodeClientIdOpt =>
        OutputKind.fromString(output.kind) match {
          case Left(msg) => Left(ServiceError.BadRequest(msg))
          case Right(kind) =>
            nodeSchema(output, idx, nodeClientIdOpt, rootKeys, schemasByRoot, projections).map { schema =>
              val config = output.config.getOrElse(JsObject.empty)
              val validationError = validateOutputFieldMapping(kind, config, schema) match {
                case Left(err) => Some(err.message)
                case Right(()) => None
              }
              OutputAnalyzeResponse(output.name, output.kind, validationError)
            }
        }
    }
  }

  /** Mirrors `resolveOutputRootIndex`'s mutual-exclusion/single-root-implicit rules, but resolves
   *  directly to that root's SCHEMA (never an index into a `CreatePipelineRootRequest` vector,
   *  which a proposal's `roots` -- `PipelineProposalSource` -- is not). */
  private def nodeSchema(
      output:          CreatePipelineTransactionalOutputRequest,
      idx:             Int,
      nodeClientIdOpt: Option[String],
      rootKeys:        Vector[String],
      schemasByRoot:   Map[String, Vector[SchemaField]],
      projections:     Map[String, PipelineAnalyzeService.AnalyzedStep]
  ): Either[ServiceError, Vector[SchemaField]] = {
    val address = outputAddress(idx)
    nodeClientIdOpt match {
      case Some(clientId) =>
        if (output.rootClientId.isDefined)
          Left(ServiceError.BadRequest(
            s"$address: names both nodeStepClientId and rootClientId -- a step-bound Output's root is implied by its step"
          ))
        else
          Right(projections.get(clientId).map(_.outputSchema).getOrElse(Vector.empty))
      case None =>
        output.rootClientId match {
          case Some(rcid) =>
            rootKeys.indexOf(rcid) match {
              case -1  => Left(ServiceError.BadRequest(s"$address: references unresolvable rootClientId '$rcid'"))
              case idx => Right(schemasByRoot.getOrElse(rootKeys(idx), Vector.empty))
            }
          case None =>
            if (rootKeys.size > 1)
              Left(ServiceError.BadRequest(
                s"$address: is root-bound with no rootClientId, and this request names ${rootKeys.size} roots -- name one explicitly"
              ))
            else
              Right(schemasByRoot.getOrElse(rootKeys.head, Vector.empty))
        }
    }
  }
}

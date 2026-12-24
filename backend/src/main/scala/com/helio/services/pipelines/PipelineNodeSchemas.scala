package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{PipelineAnalyzeService, SchemaField}
import com.helio.domain.model.{PipelineId, PipelineStepId, UserId}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.ServiceError
import com.helio.services.sources.{HeldColumns, StoredSchemaLists, StoredSchemaRef}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1639 D2: the schema a SAVED pipeline node projects, for checking an Output's `fieldMapping` before the Output
 *  exists. It runs the same symbolic walk analyze runs (`PipelineAnalyzeService.analyzeNodes`) over ALL saved steps with
 *  their `enabled` flag, so a disabled step is transparent exactly as analyze treats it (it deliberately does NOT copy
 *  `PipelineNodeReads.schemaAt`, which drops disabled steps). Root and secondary source schemas are read
 *  with the pipeline OWNER's view (the HEL-1516 precedent), so an editor who does not own a source is never told a
 *  column is missing that the owner can see.
 *
 *  HEL-2239: the lists are only looked at, so a claim for them is this check's own and ends with it: several checks in one patch set do not add up. */
private[services] object PipelineNodeSchemas {

  /** A `BadRequest` when `nodeStepId` is not a step of `pipelineId`, or the walk cannot reach it. `unit` is the request's. */
  def schemaAtNode(
      pipelineId: PipelineId,
      ownerId: UserId,
      nodeStepId: PipelineStepId,
      pipelineRepo: PipelineRepository,
      pipelineStepRepo: PipelineStepRepository,
      dataSourceRepo: DataSourceRepository,
      unit: SchemaUnit,
      // HEL-2239 D7: the lists the same patch set already holds, used as they are.
      held: HeldColumns = HeldColumns.Empty
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, Vector[SchemaField]]] =
    pipelineStepRepo.listByPipelineInternal(pipelineId).flatMap { steps =>
      if (!steps.exists(_.id == nodeStepId))
        Future.successful(Left(ServiceError.BadRequest(s"nodeStepId '${nodeStepId.value}' is not a step of pipeline ${pipelineId.value}")))
      else
        for {
          roots        <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
          rootIdOfStep <- pipelineStepRepo.rootIdsOf(pipelineId)
          scope         = SchemaScope.OwnedBy(ownerId)
          secondaryIds  = PipelineStepOwnership.secondarySourceIds(steps.map(s => s.kind -> PipelineStepConfigCodec.encode(s)))
          refs          = roots.map { case (_, dsId) => StoredSchemaRef(dsId, scope) } ++ secondaryIds.map(StoredSchemaRef(_, scope))
          projected    <- new StoredSchemaLists(dataSourceRepo).withLists(refs, unit, held) { lookup =>
                            val rootSchemas = roots.map { case (rootId, dsId) => rootId.value -> lookup.get(dsId, scope).getOrElse(Vector.empty[SchemaField]) }.toMap
                            val secondary   = secondaryIds.flatMap(id => lookup.get(id, scope).filter(_.nonEmpty).map(id.value -> _)).toMap
                            val inputs = steps.map { s =>
                              PipelineAnalyzeService.NodeStepInput(
                                id = s.id.value, parentStepId = s.parentStepId.map(_.value), position = s.position, op = s.kind,
                                config = PipelineStepConfigCodec.encode(s), rootId = rootIdOfStep.get(s.id).map(_.value), enabled = s.enabled
                              )
                            }
                            val outputSchema = PipelineAnalyzeService.analyzeNodes(inputs, rootSchemas, secondary).get(nodeStepId.value).map(_.outputSchema)
                            Future.successful(outputSchema.toRight(ServiceError.BadRequest(s"could not resolve the schema at step '${nodeStepId.value}'")))
                          }
        } yield projected
    }
}

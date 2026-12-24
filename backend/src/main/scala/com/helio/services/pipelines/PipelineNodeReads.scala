package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.api.protocols.pipelines.{ExpressionValidationResponse, NodeCapabilitiesResponse}
import com.helio.api.protocols.pipelines.PipelineLaneTreeNode
import com.helio.api.protocols.panels.{PanelCapabilityColumnResponse, PanelCapabilityResponse}
import com.helio.domain.panels.OutputBindingSpec
import com.helio.domain.model.{AuthenticatedUser, DataFieldType, DataSourceId, Output, OutputKind, PipelineId, PipelineRootId, PipelineStep, PipelineStepId}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{PipelineAnalyzeService, ProjectionMeter, ProjectionRefused, RuntimeGraphPath, SchemaField}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.SourceReadRefusal
import com.helio.services.sources.{StoredSchemaLists, StoredSchemaLookup, StoredSchemaRef}
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineStepRepository}

import scala.concurrent.{ExecutionContext, Future}

/** Per-node reads: the lane tree, node capabilities, expression validation and the `private[services]` batched lookups. Split out of `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineNodeReads(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository,
    outputRepo: OutputRepository
)(implicit ec: ExecutionContext) {

  /** HEL-914 task 6.6 (design.md D5/D6): the compact lane tree `WorkspaceContextService`
   *  embeds per pipeline -- id/parentId/rootId/op/boundOutputIds, no configs, no schemas, no
   *  sample rows. `rootId` reuses `RuntimeGraphPath` (never a second root-resolution walk);
   *  bound Outputs come from the SAME `outputRepo.listByPipelineInternal` fetch
   *  `WorkspaceContextService.buildPipeline` already makes for its representative-Output pick,
   *  so this adds no new query shape to that caller, only a second, cheap in-memory grouping
   *  over already-fetched rows. */
  def laneTree(pipelineId: PipelineId, user: AuthenticatedUser): Future[Either[ServiceError, Vector[PipelineLaneTreeNode]]] =
    pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
      case Some(_) =>
        pipelineStepRepo.listByPipelineInternal(pipelineId).flatMap { allSteps =>
          val outputsF = outputRepo.listByPipelineInternal(pipelineId)
          outputsF.flatMap(outputs => laneTreeGiven(pipelineId, allSteps, outputs)).map(Right(_))
        }
    }

  /** Performance fix (HEL-914, CI diagnosis): the SAME lane-tree computation `laneTree` above
   *  performs, but skipping its ownership check (`findByIdShared`) and its own steps/Outputs
   *  fetches -- for a caller that has ALREADY established ownership and ALREADY fetched both in
   *  the SAME request. `WorkspaceContextService.buildPipeline` is exactly this caller: it already
   *  confirmed ownership via the owner-scoped `listSummaries` call that produced its `summary`,
   *  and it already fetches this pipeline's Outputs for its own `outputsF`. Before this fix,
   *  `buildPipeline`'s per-pipeline cost carried THREE genuinely redundant round trips —
   *  `findByIdShared` (ownership re-check), `outputRepo.listByPipelineInternal` (byte-identical to
   *  `outputsF`), and (via `analyzeF`'s own `pipelineService.analyze` call) a second copy of this
   *  same pipeline's steps — a real N+1 regardless of any test's time budget, not merely a
   *  CI-timeout workaround; the spec's own `beforeEach`-free 32-pipeline fixture just makes it
   *  visible at ~1.4x. `laneTree` (the PUBLIC, ACL-checked entry point) is UNCHANGED for every
   *  other caller — this method is deliberately `private[services]`, named to state exactly what
   *  it assumes (steps/outputs GIVEN, not re-derived) rather than accepting a bare boolean that
   *  would silently invite a future caller to skip the ACL check without having actually done
   *  one (design.md's HEL-384 near-miss is the precedent this naming exists to avoid repeating). */
  private[services] def laneTreeGiven(
      pipelineId: PipelineId,
      allSteps: Vector[PipelineStep],
      outputsAlreadyFetchedForThisPipeline: Vector[Output]
  ): Future[Vector[PipelineLaneTreeNode]] = {
    val rootFetch = for {
      rootDataSourceIds <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
      rootIdOfStep      <- pipelineStepRepo.rootIdsOf(pipelineId)
    } yield (rootDataSourceIds.map(_._1.value), rootIdOfStep)

    rootFetch.map { case (rootIds, rootIdOfStep) =>
      laneTreeFromRoots(allSteps, outputsAlreadyFetchedForThisPipeline, rootIds, rootIdOfStep)
    }
  }

  /** Multi-pipeline performance fix (HEL-914 follow-up, production fix -- HEL-865's field report
   *  recorded `GET /api/workspace/context` returning 220,197 characters on a 25-source/
   *  43-pipeline workspace, independent of any test's time budget): the per-pipeline-loop callers
   *  of [[laneTreeGiven]] (`WorkspaceContextService.buildPipeline`, fanned out via
   *  `Future.traverse` in `assemble`) were still issuing `pipelineRepo.listRootDataSourceIdsInternal`
   *  and `pipelineStepRepo.rootIdsOf` ONE PIPELINE AT A TIME -- 2 round trips per pipeline, 2N per
   *  request. This variant takes those two lookups as ALREADY-BATCHED, already-sliced-to-this-
   *  pipeline arguments (see `PipelineRepository.listRootDataSourceIdsInternalBatch` /
   *  `PipelineStepRepository.rootIdsOfBatch`, and `WorkspaceContextService.assemble`'s single
   *  batched fetch across every summary the caller owns), so the DB cost collapses to 2 queries
   *  for the WHOLE request. Pure/in-memory -- no `Future`, no ownership check of its own, mirroring
   *  `laneTreeGiven`'s own "assumes ownership already established by the caller" contract; the only
   *  caller (`WorkspaceContextService.buildPipeline`) derives its batched maps from the SAME
   *  owner-scoped `listSummaries` result that already gates `laneTreeGiven`. */
  /** Thin delegation to `PipelineRepository.listRootDataSourceIdsInternalBatch` -- exists so
   *  `WorkspaceContextService` (which holds a `PipelineService`, not a `PipelineRepository`)
   *  can reach the batched lookup without a new constructor dependency. See that method's own
   *  doc for the privileged/caller-must-already-own-these-ids contract this inherits unchanged. */
  private[services] def listRootDataSourceIdsInternalBatch(
      pipelineIds: Set[PipelineId]
  ): Future[Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]]] =
    pipelineRepo.listRootDataSourceIdsInternalBatch(pipelineIds)

  /** Thin delegation to `PipelineStepRepository.rootIdsOfBatch` -- same rationale as
   *  [[listRootDataSourceIdsInternalBatch]] above. */
  private[services] def rootIdsOfBatch(
      pipelineIds: Set[PipelineId]
  ): Future[Map[PipelineId, Map[PipelineStepId, PipelineRootId]]] =
    pipelineStepRepo.rootIdsOfBatch(pipelineIds)

  /** Thin delegation to `PipelineStepRepository.listByPipelineInternalBatch` -- same rationale as
   *  [[listRootDataSourceIdsInternalBatch]] above. Exists ONLY for `WorkspaceContextService`'s
   *  lane-tree fetch; `analyze` keeps its own separate, unbatched steps fetch unchanged. */
  private[services] def listByPipelineInternalBatch(
      pipelineIds: Set[PipelineId]
  ): Future[Map[PipelineId, Vector[PipelineStep]]] =
    pipelineStepRepo.listByPipelineInternalBatch(pipelineIds)

  private[services] def laneTreeFromRoots(
      allSteps: Vector[PipelineStep],
      outputsAlreadyFetchedForThisPipeline: Vector[Output],
      rootDataSourceIds: Vector[String],
      rootIdOfStep: Map[PipelineStepId, PipelineRootId]
  ): Vector[PipelineLaneTreeNode] = {
    val rootIdOfStepStr = rootIdOfStep.map { case (sid, rid) => sid.value -> rid.value }
    val graphPath       = RuntimeGraphPath.build(allSteps, rootDataSourceIds, rootIdOfStepStr)
    val outputsByStep: Map[String, Vector[String]] =
      outputsAlreadyFetchedForThisPipeline.flatMap(o => o.node.stepId.map(sid => sid.value -> o.id.value)).groupMap(_._1)(_._2)
    allSteps.map { s =>
      val path   = graphPath.pathOf(s)
      val rootId = path.stripPrefix("root:").takeWhile(_ != ' ')
      PipelineLaneTreeNode(
        id        = s.id.value,
        parentId  = s.parentStepId.map(_.value),
        rootId    = rootId,
        op        = s.kind,
        outputIds = outputsByStep.getOrElse(s.id.value, Vector.empty)
      )
    }
  }

  /** `GET /api/pipelines/:id/capabilities?stepId=` (HEL-906 task 3.4) — evaluates
   *  `OutputBindingSpec` against the per-node projection `PipelineAnalyzeService.analyzeNodes`
   *  (task 3.3) computes for `stepId`, `None` meaning the pipeline's raw source. Sharing-aware
   *  read (owner/editor/viewer of the pipeline), mirroring `PipelineAnalyzeReads.analyze`. An unresolvable
   *  `stepId` (absent from the pipeline's own step list, or present but unreached by the tree
   *  walk) is a 404 naming the id -- never a silent fallback to the source schema. */
  def capabilitiesAtNode(
      pipelineId: PipelineId,
      stepId: Option[PipelineStepId],
      user: AuthenticatedUser,
      unit: SchemaUnit
  ): Future[Either[ServiceError, NodeSchema]] =
    pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
      case Some(_) =>
        // The columns go into the response, so they are claimed on the request's unit (HEL-2239 D4).
        nodeReadPlan(pipelineId, user).flatMap { plan =>
          storedLists.heldBy(plan.refs, unit).map(_.flatMap { lookup =>
            val meter = new DerivedColumnCharges(unit)
            meter.alreadyCharged(lookup.all)
            schemaAt(plan, stepId, user, lookup, meter).map(NodeSchema(stepId, _))
          })
        }.recover { case refused: ProjectionRefused => Left(SourceReadRefusal.connectorFailure(refused.message)) }
    }

  /** `POST /api/pipelines/:id/validate-expression?stepId=` (HEL-906 cycle 7, HEL-1437): answers with
   *  the exact `validationError` analyze gives an enabled `compute` step with that expression
   *  (`PipelineAnalyzeService.computeExpressionProblem`: config check, unknown fields AND type
   *  errors), against the node's projected schema -- `valid:false` means analyze would flag it, not
   *  that save rejects it (compute save is parse-only). Reuses `capabilitiesAtNode`'s node-resolution machinery (`schemaAt`)
   *  rather than a second schema-projection codepath. `stepId` absent means the pipeline's
   *  raw source schema. An unknown `stepId` is a 404, matching `capabilitiesAtNode`'s own
   *  convention. */
  def validateExpression(
      pipelineId: PipelineId,
      stepId: Option[PipelineStepId],
      expression: String,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, ExpressionValidationResponse]] =
    pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
      case Some(_) =>
        // The columns are only looked at, so their claim ends with the check.
        nodeReadPlan(pipelineId, user).flatMap { plan =>
          storedLists.withLists(plan.refs) { lookup =>
            Future.successful(schemaAt(plan, stepId, user, lookup, ProjectionMeter.Unmetered).map { schema =>
              PipelineAnalyzeService.computeExpressionProblem(expression, schema) match {
                case None      => ExpressionValidationResponse(valid = true, error = None)
                case Some(msg) => ExpressionValidationResponse(valid = false, error = Some(msg))
              }
            })
          }
        }
    }

  /** What `capabilitiesAtNode`/`validateExpression` read before any column list: the enabled steps, the roots and the lists to ask for. */
  private def nodeReadPlan(pipelineId: PipelineId, user: AuthenticatedUser): Future[NodeReadPlan] =
    for {
      allSteps          <- pipelineStepRepo.listByPipelineInternal(pipelineId)
      // HEL-913 task 5.9: EVERY pipeline root, each root's schema keyed by its own root id so a root-level node's projection uses THAT root's schema.
      // `rootIdsOf` gives each parentless step's owning root (pipeline access already confirmed by the caller).
      rootDataSourceIds <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
      rootIdOfStep      <- pipelineStepRepo.rootIdsOf(pipelineId)
    } yield {
      val steps       = allSteps.filter(_.enabled)
      val secondaries = PipelineStepOwnership.secondarySourceIds(steps.map(s => s.kind -> PipelineStepConfigCodec.encode(s)))
      val refs =
        rootDataSourceIds.map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.Owned(user)) } ++
          secondaries.map(StoredSchemaRef(_, SchemaScope.Internal))
      NodeReadPlan(steps, rootDataSourceIds, rootIdOfStep, secondaries, refs)
    }

  /** The schema at `stepId`, or, when it is absent, the lowest-positioned root's (the single-schema convention `stepId = None` has always had here). A
   *  `stepId` the walk does not reach is a 404. */
  private def schemaAt(
      plan: NodeReadPlan,
      stepId: Option[PipelineStepId],
      user: AuthenticatedUser,
      lookup: StoredSchemaLookup,
      meter: ProjectionMeter
  ): Either[ServiceError, Vector[SchemaField]] = {
    val schemasByRoot = plan.roots.map { case (rootId, dsId) =>
      rootId.value -> lookup.get(dsId, SchemaScope.Owned(user)).getOrElse(Vector.empty[SchemaField])
    }.toMap
    val secondarySchemas = plan.secondaries.flatMap(id => lookup.get(id, SchemaScope.Internal).filter(_.nonEmpty).map(id.value -> _)).toMap
    val nodeInputs = plan.steps.map(s =>
      PipelineAnalyzeService.NodeStepInput(
        id           = s.id.value,
        parentStepId = s.parentStepId.map(_.value),
        position     = s.position,
        op           = s.kind,
        config       = PipelineStepConfigCodec.encode(s),
        rootId       = plan.rootIdOfStep.get(s.id).map(_.value)
      )
    )
    val projections = PipelineAnalyzeService.analyzeNodes(nodeInputs, schemasByRoot, secondarySchemas, meter)
    stepId match {
      case None      => Right(plan.roots.headOption.map(_._1.value).flatMap(schemasByRoot.get).getOrElse(Vector.empty[SchemaField]))
      case Some(sid) => projections.get(sid.value).map(_.outputSchema).toRight(ServiceError.NotFound(s"Unknown stepId: ${sid.value}"))
    }
  }

  private val storedLists = new StoredSchemaLists(dataSourceRepo)

  private case class NodeReadPlan(
      steps: Vector[PipelineStep],
      roots: Vector[(PipelineRootId, DataSourceId)],
      rootIdOfStep: Map[PipelineStepId, PipelineRootId],
      secondaries: Vector[DataSourceId],
      refs: Vector[StoredSchemaRef]
  )
}

object PipelineNodeReads {

  /** HEL-1733 D7: the pure capabilities rule (columns the typed wire knows, one bindability verdict per Output kind), moved
   *  here UNCHANGED from the instance so `NodeCapabilitiesParitySpec` can hold the frontend's port of it to the server. */
  def buildNodeCapabilities(stepId: Option[PipelineStepId], schema: Vector[SchemaField]): NodeCapabilitiesResponse =
    capabilitiesOf(stepId, schema.flatMap(columnOf), OutputBindingSpec.evaluate(_, schema))

  /** The same answer with every column list empty (the verdicts are computed without building one), for the response writer that puts each list in from
   *  the schema itself (HEL-2239 D4). */
  def capabilitiesShape(stepId: Option[PipelineStepId], schema: Vector[SchemaField]): NodeCapabilitiesResponse =
    capabilitiesOf(stepId, Vector.empty, OutputBindingSpec.verdict(_, schema))

  /** The response entry of one column, when the typed wire knows its type. */
  def columnOf(sf: SchemaField): Option[PanelCapabilityColumnResponse] =
    DataFieldType.fromString(sf.`type`).map(t => PanelCapabilityColumnResponse(sf.name, DataFieldType.asString(t), nullable = false))

  private def capabilitiesOf(
      stepId: Option[PipelineStepId],
      columns: Vector[PanelCapabilityColumnResponse],
      evaluate: OutputBindingSpec => OutputBindingSpec.BindabilityResult
  ): NodeCapabilitiesResponse = {
    val capabilities = OutputBindingSpec.All.map { spec =>
      val result = evaluate(spec)
      OutputKind.asString(spec.outputKind) -> PanelCapabilityResponse(
        bindable        = result.bindable,
        requiredSlots   = spec.requiredSlots,
        optionalSlots   = spec.optionalSlots,
        eligibleColumns = result.eligibleColumns,
        reason          = result.reason,
        message         = result.message
      )
    }.toMap
    NodeCapabilitiesResponse(stepId.map(_.value), columns, capabilities)
  }
}

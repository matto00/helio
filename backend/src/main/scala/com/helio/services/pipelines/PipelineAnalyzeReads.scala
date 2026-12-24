package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.api.protocols.pipelines.{ConciseAnalyzeNode, PipelineAnalyzeConciseResponse}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineStep, UserId}
import com.helio.domain.engine.{AnalyzeSchemaWarnings, PipelineAnalyzeService, RuntimeGraphPath, SchemaField}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.sources.{StoredSchemaLists, StoredSchemaRef}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}

import scala.concurrent.{ExecutionContext, Future}

/** The concise analyze read: `validationError` and warnings per node, no column list in the answer. The full read is `PipelineFullAnalyze`. Split out of
 *  `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineAnalyzeReads(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository
)(implicit ec: ExecutionContext) {

  private def upsertTargetProblems(steps: Seq[PipelineStep], pipelineOwnerId: UserId): Future[Map[String, String]] =
    UpsertTargetAnalysis.problems(
      steps.map(s => (s.id.value, s.kind, PipelineStepConfigCodec.encode(s))),
      AuthenticatedUser(pipelineOwnerId),
      dataSourceRepo
    )

  private val storedLists = new StoredSchemaLists(dataSourceRepo)

  /** HEL-914 task 6.4 (design.md D5/D6): `GET /pipelines/:id/analyze?concise=true`'s opt-in
   *  per-node `{path, op, validationError}` projection — a wholly separate response from
   *  the full analyze, under a byte budget the full response is never asked to meet.
   *  `path` reuses `RuntimeGraphPath` (the SAME builder `InProcessPipelineEngine` uses for
   *  lane-path error reporting, design.md D5's "exactly one implementation" rule) rather than
   *  a second formatter. Entries for ENABLED steps only, mirroring the full analyze's own boundary.
   *  HEL-2239: its lists are only looked at, so their claim ends when the answer is built. */
  def analyzeConcise(pipelineId: PipelineId, user: AuthenticatedUser): Future[Either[ServiceError, PipelineAnalyzeConciseResponse]] =
    pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
      case Some(pipeline) =>
        val callerIsOwner = pipeline.ownerId.value == user.id.value
        val prefetch = for {
          allSteps          <- pipelineStepRepo.listByPipelineInternal(pipelineId)
          rootDataSourceIds <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
          rootIdOfStep      <- pipelineStepRepo.rootIdsOf(pipelineId)
          upsertProblems    <- upsertTargetProblems(allSteps, pipeline.ownerId)
        } yield (allSteps, rootDataSourceIds, rootIdOfStep, upsertProblems)

        prefetch.flatMap { case (allSteps, rootDataSourceIds, rootIdOfStep, upsertProblems) =>
          val secondaryIds = PipelineStepOwnership.secondarySourceIds(allSteps.map(s => s.kind -> PipelineStepConfigCodec.encode(s)))
          // HEL-1799 D1: the same owner-view lists the full route reads for a non-owner.
          val refs =
            rootDataSourceIds.map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.Owned(user)) } ++
              (if (callerIsOwner) Vector.empty
               else rootDataSourceIds.map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.OwnedBy(pipeline.ownerId)) }) ++
              secondaryIds.map(StoredSchemaRef(_, SchemaScope.Internal))

          storedLists.withLists(refs) { lookup =>
            def byRoot(scope: SchemaScope): Map[String, Vector[SchemaField]] =
              rootDataSourceIds.map { case (rootId, dsId) => rootId.value -> lookup.get(dsId, scope).getOrElse(Vector.empty[SchemaField]) }.toMap

            val schemasByRoot    = byRoot(SchemaScope.Owned(user))
            val ownerSchemas     = if (callerIsOwner) None else Some(byRoot(SchemaScope.OwnedBy(pipeline.ownerId)))
            val secondarySchemas = secondaryIds.flatMap(id => lookup.get(id, SchemaScope.Internal).filter(_.nonEmpty).map(id.value -> _)).toMap
            val rootIds          = rootDataSourceIds.map(_._1.value)
            val rootIdOfStepStr  = rootIdOfStep.map { case (sid, rid) => sid.value -> rid.value }
            val nodeInputs = allSteps.map(s =>
              PipelineAnalyzeService.NodeStepInput(
                id           = s.id.value,
                parentStepId = s.parentStepId.map(_.value),
                position     = s.position,
                op           = s.kind,
                config       = PipelineStepConfigCodec.encode(s),
                rootId       = rootIdOfStep.get(s.id).map(_.value),
                enabled      = s.enabled
              )
            )
            val projections = UpsertTargetAnalysis.overlay(PipelineAnalyzeService.analyzeNodes(nodeInputs, schemasByRoot, secondarySchemas), upsertProblems)
            // HEL-1799 D1/D2: `validationError` is the owner-view one for a non-owner; path, op and warnings stay caller-view.
            val validated      = PipelineAnalyzeProjection.nonOwnerValidity(projections, nodeInputs, ownerSchemas, secondarySchemas, upsertProblems)
            val graphPath      = RuntimeGraphPath.build(allSteps, rootIds, rootIdOfStepStr)
            val warningsByStep = AnalyzeSchemaWarnings.compute(nodeInputs, projections, secondarySchemas).groupMap(_.stepId)(_.message)
            val nodes = allSteps.filter(_.enabled).flatMap { s =>
              projections.get(s.id.value).map { analyzed =>
                ConciseAnalyzeNode(
                  path            = graphPath.pathOf(s),
                  op              = s.kind,
                  validationError = validated.get(s.id.value).flatMap(_.validationError),
                  warnings        = warningsByStep.get(s.id.value)
                )
              }
            }
            Future.successful(Right(PipelineAnalyzeConciseResponse(nodes)))
          }
        }
    }
}

private[pipelines] object PipelineAnalyzeReads {

  /** HEL-1661 D2: the one sentence a non-owner reads for a step that is invalid only against the owner's schema. */
  val NeutralStepError: String = "This step's configuration does not match its input."

  /** HEL-1661 D3: one constant sentence per estimator reason code for a non-owner: no source kind, URL wording, count or
   *  quoted identifier. The client renders its own copy per code, so this text is a fallback for other readers. */
  val NeutralReasonDetail: Map[String, String] = Map(
    "ai-step"                  -> "A step in this pipeline uses AI, so it is not updated automatically.",
    "writeback-step"           -> "A step in this pipeline writes to a data source, so it is not updated automatically.",
    "content-conversion"       -> "A step in this pipeline converts content, so it is not updated automatically.",
    "unclassified-op"          -> "A step in this pipeline is not on the automatic-update list.",
    "no-roots"                 -> "This pipeline has no source.",
    "remote-fetch"             -> "A source of this pipeline is read from elsewhere, so it is not updated automatically.",
    "unclassified-source"      -> "A source of this pipeline is of a kind not recognized for automatic updates.",
    "row-estimate-unavailable" -> "No row estimate is available for this pipeline.",
    "rows-above-threshold"     -> "This pipeline is too large to update automatically.",
    "steps-above-bound"        -> "This pipeline has too many steps to update automatically."
  )

  val GenericReasonDetail: String = "This pipeline is not updated automatically."
}

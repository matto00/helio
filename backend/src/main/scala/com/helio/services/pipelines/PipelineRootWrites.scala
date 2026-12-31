package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.sources.{DataSourceService, InlineSourceCleanup, SourceService}
import com.helio.api.protocols.pipelines.{CreatePipelineRootRequest, PipelineRootSummaryResponse, PipelineStepConfigCodec, RemovePipelineRootResponse}
import com.helio.api.protocols.sources.{CreateSourceRequest, SqlCreateSourceRequest, StaticDataSourceRequest}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, Pipeline, PipelineId, PipelineRootId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineCycleGuard, PipelineRepository, PipelineRootRepository, PipelineStepRepository}

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}

/** Root add/remove (`addRoot`/`removeRoot`; owner or editor grantee, HEL-1652 -- the writes run on the privileged connection after the access check here) and the shared root-source resolution `create` also uses. Split out of `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineRootWrites(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository,
    outputRepo: OutputRepository,
    pipelineRootRepo: PipelineRootRepository,
    sourceService: SourceService,
    dataSourceService: DataSourceService,
    inlineSourceCleanup: InlineSourceCleanup,
    support: PipelineServiceSupport,
    requireEditorAccess: (PipelineId, AuthenticatedUser) => Future[Either[ServiceError, Unit]]
)(implicit ec: ExecutionContext) {

  import support.audit

  private val liveGuard = new LiveScheduleGuard(pipelineRepo, pipelineStepRepo, dataSourceRepo)

  /** HEL-2258 D9: an existing source added as a root is judged by its kind, only when the caller owns it (otherwise the
   *  normal 404 answers). An inline root can only be SQL, REST or a dataset ([[PipelineRootWrites.inlineShapeProblem]]),
   *  all allowed, so it is not judged. */
  private def liveRootCheck(pipeline: Pipeline, req: CreatePipelineRootRequest, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    req.sourceId.map(_.trim).filter(_.nonEmpty) match {
      case None => Future.successful(Right(()))
      case Some(sourceId) =>
        dataSourceRepo.findByIdOwned(DataSourceId(sourceId), user).flatMap {
          case None     => Future.successful(Right(()))
          case Some(ds) => liveGuard.check(pipeline, user, LiveAddition(rootKinds = Seq(ds.kind)))
        }
    }

  /** HEL-913 task 7.1a (R6 "one shape, not two"): resolves ONE `CreatePipelineRootRequest` --
   *  either branch -- down to a `DataSourceId` the caller now owns. Shared by the transactional
   *  create path (`PipelineCreateWrites.create`'s root pass), the simple create path (`create`), and `addRoot`,
   *  so `roots[]` and `add_root` can never diverge in what they accept (the exact hazard R6
   *  names). Mirrors `PipelineProposalService.resolveSource`'s D1-style mutual-exclusivity
   *  check and its per-kind dispatch, but returns just the id (not a `ResolvedSource`) since
   *  the caller tracks the id: `create` deletes the inline sources it made if the rest of the
   *  request later fails ([[PipelineCreateWrites.compensatingInlineSources]], HEL-1469); `addRoot` does not. */
  private[pipelines] def resolveOneRootSourceId(req: CreatePipelineRootRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, PipelineRootWrites.ResolvedRoot]] =
    (req.sourceId.map(_.trim), req.`type`) match {
      case (Some(sid), None) if sid.nonEmpty =>
        Future.successful(Right(PipelineRootWrites.ResolvedRoot(DataSourceId(sid))))
      case (Some(_), None) =>
        // HEL-913 R8: the HEL-950 empty-seed-id guard does not extend to roots -- a blank
        // sourceId is a hard 400, no ownership lookup performed.
        Future.successful(Left(ServiceError.BadRequest("roots: sourceId is required and must not be blank")))
      case (None, Some(kind)) =>
        resolveInlineRootSourceId(kind, req, user, unit)
      case (Some(_), Some(_)) =>
        Future.successful(Left(ServiceError.BadRequest("roots: specify either sourceId or an inline type, not both")))
      case (None, None) =>
        Future.successful(Left(ServiceError.BadRequest("roots: sourceId or inline type is required")))
    }

  /** The inline-source branch of [[resolveOneRootSourceId]]. `sql`/`rest_api`/`static` create
   *  a brand-new caller-owned DataSource via `sourceService`/`dataSourceService` (the SAME
   *  services `POST /api/sources`/`POST /api/data-sources` use); `csv` is deliberately NOT
   *  supported here, mirroring `PipelineProposalService.resolveSource`'s own documented gap --
   *  no bytes channel exists in a JSON body for `DataSourceService.createCsv`'s upload path. */
  private def resolveInlineRootSourceId(kind: String, req: CreatePipelineRootRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, PipelineRootWrites.ResolvedRoot]] =
    if (sourceService == null || dataSourceService == null)
      Future.successful(Left(ServiceError.InternalError("Inline root sources are unavailable (no SourceService/DataSourceService configured)")))
    else PipelineRootWrites.inlineShapeProblem(kind, req) match {
      case Some(err) => Future.successful(Left(err))
      case None =>
        val name = req.name.map(_.trim).getOrElse("")
        DataSourceKind.canonicalize(kind) match {
          case DataSourceKind.Sql =>
            sourceService.createSqlWritten(SqlCreateSourceRequest(name, DataSourceKind.Sql, req.sqlConfig.get), user, unit).map(_.map(c => PipelineRootWrites.ResolvedRoot(DataSourceId(c.response.source.id), c.written)))
          case DataSourceKind.RestApi =>
            sourceService.createRestWritten(CreateSourceRequest(name, DataSourceKind.RestApi, req.restConfig.get, fieldOverrides = None), user, unit).map(_.map(c => PipelineRootWrites.ResolvedRoot(DataSourceId(c.response.source.id), c.written)))
          case _ => // Dataset: `inlineShapeProblem` already rejected every other kind
            val cfg = req.staticConfig.get
            dataSourceService.createStatic(StaticDataSourceRequest(name, DataSourceKind.Dataset, cfg.columns, cfg.rows), user).map(_.map(ds => PipelineRootWrites.ResolvedRoot(ds.id, Some(ds.inferredSchema))))
        }
    }

  /** `POST /api/pipelines/:id/roots` (HEL-913 task 7.4/7.1a, R6) — appends a new root at the
   *  next available position. Requires Editor or Owner. `req` is `CreatePipelineRootRequest`,
   *  the SAME element shape `POST /api/pipelines`' `roots[]` uses -- resolved via the shared
   *  [[resolveOneRootSourceId]] (existing `sourceId` OR an inline source spec). R8: a blank
   *  `sourceId` is a 400 with NO ownership lookup; an unresolvable/unowned one is a 404. */
  def addRoot(pipelineId: PipelineId, req: CreatePipelineRootRequest, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, PipelineRootSummaryResponse]] =
    if (pipelineRootRepo == null)
      Future.successful(Left(ServiceError.InternalError("Root creation is unavailable (no PipelineRootRepository configured)")))
    else
      pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
        case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
        case Some(pipeline) =>
          val editorCheckF: Future[Either[ServiceError, Unit]] =
            if (pipeline.ownerId.value == user.id.value) Future.successful(Right(()))
            else requireEditorAccess(pipelineId, user)
          editorCheckF.flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(_) => liveRootCheck(pipeline, req, user)
          }.flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(_) =>
              resolveOneRootSourceId(req, user, unit).flatMap {
                case Left(err) => Future.successful(Left(err))
                case Right(resolvedRoot) =>
                  val dsId = resolvedRoot.id // `addRoot` ignores the written list (D3): it reads the source's name only
                  // HEL-1475: an inline root was just created and committed; every failure after this point
                  // (a Left or a failed Future) deletes it, and the implicit Connector of a bare-url REST root.
                  val created = ArrayBuffer.empty[(DataSourceId, Boolean)]
                  if (req.`type`.isDefined) created += ((dsId, InlineSourceCleanup.isImplicitConnectorRoot(req)))
                  InlineSourceCompensation.compensating(inlineSourceCleanup, created, user, "addRoot cleanup") {
                    attachRoot(pipelineId, dsId, user)
                  }
              }
          }
      }

  private def attachRoot(pipelineId: PipelineId, dsId: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, PipelineRootSummaryResponse]] =
    dataSourceRepo.findByIdOwned(dsId, user).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound(s"Data source not found: ${dsId.value}")))
      case Some(ds) =>
        val notFound = ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")
        pipelineRootRepo.add(pipelineId, dsId, user).map { root =>
          audit("pipeline.root.add", "pipeline", Some(pipelineId.value), user)
          Right(PipelineRootSummaryResponse(root.id.value, ds.id.value, ds.name)): Either[ServiceError, PipelineRootSummaryResponse]
        }.recover(PipelineWriteRefusal.refused[PipelineRootSummaryResponse](notFound).orElse {
          // HEL-1707 D4: the pipeline was deleted mid-request: the unknown-pipeline 404, never a 500.
          case PipelineRootRepository.PipelineGone(_)        => Left(notFound)
          case PipelineCycleGuard.PipelineCycleRejected(msg) => Left(ServiceError.BadRequest(msg))
        })
    }

  /** `DELETE /api/pipelines/:id/roots/:rootId` (HEL-913 task 7.4/7.5, R7) — requires Editor or
   *  Owner. **Phase 1 (refuse before touching anything):** the target root must belong to THIS
   *  pipeline (404 if not); removing the LAST root is refused (400, R1); a SURVIVING step's
   *  `lane`-kind secondary input referencing a step that would be deleted is refused (400,
   *  naming the referencing step -- engine-contract item 6a's same-pipeline-membership security
   *  boundary would otherwise be left pointing at a deleted node). **Phase 2 (one transaction):**
   *  every step descending from this root (its root-level step AND its full subtree, not just
   *  the trunk) is deleted -- `outputs`/`binary_refs` referencing those steps cascade
   *  automatically via their own FK (`ON DELETE CASCADE`); `node_snapshots` does NOT cascade
   *  (deliberately FK-free, V98's header) and is deleted EXPLICITLY
   *  (`PipelineStepRepository.removeRootCascadeAction`) -- then the root row itself, then the
   *  remaining roots' positions are compacted to `0..n-2` (R3: nothing addresses a root by
   *  position, so compaction is safe). */
  def removeRoot(pipelineId: PipelineId, rootId: PipelineRootId, user: AuthenticatedUser): Future[Either[ServiceError, RemovePipelineRootResponse]] =
    if (pipelineRootRepo == null)
      Future.successful(Left(ServiceError.InternalError("Root removal is unavailable (no PipelineRootRepository configured)")))
    else
      pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
        case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
        case Some(pipeline) =>
          val editorCheckF: Future[Either[ServiceError, Unit]] =
            if (pipeline.ownerId.value == user.id.value) Future.successful(Right(()))
            else requireEditorAccess(pipelineId, user)
          editorCheckF.flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(_) =>
              for {
                roots        <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
                rootIdOfStep <- pipelineStepRepo.rootIdsOf(pipelineId)
                steps        <- pipelineStepRepo.listByPipelineInternal(pipelineId)
                result       <- {
                  if (!roots.exists(_._1 == rootId))
                    Future.successful(Left(ServiceError.NotFound(s"Root not found: ${rootId.value}")))
                  else if (roots.size == 1)
                    // R1/R7 phase 1 check 1: refuse to remove the last root -- named, never a
                    // silent no-op or a 500.
                    Future.successful(Left(ServiceError.BadRequest("Cannot remove the last root of a pipeline")))
                  else {
                    val rootLevelIds = rootIdOfStep.collect { case (sid, rid) if rid == rootId => sid.value }.toSet
                    val doomedIds    = PipelineService.descendantStepIds(rootLevelIds, steps)
                    // R7 phase 1 check 2: a SURVIVING step's lane secondary input referencing a
                    // step about to be deleted is refused, naming the referencing step -- a
                    // dangling lane reference is a security-boundary violation (engine-contract
                    // item 6a), not merely untidy.
                    val survivingLaneViolations = steps.filterNot(s => doomedIds.contains(s.id.value)).flatMap { s =>
                      PipelineStepConfigCodec.secondaryLaneStepId(s.configValue).filter(doomedIds.contains).map(laneId => (s, laneId))
                    }
                    survivingLaneViolations.headOption match {
                      case Some((step, laneId)) =>
                        Future.successful(Left(ServiceError.BadRequest(
                          s"Step '${step.id.value}' has a lane secondaryInput referencing '$laneId', which would be deleted with this root -- remove or repoint that reference first"
                        )))
                      case None =>
                        // Phase 2: report the placement count, then delete, atomically (R7 phase
                        // 2 steps 3-5). Outputs about to be deleted are read BEFORE the
                        // transactional delete -- a DB-level cascade would remove them without
                        // ever producing this report (design.md R7's own callout).
                        val removedOutputsF: Future[Int] =
                          outputRepo.listByPipelineInternal(pipelineId).map(_.count { o =>
                            o.node.stepId.exists(sid => doomedIds.contains(sid.value)) || o.node.rootId.contains(rootId)
                          })
                        removedOutputsF.flatMap { removedOutputCount =>
                          pipelineRootRepo.removeRoot(pipelineStepRepo, pipelineId, rootId, user).map { removedStepIds =>
                            audit("pipeline.root.remove", "pipeline", Some(pipelineId.value), user)
                            Right(RemovePipelineRootResponse(removedStepIds.size, removedOutputCount))
                          }.recover(PipelineWriteRefusal.refused[RemovePipelineRootResponse](ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")).orElse {
                            // HEL-1652 D5: a racer removed the root after phase 1 -- 404, before the generic classifier (never a 500).
                            case PipelineRootRepository.RootAlreadyRemoved(id) => Left(ServiceError.NotFound(s"Root not found: ${id.value}"))
                            case ex                                           => Left(PipelineService.classifyDbError(ex))
                          })
                        }
                    }
                  }
                }
              } yield result
          }
      }
}

private[services] object PipelineRootWrites {

  /** HEL-2238 D3: a root resolved to the id the caller now owns and, for a root this call created (rest/sql through the save, static from its create), the
   *  column list that creation wrote, so a pipeline create over it does not read it back. `None` for an existing `sourceId`, and for a source whose save wrote
   *  nothing (a fetch error, a busy save): the stored (empty) list is then read like any other. */
  final case class ResolvedRoot(id: DataSourceId, written: Option[Vector[SchemaField]] = None)

  /** The request-only shape errors of an inline root (`type` present, no `sourceId`): `name` required, then the kind's config
   *  present, csv unsupported, unknown kind. The ONE place those messages live: [[PipelineRootWrites.resolveOneRootSourceId]]
   *  (apply), `PipelineCreateWrites.rootShapeProblem` and the patch-set create dry run all call it. */
  def inlineShapeProblem(kind: String, req: CreatePipelineRootRequest): Option[ServiceError] =
    if (req.name.map(_.trim).forall(_.isEmpty)) Some(ServiceError.BadRequest("roots: name is required for an inline source"))
    else {
      val missingConfig = Some(ServiceError.BadRequest("roots: config is required for an inline source"))
      DataSourceKind.canonicalize(kind) match {
        case DataSourceKind.Csv =>
          Some(ServiceError.UnprocessableEntity(
            "inline csv sources are not supported for pipeline roots; create the CSV source separately and reference it via sourceId"
          ))
        case DataSourceKind.Sql     => if (req.sqlConfig.isEmpty) missingConfig else None
        case DataSourceKind.RestApi => if (req.restConfig.isEmpty) missingConfig else None
        case DataSourceKind.Dataset => if (req.staticConfig.isEmpty) missingConfig else None
        case other                  => Some(ServiceError.BadRequest(s"roots: unrecognized inline type '$other'"))
      }
    }

  /** Root shape (`sourceId` xor inline `type`, blank id, then [[inlineShapeProblem]]) with apply's messages and statuses. */
  def shapeProblem(req: CreatePipelineRootRequest): Option[ServiceError] =
    (req.sourceId.map(_.trim), req.`type`) match {
      case (Some(sid), None) if sid.nonEmpty => None
      case (Some(_), None)    => Some(ServiceError.BadRequest("roots: sourceId is required and must not be blank"))
      case (Some(_), Some(_)) => Some(ServiceError.BadRequest("roots: specify either sourceId or an inline type, not both"))
      case (None, None)       => Some(ServiceError.BadRequest("roots: sourceId or inline type is required"))
      case (None, Some(kind)) => inlineShapeProblem(kind, req)
    }
}

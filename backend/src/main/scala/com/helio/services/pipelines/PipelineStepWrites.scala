package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{DeletePipelineStepResponse, PipelineStepConfigCodec, PipelineStepResponse, ReorderPipelineStepsRequest, UpdatePipelineStepRequest}
import com.helio.domain.model.{AuthenticatedUser, Pipeline, PipelineId, PipelineStep, PipelineStepId}
import com.helio.domain.pipelines.LaneCycleOnReorderException
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import org.slf4j.LoggerFactory
import spray.json._

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/** Step update/delete/reorder/duplicate. Split out of `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineStepWrites(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    support: PipelineServiceSupport,
    refChecks: StepReferenceChecks,
    requireEditorAccess: (PipelineId, AuthenticatedUser) => Future[Either[ServiceError, Unit]],
    checks: PipelineStepWriteChecks
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineService])

  import support.{audit, stepResponseWithRoot}

  /** Step update — requires Editor or Owner. Viewer grantees get 403. HEL-1722: every read-only pre-write check lives in
    * `PipelineStepWriteChecks.checkUpdate` (shared with the patch-set resolvers); this write then persists. */
  def updateStep(stepId: PipelineStepId, req: UpdatePipelineStepRequest, user: AuthenticatedUser, policy: StepConfigWritePolicy = StepConfigWritePolicy.ClientWrite): Future[Either[ServiceError, PipelineStepResponse]] =
    checks.checkUpdate(stepId, req, user, GraphChecks.Run, policy).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(CheckedUpdate(existing, pipeline, typedConfig)) =>
        // Safe: editor/owner access confirmed. Use internal update.
        // HEL-1100 (design.md Decision 1): actingUserId is the PIPELINE OWNER, not the caller (the config-less update
        // has no write-back to guard, so it passes none).
        val updated = typedConfig match {
          case None      => pipelineStepRepo.updateInternal(stepId, config = None, position = req.position, enabled = req.enabled, actor = user)
          case Some(cfg) => pipelineStepRepo.updateInternal(stepId, config = Some(cfg), position = req.position, enabled = req.enabled, actingUserId = pipeline.ownerId.value, actor = user)
        }
        updated
          .flatMap {
            case Some(step) =>
              audit("pipeline.step.update", "pipeline_step", Some(step.id.value), user)
              stepResponseWithRoot(existing.pipelineId, step).map(resp => Right(resp))
            case None => Future.successful(Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
          }
          .recover(PipelineWriteRefusal.refused[PipelineStepResponse](ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")).orElse { case ex => Left(PipelineService.classifyDbError(ex)) })
    }

  /** Step delete — requires Editor or Owner. Viewer grantees get 403. */
  def deleteStep(stepId: PipelineStepId, user: AuthenticatedUser): Future[Either[ServiceError, DeletePipelineStepResponse]] =
    pipelineStepRepo.findByIdInternal(stepId).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
      case Some(existing) =>
        pipelineRepo.findByIdShared(PipelineId(existing.pipelineId.value), Some(user)).flatMap {
          case None =>
            Future.successful(Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
          case Some(pipeline) =>
            val editorCheckF: Future[Either[ServiceError, Unit]] =
              if (pipeline.ownerId.value == user.id.value) Future.successful(Right(()))
              else requireEditorAccess(pipeline.id, user)

            editorCheckF.flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(_)  =>
                // Safe: editor/owner access confirmed. Use internal delete.
                // HEL-904 task 1.6 / HEL-906 cycle 7 (task 3.2): deleteInternal returns
                // Option[Int] (Some(removedTailStepCount) on success, None if the step
                // didn't exist) -- now surfaced to the caller as a splice-on-delete report,
                // instead of being discarded.
                pipelineStepRepo.deleteInternal(stepId, user).map {
                  case Some(removedTailStepCount) =>
                    audit("pipeline.step.delete", "pipeline_step", Some(stepId.value), user)
                    Right(DeletePipelineStepResponse(removedTailStepCount)): Either[ServiceError, DeletePipelineStepResponse]
                  case None => Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}"))
                  // HEL-1707: ONLY the typed grant refusal is mapped; every other failure keeps propagating as before.
                }.recover(PipelineWriteRefusal.refused[DeletePipelineStepResponse](ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
            }
        }
    }

  /** Atomic whole-pipeline TRUNK reorder (HEL-407, request-shape contract revised HEL-908
   *  design.md decision 15; HEL-973 makes it root-aware) — requires Editor or Owner. Viewer
   *  grantees get 403. `req.stepIds` must be exactly a permutation of the UNION of every root's
   *  current trunk step ids (via `PipelineStepRepository.trunkOfRoot`), roots interleaved by
   *  position with no semantic weight given to that interleaving (HEL-973 owner ruling,
   *  design.md Decision 1) — no tail ids, no missing/duplicate trunk ids; otherwise 422 with a
   *  message naming the specific violation (`PipelineStepRepository.reorderTrunkInternal`'s own
   *  validation, re-derived from a fresh read rather than trusted from this pre-check, so a
   *  race cannot silently corrupt structure). Root membership is invariant under reorder by
   *  construction (design.md Decision 2): a step's owning root after the call always equals its
   *  owning root before it. Per the human's ruling on trunk-to-trunk reorder ("the tail follows
   *  its trunk step"), a moved trunk node's tail travels with it automatically — no tail row is
   *  touched by this operation. HEL-913's fail-closed 400 for a multi-root pipeline is removed:
   *  a multi-root reorder is now real, specified behaviour. */
  def reorderSteps(pipelineId: PipelineId, req: ReorderPipelineStepsRequest, user: AuthenticatedUser): Future[Either[ServiceError, Vector[PipelineStepResponse]]] =
    pipelineRepo.findByIdShared(pipelineId, Some(user)).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
      case Some(pipeline) =>
        val editorCheckF: Future[Either[ServiceError, Unit]] =
          if (pipeline.ownerId.value == user.id.value) Future.successful(Right(()))
          else requireEditorAccess(pipeline.id, user)

        editorCheckF.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_) =>
            // Safe: editor/owner access confirmed above. Use internal reorder — the union-of-
            // every-root's-trunk permutation contract is enforced inside reorderTrunkInternal
            // against a fresh read, not trusted from a pre-check here.
            pipelineStepRepo.reorderTrunkInternal(pipelineId, req.stepIds.map(PipelineStepId(_)), user)
              .flatMap {
                case Left(err) => Future.successful(Left(ServiceError.UnprocessableEntity(err)))
                case Right(steps) =>
                  // HEL-477 skeptic-final-1 round 1 (design.md Decision 7): ONE row per call,
                  // not one per step — metadata carries the resulting ordered step ids.
                  audit(
                    "pipeline.step.reorder",
                    "pipeline",
                    Some(pipelineId.value),
                    user,
                    JsObject("stepIds" -> JsArray(steps.map(s => JsString(s.id.value)).toVector))
                  )
                  // HEL-913 task 7.6a: `rootIdsOf` resolved once and threaded into every step's
                  // response, so the reordered response carries each step's real root id.
                  pipelineStepRepo.rootIdsOf(pipelineId).map { rootIdOfStep =>
                    Right(steps.map(s => PipelineStepResponse.fromDomain(s, rootIdOfStep.map { case (k, v) => k.value -> v.value })))
                  }
              }
              .recover(PipelineWriteRefusal.refused[Vector[PipelineStepResponse]](ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")).orElse {
                // HEL-1523: the relink already rolled back; this is the lane-cycle family's 400, not a 500.
                case ex: LaneCycleOnReorderException => Left(ServiceError.BadRequest(ex.getMessage))
                case ex                              => Left(PipelineService.classifyDbError(ex))
              })
        }
    }

  /** Duplicate a step (HEL-412) — requires Editor or Owner. Viewer grantees
   *  get 403; an unknown or invisible step masks as 404 (design.md
   *  Decision 4, the `updateStep` ACL pattern verbatim). Clones `kind`,
   *  `config`, and `enabled`, and inserts the clone directly after the
   *  original via `spliceInsertAtInternal` (HEL-904 cycle-7 fix: a real
   *  re-parenting splice, not a sibling-scoped renumber -- see that
   *  method's doc). */
  def duplicateStep(stepId: PipelineStepId, user: AuthenticatedUser): Future[Either[ServiceError, PipelineStepResponse]] =
    pipelineStepRepo.findByIdInternal(stepId).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
      case Some(existing) =>
        pipelineRepo.findByIdShared(PipelineId(existing.pipelineId.value), Some(user)).flatMap {
          case None =>
            Future.successful(Left(ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")))
          case Some(pipeline) =>
            val editorCheckF: Future[Either[ServiceError, Unit]] =
              if (pipeline.ownerId.value == user.id.value) Future.successful(Right(()))
              else requireEditorAccess(pipeline.id, user)

            editorCheckF.flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(_)  =>
                // HEL-1476 D1: the same strict write-path check create/update run, on the encoded
                // stored config -- exactly what the clone would persist -- so a legacy/invalid row
                // cannot be copied past it. Runs after the ACL check (404/403 masking unchanged);
                // `requiredConfigProblems` is deliberately not consulted, so drafts stay duplicable.
                val storedRaw     = PipelineStepConfigCodec.encode(existing)
                val configProblem = PipelineStep.rawConfigProblem(existing.kind, storedRaw)
                if (configProblem.isDefined) Future.successful(Left(ServiceError.UnprocessableEntity(configProblem.get)))
                else {
                  // design.md Decision 5: round-trip the persisted config through
                  // the same typed encode/decode `addStep` uses — an unparseable
                  // legacy row fails loudly (500-classified) rather than cloning
                  // garbage.
                  PipelineStepConfigCodec.decode(existing.kind, storedRaw) match {
                    case Failure(ex) =>
                      log.error(s"duplicateStep: config round-trip failed for step ${stepId.value} (kind='${existing.kind}')", ex)
                      Future.successful(Left(ServiceError.InternalError(s"Invalid '${existing.kind}' config")))
                    case Success(typedConfig) =>
                      // HEL-904 cycle-7 fix (round-4 skeptic Finding 1):
                      // `existing.id` IS the anchor -- the clone must become
                      // `existing`'s own trunk-continuation child so it lands
                      // directly after the original in executionOrder, with
                      // whatever `existing` used to continue to re-parented
                      // one hop further down by spliceInsertAtInternal.
                      // `insertAtInternal` (sibling-scoped renumber only) is
                      // NOT equivalent here: on a migrated (parent-chained)
                      // pipeline it silently appended the clone to the very
                      // end instead of splicing it in after the original --
                      // see spliceInsertAtInternal's doc for why.
                      // `Some(existing.id)` anchor makes `explicitRootId` irrelevant to the repo,
                      // same as every other parentStepId-anchored call site (task 7.3e).
                      // HEL-1514/HEL-1515: create's reference checks, run through the shared chain against the clone's
                      // prospective position (directly after `existing`, so its ancestors are `existing` plus
                      // `existing`'s own chain). HEL-1521: the clone takes over ALL of `existing`'s children
                      // (`spliceInsertAtInternal` with anchor `existing.id`), so those are its re-parented seeds. A
                      // `Some` anchor never consults the root map, hence `Map.empty` (no extra DB read).
                      def laneScopeF: Future[LaneScope] =
                        pipelineStepRepo.listByPipelineInternal(pipeline.id).map { current =>
                          val reparented = StepPlacement.reparentedIds(CreateAnchor(Some(existing.id), None, attachAsTail = false), current, Map.empty)
                          LaneScope.of(current, Some(existing.id), reparented, selfId = None)
                        }
                      // HEL-2258 D9: a copy of an enabled step adds it (and its second source) to a live pipeline.
                      def liveScope: Future[Either[ServiceError, Unit]] =
                        if (!existing.enabled) Future.successful(Right(()))
                        else checks.liveGuard.check(pipeline, user, LiveAddition(
                          stepOps = Seq(existing.kind), stepSourceIds = BilledNodeReads.secondarySourceIdOf(existing).toSeq, addedSteps = 1
                        ))
                      refChecks.referenceChecksF[Pipeline](typedConfig, user, laneScopeF, Future.successful(Right(pipeline)), _.ownerId)
                        .flatMap {
                          case Left(err) => Future.successful(Left(err))
                          case Right(_)  => liveScope
                        }.flatMap {
                        case Left(err) => Future.successful(Left(err))
                        case Right(_)  =>
                          pipelineStepRepo
                            .spliceInsertAtInternal(pipeline.id, existing.kind, typedConfig, Some(existing.id), existing.enabled, explicitRootId = None, actingUserId = pipeline.ownerId.value, actor = user)
                            .flatMap { step =>
                              // HEL-477 skeptic-final-1 round 1: mirrors PanelService.duplicate's
                              // one-row-per-call convention; metadata carries the source stepId.
                              audit(
                                "pipeline.step.duplicate",
                                "pipeline_step",
                                Some(step.id.value),
                                user,
                                JsObject("sourceStepId" -> JsString(stepId.value))
                              )
                              stepResponseWithRoot(pipeline.id, step).map(resp => Right(resp))
                            }
                            .recover(PipelineWriteRefusal.refused[PipelineStepResponse](ServiceError.NotFound(s"Pipeline step not found: ${stepId.value}")).orElse { case ex => Left(PipelineService.classifyDbError(ex)) })
                      }
                  }
                }
            }
        }
    }
}

package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.pipelines.PipelineCycleValidator
import com.helio.domain.steps.{UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future
import scala.util.Try

private[pipelines] trait PipelineStepUpsertOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  /** HEL-1101 task 3.4: runs `PipelineCycleGuard.checkAddWriteAction` ahead of an `upsertsource`
   *  row write, scoped to steps whose target is an [[UpsertTarget.ExistingSource]] -- every
   *  other step kind (including `upsertsource` targeting a not-yet-existing `NewSource`, which
   *  names nothing that could close a cycle) is a documented no-op, verified by a control test
   *  asserting no extra graph query fires. `actingUserId` is threaded in from
   *  `PipelineService.addStep`/`updateStep`'s existing `user: AuthenticatedUser` -- the graph
   *  queries must be scoped to the REAL acting caller, not privileged/unfiltered, even though
   *  this whole DBIO runs on the BYPASSRLS privileged connection (design.md Decision 2/4). */
  private[pipelines] def cycleCheckForUpsertAction(
      pipelineId: PipelineId,
      kind: String,
      configJson: String,
      actingUserId: String,
      // HEL-1101 skeptic-final-1.md non-blocking note (folded into CR2): for an UPDATE of an
      // already-persisted `upsertsource` step, the row's PRE-UPDATE raw config -- so its OLD
      // `ExistingSource` target (if any) can be excluded from "the existing graph" while
      // checking the NEW target (see `PipelineCycleGuard.checkAddWriteAction`'s
      // `excludeExistingWriteTarget` doc). `None` for every insert-shaped call site (there is no
      // "old" row to exclude).
      oldConfigJson: Option[String] = None
  ): DBIO[Unit] =
    if (kind != "upsertsource") DBIO.successful(())
    else
      Try(UpsertSourceConfig.decode(configJson)).toOption match {
        case Some(UpsertSourceConfig(UpsertTarget.ExistingSource(dsId), _)) if dsId.trim.nonEmpty =>
          // HEL-1101 skeptic-final-1.md non-blocking note 4: a blank `actingUserId` here would
          // otherwise reach `UUID.fromString("")` inside `findReadEdgesVisibleTo`/
          // `findUpsertWriteEdges` and crash with an opaque `IllegalArgumentException` from deep
          // inside the transaction. Every parameter default above (`insertInternal`/
          // `insertInternalAction`/`updateInternal`) is safe ONLY because this exact branch
          // (`kind == "upsertsource"` with a real `ExistingSource` target) never fires for any
          // existing call site -- if that ever stops being true without a real caller id, fail
          // loudly and named here instead of with a cryptic UUID-parse crash.
          if (actingUserId.trim.isEmpty)
            DBIO.failed(new IllegalArgumentException(
              "PipelineStepRepository: actingUserId is required to cycle-check an upsertsource write with an ExistingSource target"
            ))
          else {
            val oldTarget: Option[DataSourceId] = oldConfigJson.flatMap { raw =>
              Try(UpsertSourceConfig.decode(raw)).toOption.collect {
                case UpsertSourceConfig(UpsertTarget.ExistingSource(oldId), _) if oldId.trim.nonEmpty => DataSourceId(oldId)
              }
            }
            pipelinesTable.filter(_.id === pipelineId.value).map(_.name).result.headOption.flatMap {
              case None       => DBIO.successful(()) // pipeline vanished mid-transaction -- the FK on the write below will fail loudly instead.
              case Some(name) =>
                PipelineCycleGuard.checkAddWriteAction(
                  rootRepoForCycleCheck, this, actingUserId, pipelineId, name, DataSourceId(dsId),
                  excludeExistingWriteTarget = oldTarget
                )
            }
          }
        case _ => DBIO.successful(())
      }

  /** HEL-1100 design.md Decision 7: the new-source compare-and-set rewrite, run INSIDE
   *  `DataSourceRepository.applyWriteBacks`'s own transaction (same connection, same open
   *  transaction -- never a second `withUserContext` call). Locks the step row FIRST
   *  (serializing a manual run racing a scheduled one against the SAME step), re-reads its
   *  CURRENT persisted config, and compares it to `evaluatedConfig` (the config the engine
   *  actually evaluated, captured into the `PendingWrite` at `evaluate` time -- may already be
   *  STALE by the time this runs, which is exactly the race this comparison exists to detect):
   *
   *   - identical `NewSource(name)` persisted AND evaluated (same mode) -- infer a schema from
   *     `rows`, create the dataset, write the rows, and rewrite the step's own config to
   *     `ExistingSource(newId)` (same mode) -- exactly once, since the lock above serializes any
   *     concurrent racer onto the branch below instead.
   *   - persisted config is `ExistingSource(id)` (same mode) AND that owned dataset's current
   *     name equals the evaluated `NewSource`'s name -- a concurrent run already rewrote it;
   *     write to `id` instead (via `DataSourceRepository.writeExistingDatasetAction`'s own
   *     ownership re-resolve), creating nothing (skeptic-design-2.md N1).
   *   - anything else (the user edited the step's target mid-run) -- fails the run, nothing
   *     committed.
   *
   *  `private[persistence]` (not `private`) so `DataSourceRepository.applyWriteBacks` -- a
   *  different package under the same `infrastructure.persistence` root -- can call it. Never
   *  called with `rows.isEmpty` (D7's zero-row no-op is the caller's job). */
  private[persistence] def rewriteUpsertTargetAction(
      stepId:          PipelineStepId,
      evaluatedConfig: UpsertSourceConfig,
      ownerId:         String,
      dsRepo:          DataSourceRepository,
      rows:            Seq[Map[String, Any]],
      maxRows:         Int
  ): DBIO[Either[String, Unit]] = evaluatedConfig.target match {
    case UpsertTarget.NewSource(evaluatedName) if evaluatedName.trim.nonEmpty =>
      val ownerUuid = UUID.fromString(ownerId)
      for {
        // HEL-1629 (evidence probe 1.3 (a)): the cycle advisory lock, then lock (3), BEFORE the step row. The old order (step
        // row, then the advisory lock inside the cycle check) deadlocks with a draft save that holds the advisory lock and
        // writes this same step. The step is addressed by id, so its pipeline is read without a lock first.
        pipelineId <- stepsTable.filter(_.id === stepId.value).map(_.pipelineId).result.headOption
        _          <- locks.choose(
                        LockSite.RewriteAdvisoryFirst,
                        PipelineCycleGuard.lockAction.andThen(locks.lockPipelines(LockSite.RewriteUpsert, pipelineId.toSeq)).map(_ => ()),
                        DBIO.successful(())
                      )
        _          <- sql"SELECT id FROM pipeline_steps WHERE id = ${stepId.value} FOR UPDATE".as[String]
        currentRow <- stepsTable.filter(_.id === stepId.value).result.headOption
        result     <- currentRow match {
          case None => DBIO.successful(Left(s"Step '${stepId.value}' no longer exists"))
          case Some(row) =>
            Try(UpsertSourceConfig.decode(row.config)).toOption match {
              case Some(UpsertSourceConfig(UpsertTarget.NewSource(persistedName), persistedMode))
                  if persistedName == evaluatedName && persistedMode == evaluatedConfig.mode =>
                dsRepo.newDatasetSourceAction(ownerId, evaluatedName, rows).flatMap {
                  case Left(refusal) => DBIO.successful(Left(refusal))
                  case Right(newId)  =>
                    val newConfigJson = UpsertSourceConfig.format.write(UpsertSourceConfig(UpsertTarget.ExistingSource(newId.value), evaluatedConfig.mode)).compactPrint
                    for {
                      _ <- cycleCheckForUpsertAction(PipelineId(row.pipelineId), row.op, newConfigJson, ownerId, oldConfigJson = Some(row.config))
                      _ <- stepsTable.filter(_.id === stepId.value).map(s => (s.config, s.updatedAt)).update((newConfigJson, Instant.now()))
                    } yield Right(())
                }
              case Some(UpsertSourceConfig(UpsertTarget.ExistingSource(existingId), persistedMode))
                  if persistedMode == evaluatedConfig.mode && existingId.trim.nonEmpty =>
                dsRepo.ownedDatasetNameAction(DataSourceId(existingId), ownerUuid).flatMap {
                  case Some(currentName) if currentName == evaluatedName =>
                    dsRepo.writeExistingDatasetAction(DataSourceId(existingId), ownerUuid, evaluatedConfig.mode, rows, maxRows)
                  case _ =>
                    DBIO.successful(Left(s"Step '${stepId.value}' configuration changed during the run"))
                }
              case _ =>
                DBIO.successful(Left(s"Step '${stepId.value}' configuration changed during the run"))
            }
        }
      } yield result
    case _ =>
      DBIO.successful(Left(s"Step '${stepId.value}' (upsertsource) has no configured new-source target"))
  }

  /** HEL-1101 task 1.2: every WRITE edge (`pipeline writes dataSourceId` via an `upsertsource`
   *  step targeting an [[UpsertTarget.ExistingSource]]) visible to `userId` -- the write-side
   *  half of `PipelineCycleValidator`'s graph, using the SAME explicit visibility filter as
   *  `PipelineRootRepository.findReadEdgesVisibleTo` (design.md Decision 2), never RLS/the
   *  `app.current_user_id` GUC -- this is what makes it safe to call from inside this
   *  repository's own `withSystemContext` (BYPASSRLS) write paths (Decision 4). A step with a
   *  `NewSource` target, or a config that fails to decode, is silently skipped -- neither is a
   *  write edge this validator can reason about (a `NewSource` target names nothing that exists
   *  yet to form a cycle with; an undecodable config is a pre-existing-data problem orthogonal
   *  to this check, never thrown from here). */
  def findUpsertWriteEdges(userId: String): DBIO[Vector[PipelineCycleValidator.WriteEdge]] = {
    val uuid = UUID.fromString(userId)
    val visiblePipelineIds =
      pipelinesTable
        .filter(p =>
          p.ownerId === uuid ||
            permTable.filter(g => g.resourceType === "pipeline" && g.resourceId === p.id && g.granteeId === uuid).exists
        )
        .map(_.id)
    val query = for {
      pipeline <- pipelinesTable if pipeline.id.in(visiblePipelineIds)
      step     <- stepsTable if step.pipelineId === pipeline.id && step.op === "upsertsource"
    } yield (pipeline.id, pipeline.name, step.config)
    query.result.map(_.flatMap { case (pid, pname, configRaw) =>
      Try(UpsertSourceConfig.decode(configRaw)).toOption.collect {
        case UpsertSourceConfig(UpsertTarget.ExistingSource(dsId), _) if dsId.trim.nonEmpty =>
          PipelineCycleValidator.WriteEdge(PipelineId(pid), pname, DataSourceId(dsId))
      }
    }.toVector)
  }

  /** `Future` wrapper of [[findUpsertWriteEdges]] above, run on the privileged (BYPASSRLS) pool
   *  -- safe on the same basis documented there (the visibility filter is explicit, never
   *  RLS-dependent). */
  def findUpsertWriteEdgesFuture(userId: String): Future[Vector[PipelineCycleValidator.WriteEdge]] =
    ctx.withSystemContext(findUpsertWriteEdges(userId))
}

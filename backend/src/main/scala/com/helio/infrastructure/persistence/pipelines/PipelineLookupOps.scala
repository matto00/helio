package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineLookupOps { self: PipelineRepository =>

  import PipelineRepository._

  /** Owner-scoped existence check. Used to gate `addStep` / `listSteps`. */
  def exists(id: PipelineId, user: AuthenticatedUser): Future[Boolean] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable.filter(r => r.id === id.value && r.ownerId === ownerUuid).exists.result
    )
  }

  /** Owner-scoped lookup. Returns `None` for rows the caller does not own —
    * existence and authorization are indistinguishable at the API. */
  def findById(id: PipelineId, user: AuthenticatedUser): Future[Option[Pipeline]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption
    ).map(_.map(rowToPipeline))
  }

  /** ACL-bypassing read by id. Reserved for documented privileged callers:
    * - `ResourceTypeRegistry` resolver (the directive does the comparison)
    * - `PipelineRunExecutor.runPipeline`'s empty-roots branch (HEL-1503): a read-only existence check keyed by the id
    *   `PipelineRunService.submit` has just authorized, telling a pipeline deleted mid-submit (404) from a genuinely
    *   root-less one (422)
    * - `PipelineRunPreview.previewAtNode`'s empty-roots branch (HEL-1516): the same read-only existence check keyed by
    *   the id `findByIdShared` has just authorized, telling a pipeline deleted mid-preview (404) from a root-less one (422)
    *
    * Do not call from a request-bound service method. */
  def findByIdInternal(id: PipelineId): Future[Option[Pipeline]] =
    ctx.withSystemContext(
      pipelinesTable.filter(_.id === id.value).result.headOption
    ).map(_.map(rowToPipeline))

  /** ACL-bypassing batch read by id, one query (HEL-1786: the dashboard panel-status route reads the last-run columns of
   *  every pipeline feeding a dashboard). Same caller contract as [[findByIdInternal]]; an id that no longer resolves is absent. */
  def findByIdsInternal(ids: Vector[PipelineId]): Future[Map[String, Pipeline]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else
      ctx.withSystemContext(pipelinesTable.filter(_.id.inSet(ids.map(_.value))).result)
        .map(_.map(rowToPipeline).map(p => p.id.value -> p).toMap)

  /** Sharing-aware read. Returns Some if:
   *  - `callerOpt` is Some and the caller is the owner, or
   *  - `callerOpt` is Some and the caller has an editor/viewer grant.
   *  Returns None for all other cases (no existence leak).
   *  No public-viewer (anonymous) path for pipelines. */
  def findByIdShared(id: PipelineId, callerOpt: Option[AuthenticatedUser]): Future[Option[Pipeline]] =
    ctx.withSystemContext(pipelinesTable.filter(_.id === id.value).result.headOption).flatMap {
      case None => Future.successful(None)
      case Some(row) =>
        val ownerId = row.ownerId.toString
        callerOpt match {
          case Some(caller) if caller.id.value == ownerId =>
            Future.successful(Some(rowToPipeline(row)))

          case Some(caller) =>
            ctx.withUserContext(caller.id.value)(
              permTable
                .filter(p =>
                  p.resourceType === "pipeline" &&
                  p.resourceId   === id.value   &&
                  p.granteeId    === UUID.fromString(caller.id.value)
                )
                .exists
                .result
            ).map(hasGrant => if (hasGrant) Some(rowToPipeline(row)) else None)

          case None =>
            // No public-viewer path for pipelines.
            Future.successful(None)
        }
    }

  /** HEL-2276 D4: which of `ids` the user may see now, in one query, with the predicate of [[findByIdShared]] (owner, or a
   *  named grant of any role) written out on the system context. An id that does not exist is absent, like a forbidden one.
   *  `DashboardRunEventsAccessSpec` holds the two predicates together. */
  def accessibleIds(ids: Set[PipelineId], user: AuthenticatedUser): Future[Set[PipelineId]] =
    if (ids.isEmpty) Future.successful(Set.empty)
    else {
      val caller = UUID.fromString(user.id.value)
      ctx.withSystemContext(
        pipelinesTable
          .filter(r => r.id.inSet(ids.map(_.value)) && (r.ownerId === caller || permTable.filter(p =>
            p.resourceType === "pipeline" && p.resourceId === r.id && p.granteeId === caller).exists))
          .map(_.id)
          .result
      ).map(_.map(PipelineId(_)).toSet)
    }

  /** HEL-1882: what `user` may do to the pipeline's definition RIGHT NOW (owner, editor, viewer, no access, or the pipeline is
   *  gone), read on the system context with explicit predicates: the start-of-work check of a background write that acts for a
   *  user (an Output backfill, an insight refresh). Separate from [[findByIdShared]], which only says the user can SEE it. */
  def currentWriteAccessInternal(id: PipelineId, user: AuthenticatedUser): Future[WriteAccess] =
    ctx.withSystemContext(PipelineWriteAccess.currentAction(id.value, user.id.value))

  /** Owner-only read. Used for delete / rename where only the pipeline owner
   *  is authorised regardless of any sharing grants.
   *  Returns None for cross-user callers (no existence leak). */
  def findByIdOwned(id: PipelineId, user: AuthenticatedUser): Future[Option[Pipeline]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable
        .filter(r => r.id === id.value && r.ownerId === ownerUuid)
        .result
        .headOption
    ).map(_.map(rowToPipeline))
  }

  /** HEL-1811: every root of a pipeline with its `created_at`, ordered by `position`. Privileged; the patch-set undo's
    * later-roots check (the caller has already resolved the pipeline as the applier's own). */
  def listRootsInternal(id: PipelineId): Future[Vector[PipelineRoot]] = rootRepo.listInternal(id)

  /** HEL-913 task 5.4: every root's `(PipelineRootId, DataSourceId)`, ordered by `position`
    * ascending (R3's cross-root tiebreak) -- the multi-root-aware, ACL-bypassing
    * resolution of a pipeline's root data sources (it replaced the single-root
    * `findPrimaryDataSourceIdInternal`, removed in HEL-1429 once nothing called it). Privileged. */
  def listRootDataSourceIdsInternal(id: PipelineId): Future[Vector[(PipelineRootId, DataSourceId)]] =
    ctx.withSystemContext(
      rootsTable
        .filter(_.pipelineId === id.value)
        .sortBy(_.position)
        .map(r => (r.id, r.dataSourceId))
        .result
    ).map(_.map { case (rid, dsid) => (PipelineRootId(rid), DataSourceId(dsid)) }.toVector)

  /** HEL-1093 (design.md Decision 2a, task 1.5): privileged scalar accessor for
    * `pipelines.last_run_row_count` -- the auto-run trigger path's `lastRunRowCount` supply for
    * `PipelineCostInputGathering.gather`. `analyze`'s own call site gets this value for free from
    * `findSummaryByIdShared`'s ACL-scoped summary; the auto-run path has no such summary in scope
    * (its caller is the dataset writer, not a pipeline-ACL-checked request), so it needs this
    * one-column privileged read instead. Mirrors this file's existing small internal-getter
    * convention (`listRootDataSourceIdsInternal`). */
  def findLastRunRowCountInternal(id: PipelineId): Future[Option[Long]] =
    ctx.withSystemContext(
      pipelinesTable.filter(_.id === id.value).map(_.lastRunRowCount).result.headOption
    ).map(_.flatten)

  /** HEL-914 (production N+1 fix, HEL-865's field report -- 220,197-char response on a
    * 25-source/43-pipeline workspace): the multi-pipeline sibling of
    * [[listRootDataSourceIdsInternal]] -- one round trip for every id in `pipelineIds` instead of
    * one per id. Privileged (`withSystemContext`), on the SAME basis as the single-id method it
    * replaces in `WorkspaceContextService.assemble`'s loop -- it does NOT itself check ownership,
    * exactly like `listRootDataSourceIdsInternal`. The only caller must feed it an id set that is
    * ALREADY owner-scoped (there, `PipelineSummaryResponse.id` values from the owner-scoped
    * `PipelineService.listSummaries` call), never a caller-supplied/unvalidated id set -- the same
    * discipline `laneTreeFromRoots`'s doc calls out, and the precedent this repo's HEL-384 near-miss
    * (a cross-tenant union-source ACL gap) exists to guard against repeating. */
  def listRootDataSourceIdsInternalBatch(
      pipelineIds: Set[PipelineId]
  ): Future[Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]]] =
    if (pipelineIds.isEmpty) Future.successful(Map.empty)
    else {
      val ids = pipelineIds.map(_.value)
      ctx.withSystemContext(
        rootsTable
          .filter(r => r.pipelineId.inSet(ids))
          .sortBy(r => (r.pipelineId, r.position))
          .map(r => (r.pipelineId, r.id, r.dataSourceId))
          .result
      ).map(_.groupBy(_._1).view.mapValues(_.map { case (_, rid, dsid) =>
        (PipelineRootId(rid), DataSourceId(dsid))
      }.toVector).map { case (pid, v) => (PipelineId(pid), v) }.toMap)
    }

  /** Owner-scoped resolution of a pipeline's LOWEST-POSITIONED root's `data_source_id`, for
    * request-bound service methods that must not bypass ACL (mirrors `findByIdOwned`'s contract). */
  def findPrimaryDataSourceIdOwned(id: PipelineId, user: AuthenticatedUser): Future[Option[DataSourceId]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      (for {
        pipeline <- pipelinesTable if pipeline.id === id.value && pipeline.ownerId === ownerUuid
        root     <- rootsTable if root.pipelineId === pipeline.id
      } yield root)
        .sortBy(_.position)
        .map(_.dataSourceId)
        .result
        .headOption
    ).map(_.map(DataSourceId.apply))
  }

  /** Returns the grant role string ("editor" or "viewer") for the caller on
   *  this pipeline, or None if no grant exists.
   *  Used by PipelineService to distinguish editor from viewer for mutation gating. */
  def findGrantRole(id: PipelineId, user: AuthenticatedUser): Future[Option[String]] =
    ctx.withSystemContext(
      permTable
        .filter(p =>
          p.resourceType === "pipeline" &&
          p.resourceId   === id.value   &&
          p.granteeId    === UUID.fromString(user.id.value)
        )
        .map(_.role)
        .result
        .headOption
    )

  /** HEL-1516 (design.md D3): privileged, read-only re-verification that `user` may still preview `id`, made
    * immediately before a preview executes. No pipeline row -> `PipelineGone`; the owner -> `Authorized`; otherwise a
    * `pipeline` grant for the caller -- of role `editor` when `requireEditor` (a closure with an enabled AI step, whose
    * model call is charged to the owner), of any role otherwise -- -> `Authorized`; else `NotAuthorized`.
    * Same owner-or-editor predicate as `PipelineRunRepository.submitterMayRunAction` (a private method there, named
    * here for cross-reference only); the viewer arm exists because HEL-279/HEL-1108 let a viewer preview non-AI closures. */
  def checkPreviewAccessInternal(id: PipelineId, user: AuthenticatedUser, requireEditor: Boolean): Future[PipelineRunRepository.RunAuthorization] = {
    import PipelineRunRepository.RunAuthorization._
    val userUuid = UUID.fromString(user.id.value)
    val action: DBIO[PipelineRunRepository.RunAuthorization] =
      pipelinesTable.filter(_.id === id.value).map(_.ownerId).result.headOption.flatMap {
        case None => DBIO.successful(PipelineGone)
        case Some(ownerUuid) if ownerUuid == userUuid => DBIO.successful(Authorized)
        case Some(_) =>
          val grants = permTable.filter(p => p.resourceType === "pipeline" && p.resourceId === id.value && p.granteeId === userUuid)
          (if (requireEditor) grants.filter(_.role === "editor") else grants).exists.result
            .map(ok => if (ok) Authorized else NotAuthorized)
      }
    // withSystemContext: a read-only access check keyed on the id the preview's findByIdShared just authorized; RLS
    // would hide the owner's pipeline row from a grantee.
    ctx.withSystemContext(action)
  }
}

package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineWriteOps { self: PipelineRepository =>

  import PipelineRepository._

  /** Owner-scoped name update. Returns `None` if the pipeline does not exist
    * or the caller does not own it. */
  def updateName(id: PipelineId, name: String, user: AuthenticatedUser): Future[Option[PipelineSummary]] = {
    val now       = Instant.now()
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable
        .filter(r => r.id === id.value && r.ownerId === ownerUuid)
        .map(r => (r.name, r.updatedAt))
        .update((name, now))
    ).flatMap {
      case 0 => Future.successful(None)
      case _ => findSummaryById(id, user)
    }
  }

  /** Owner-scoped create — HEL-913 task 7.3 (R8): `sourceDataSourceIds` is one root per element,
    * in request order (`position` = index). Validated and resolved SEQUENTIALLY, refusing on the
    * FIRST invalid entry -- a blank id is `Left("sourceId is required and must not be blank")`
    * (no `"not found"` substring, so `PipelineService.create`'s existing `msg.contains("not
    * found")` error-mapping convention correctly surfaces it as 400) with **no ownership lookup
    * performed for that entry** (R8's explicit rule: the HEL-950 empty-seed-id guard does not
    * extend to roots); a non-blank id that doesn't resolve via `findByIdOwned` is
    * `Left(s"Data source not found: ...")` (404, same convention). Never empty (R8/the
    * empty-`roots`-array 400 is enforced by the caller, `PipelineService.create`).
    *
    * HEL-904 task 3.5: no longer mints a DataType — a new pipeline's
    * panel-bindable output is an explicit Output row, created separately
    * (see `PipelineProposalService`'s own Output-creation path, task 3.8).
    * `output_data_type_id` is left `NULL` (V94 relaxed the NOT NULL
    * constraint) for every pipeline created via this path. */
  def create(
      name: String,
      sourceDataSourceIds: Vector[DataSourceId],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[String, PipelineSummary]] = {
    require(sourceDataSourceIds.nonEmpty, "create: sourceDataSourceIds must be non-empty (caller's job to enforce R8's empty-roots 400)")

    def resolveInOrder(remaining: List[DataSourceId], acc: Vector[(DataSourceId, DataSource)]): Future[Either[String, Vector[(DataSourceId, DataSource)]]] =
      remaining match {
        case Nil => Future.successful(Right(acc))
        case id :: rest =>
          if (id.value.trim.isEmpty)
            Future.successful(Left("sourceId is required and must not be blank"))
          else
            // HEL-2238 D1: only the root's id and name are used below, so its stored column list is not read (a Sleeper-sized one parses to ~390 MiB).
            dataSourceRepo.findByIdOwned(id, user).flatMap {
              case None     => Future.successful(Left(s"Data source not found: ${id.value}"))
              case Some(ds) => resolveInOrder(rest, acc :+ ((id, ds)))
            }
      }

    resolveInOrder(sourceDataSourceIds.toList, Vector.empty).flatMap {
      case Left(msg) => Future.successful(Left(msg))
      case Right(dataSources) =>
        val now         = Instant.now()
        val pipelineId  = UUID.randomUUID().toString
        val pipelineRow = PipelineRow(
          id              = pipelineId,
          name            = name,
          lastRunStatus   = None,
          lastRunAt       = None,
          createdAt       = now,
          updatedAt       = now,
          lastRunRowCount = None,
          ownerId         = UUID.fromString(user.id.value),
          tag             = tag
        )
        val rootRows = dataSources.zipWithIndex.map { case ((dsId, _), position) =>
          PipelineRootRepository.PipelineRootRow(UUID.randomUUID().toString, pipelineId, dsId.value, position, now)
        }
        // HEL-1101 task 3.1 (design.md Decision 4): the lock + graph-read + check is prepended
        // to the SAME DBIO chain the row inserts run in, under the SAME `withUserContext` call --
        // never a separate pre-flight `Future` ahead of this call, which would leave a window
        // for a concurrent writer to interleave between the check and the insert. This path has
        // no steps (`create`'s own `req.steps.isEmpty && req.outputs.isEmpty` guard routes here),
        // so it can never itself carry a new `upsertsource` write edge -- `checkExistingGraphAction`
        // verifies the caller's current full visible graph (Decision 2) has no cycle, a fixed
        // two-query check independent of `sourceDataSourceIds.size` (never one query per root).
        val guardedAction =
          PipelineCycleGuard.checkExistingGraphAction(rootRepo, stepRepoForCycleCheck, user.id.value)
            .andThen(DBIO.seq(pipelinesTable += pipelineRow, rootsTable ++= rootRows))
        ctx.withUserContext(user.id.value)(guardedAction).map { _ =>
          val roots = dataSources.zip(rootRows).map { case ((dsId, ds), row) => PipelineRootSummary(row.id, dsId.value, ds.name) }
          val (primaryDsId, primaryDs) = dataSources.head
          Right(PipelineSummary(
            id                   = pipelineId,
            name                 = name,
            sourceDataSourceId   = primaryDsId.value,
            sourceDataSourceName = primaryDs.name,
            roots                = roots,
            lastRunStatus        = None,
            lastRunAt            = None,
            lastRunRowCount      = None,
            lastRunTruncated     = None,
            ownerId              = user.id.value,
            tag                  = tag,
            createdAt            = now.toString,
            updatedAt            = now.toString
          ))
        }.recover {
          case PipelineCycleGuard.PipelineCycleRejected(msg) => Left(msg)
        }
    }
  }

  /** DBIO variant of the pipeline-row-insert half of `create` above (HEL-906 task 3.1,
   *  coordinator ruling D3) -- the caller (`PipelineService.create`'s single-call transactional
   *  path) performs the `dataSourceRepo.findByIdOwned` ownership check as its own `Future` BEFORE
   *  building this action (a read, not a write -- it doesn't need to share the write transaction
   *  for atomicity), then composes this action with the step/Output insert actions that follow
   *  into ONE transaction via `runTransactionally`. `sourceDataSourceName` is passed in rather
   *  than re-resolved here since the caller already has the `DataSource` from that check. */
  /** HEL-913 task 7.3a: multi-root DBIO variant of the pipeline-row-insert half of `create`
    * above -- `dataSources` is one already-ACL-checked `(DataSourceId, DataSource)` pair per
    * root, in request order (`position` = index), mirroring `create`'s own contract but composed
    * into the caller's larger transaction (`PipelineCreateTransaction.createTransactional`) instead of
    * running standalone. Returns the summary AND `rootIds`, the real persisted `PipelineRootId`
    * per root in the SAME order as `dataSources` -- the caller needs these to resolve `roots[]`'s
    * `clientId` (R13) to a real id BEFORE building step/Output insert actions, so a parentless
    * step/root-bound Output can name an explicit root rather than silently attaching to
    * whichever root this method happens to insert first. */
  def createAction(
      name: String,
      dataSources: Vector[(DataSourceId, DataSource)],
      user: AuthenticatedUser,
      tag: Option[String]
  ): DBIO[(PipelineSummary, Vector[PipelineRootId])] = {
    require(dataSources.nonEmpty, "createAction: dataSources must be non-empty (caller's job to enforce R8's empty-roots 400)")
    val now        = Instant.now()
    val pipelineId = UUID.randomUUID().toString
    val pipelineRow = PipelineRow(
      id              = pipelineId,
      name            = name,
      lastRunStatus   = None,
      lastRunAt       = None,
      createdAt       = now,
      updatedAt       = now,
      lastRunRowCount = None,
      ownerId         = UUID.fromString(user.id.value),
      tag             = tag
    )
    val rootRows = dataSources.zipWithIndex.map { case ((dsId, _), position) =>
      PipelineRootRepository.PipelineRootRow(UUID.randomUUID().toString, pipelineId, dsId.value, position, now)
    }
    // HEL-1101 task 3.2 (design.md Decision 4): same "checkExistingGraphAction" shape as `create`
    // above and for the same reason -- `createAction`'s own `req.steps` are inserted separately,
    // afterward, by `buildStepsAction` (see `PipelineCreateTransaction.createTransactional`), and cannot
    // carry an `upsertsource` step (unregistered, `PipelineStepKind.All` rejects it before this
    // ever runs), so there is no same-request write edge this action itself introduces -- only
    // the standing visible graph is checked, prepended to the SAME composed DBIO chain
    // (`runTransactionally`) the caller already builds.
    val guardedInsert =
      PipelineCycleGuard.checkExistingGraphAction(rootRepo, stepRepoForCycleCheck, user.id.value)
        .andThen(DBIO.seq(pipelinesTable += pipelineRow, rootsTable ++= rootRows))
    guardedInsert.map { _ =>
      val roots = dataSources.zip(rootRows).map { case ((dsId, ds), row) => PipelineRootSummary(row.id, dsId.value, ds.name) }
      val (primaryDsId, primaryDs) = dataSources.head
      val summary = PipelineSummary(
        id                   = pipelineId,
        name                 = name,
        sourceDataSourceId   = primaryDsId.value,
        sourceDataSourceName = primaryDs.name,
        roots                = roots,
        lastRunStatus        = None,
        lastRunAt            = None,
        lastRunRowCount      = None,
        lastRunTruncated     = None,
        ownerId              = user.id.value,
        tag                  = tag,
        createdAt            = now.toString,
        updatedAt            = now.toString
      )
      (summary, rootRows.map(r => PipelineRootId(r.id)))
    }
  }

  /** Runs an arbitrary `DBIO` action through the APP pool, wrapped in one transaction scoped
   *  to `userId` (`DbContext.withUserContext`) -- exists so `PipelineService`'s single-call
   *  transactional pipeline-creation path (HEL-906 task 3.1, coordinator ruling D3) can compose
   *  `createAction` above with `PipelineStepRepository.insertInternalAction`/
   *  `OutputRepository.insertInternalAction` into ONE database transaction spanning three
   *  repositories, without exposing `DbContext` itself to the service layer (CONTRIBUTING.md:
   *  "raw `db.run` outside a repository is forbidden" -- this keeps that discipline while still
   *  letting the service layer be the one that KNOWS which actions need to compose).
   *
   *  HEL-906 cycle 7 (coordinator's empirical-experiment ruling): an earlier cycle used
   *  `DbContext.withSystemContext` here (the RLS-bypassing privileged pool), reasoning
   *  analytically that the composed `*Internal` actions "require" it. That reasoning was never
   *  actually tested against a real RLS-enforced (non-superuser) connection. It was tested this
   *  cycle (`PipelineRepositoryRunTransactionallyRlsSpec`, a non-superuser app-pool role) and
   *  the composed chain works unmodified under `withUserContext` -- `pipeline_steps_owner`'s
   *  and `outputs_insert`'s RLS checks both key off `current_setting('app.current_user_id')`/
   *  `owner_id`, which is exactly the same id every row in this composed chain is already
   *  stamped with, so no RLS check ever fires against a mismatched id here. Switched to
   *  `withUserContext` -- this now gets atomicity AND RLS enforcement together, with no
   *  bypass-justification comment needed (there is no bypass). */
  def runTransactionally[R](userId: String)(action: DBIO[R]): Future[R] = ctx.withUserContext(userId)(action)

  /** Owner-scoped delete. pipeline_steps and pipeline_runs cascade on
    * delete via FK constraints (V23, V24); `node_snapshots` has none, so
    * [[PipelineDeletion]] removes the saved rows in the same transaction.
    * Returns `true` only if a row the caller owned was removed. */
  def delete(id: PipelineId, user: AuthenticatedUser): Future[Boolean] = deleteOwned(id, user, DBIO.successful(()))

  /** HEL-562: [[delete]] with `before` run in the same transaction, after the panel locks and while the pipeline exists. */
  def deleteAfter(id: PipelineId, user: AuthenticatedUser)(before: DBIO[Unit]): Future[Boolean] = deleteOwned(id, user, before)

  private def deleteOwned(id: PipelineId, user: AuthenticatedUser, before: DBIO[Unit]): Future[Boolean] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val owned     = pipelinesTable.filter(r => r.id === id.value && r.ownerId === ownerUuid)
    // HEL-1498: once the owner check has found the pipeline, lock the panel rows its output cascade will remove (in
    // id order, including panels on other users' dashboards) before the DELETE; a pipeline the caller does not own
    // locks nothing.
    val action = owned.map(_.id).result.headOption.flatMap {
      case None      => DBIO.successful(0)
      case Some(pid) => PanelRowLocks.lockForDeletion(pipelines = Seq(pid)) andThen before andThen PipelineDeletion.deleteOwnedAction(Seq(pid), ownerUuid)
    }
    ctx.withUserContext(user.id.value)(action.transactionally).map(_ > 0)
  }
}

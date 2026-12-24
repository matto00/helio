package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.sources.{InlineSourceCleanup, StoredSchemaLists, StoredSchemaRef}
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, PipelineSummaryResponse}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}

/** The create path of `PipelineService.create`: request-only root checks, inline-root creation with compensation. Split out of `PipelineService` (HEL-1463). */
private[pipelines] final class PipelineCreateWrites(
    pipelineRepo: PipelineRepository,
    dataSourceRepo: DataSourceRepository,
    inlineSourceCleanup: InlineSourceCleanup,
    support: PipelineServiceSupport,
    rootWrites: PipelineRootWrites,
    createTransaction: PipelineCreateTransaction
)(implicit ec: ExecutionContext) {

  import support.{audit, toSummaryResponse}
  import rootWrites.resolveOneRootSourceId
  import createTransaction.{createTransactional, validateStepCrossOwnerRefs}

  /** `req.steps`/`req.outputs` absent or empty (the pre-existing shape) is unchanged --
   *  a single `pipelineRepo.create` call, exactly as before. HEL-906 task 3.1 (single-call
   *  transactional creation, coordinator ruling D3): when either is non-empty, the pipeline row,
   *  every step (respecting `parentStepId`, resolved against `clientId`s in `req.steps` -- an
   *  unresolvable reference fails the whole call), and every Output (respecting
   *  `nodeStepClientId`, same resolution rule; an invalid `kind`, `DataFieldType.fromString`
   *  rejection, or a `fieldMapping` slot-name violation all fail the whole call) are built inside
   *  ONE Slick transaction (`PipelineRepository.runTransactionally`, `DbContext.withUserContext`
   *  under the hood -- cycle 7's empirical RLS experiment confirmed the composed action runs
   *  correctly under the RLS-enforced app pool, not just the privileged pool cycle 5-6 used) --
   *  a genuine `.transactionally` spanning `PipelineRepository.createAction`/
   *  `PipelineStepRepository.insertInternalAction`/`OutputRepository.insertInternalAction`, not a
   *  create-then-compensate delete for those rows (that was cycle 4's implementation; the coordinator
   *  ruled it out explicitly once the composed `DBIO` action was confirmed to run correctly as one
   *  transaction, and it has been deleted, not patched). HEL-1469's one exception: INLINE ROOT SOURCES
   *  are created by `SourceService`/`DataSourceService` as their own committed writes (with network
   *  I/O after the insert), so they cannot join that transaction; they are created only after every
   *  request-only check has passed and are deleted by [[InlineSourceCompensation.compensating]] if a later
   *  step fails. A validation failure partway
   *  through is signalled by throwing `PipelineCreateValidationFailure` from inside the composed
   *  `DBIO` chain (`DBIO.failed`) -- Slick's `.transactionally` rolls back the ENTIRE transaction
   *  on any failed action in the chain, so a bad step 3 of 5 genuinely leaves zero rows behind,
   *  not "steps 1-2 committed, then a separate delete." The exception is caught once, after the
   *  transaction completes, and converted back to the `ServiceError` it carries. */
  def create(req: CreatePipelineRequest, user: AuthenticatedUser, unit: SchemaUnit, writtenSchemas: Map[DataSourceId, Vector[SchemaField]] = Map.empty): Future[Either[ServiceError, PipelineSummaryResponse]] = {
    if (req.name.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else if (req.roots.isEmpty)
      // HEL-913 R8/task 7.1: an empty `roots` array is a hard 400 -- there is no default
      // (design.md decision 11 "no deprecation"), and never a silent single-implicit-root
      // pipeline the way an absent field once was.
      Future.successful(Left(ServiceError.BadRequest("roots must be a non-empty array")))
    else RequestValidation.validateTag(req.tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(tag) =>
        checkedCreate(req, tag, user, unit, writtenSchemas)
    }
  }

  /** The write ordering of single-call create (HEL-1469). Nothing is written until every check that needs
   *  only the request (plus read-only ownership lookups) has passed: (1) root pass (a) -- root shape and
   *  existing-`sourceId` ownership; (2) transactional path only -- [[PipelineCreatePreflight.run]] and the
   *  ownership half of `validateStepCrossOwnerRefs`; (3) only then are inline root sources created, and from
   *  there every `Left` or failed Future deletes the inline sources this call created
   *  ([[InlineSourceCompensation.compensating]]). */
  private def checkedCreate(req: CreatePipelineRequest, tag: Option[String], user: AuthenticatedUser, unit: SchemaUnit, writtenSchemas: Map[DataSourceId, Vector[SchemaField]]): Future[Either[ServiceError, PipelineSummaryResponse]] = {
    val transactional = req.steps.nonEmpty || req.outputs.nonEmpty
    checkRootsReadOnly(req.roots, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val preflight: Either[ServiceError, Option[PipelineCreatePreflight.RootIndices]] =
          if (transactional) PipelineCreatePreflight.run(req).map(Some(_)) else Right(None)
        preflight match {
          case Left(err) => Future.successful(Left(err))
          case Right(indices) =>
            val ownership = if (transactional) validateStepCrossOwnerRefs(req.steps, user) else Future.successful(Right(()))
            ownership.flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(()) => createWithInlineRoots(req, indices, tag, user, unit, writtenSchemas)
            }
        }
    }
  }

  /** Root pass (a), read-only and in request order: each root's shape (`sourceId` xor inline `type`, blank id,
   *  inline `name`/config/kind) and, for an existing `sourceId`, caller ownership (404). Writes nothing. */
  private def checkRootsReadOnly(roots: Vector[CreatePipelineRootRequest], user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    roots.foldLeft(Future.successful[Either[ServiceError, Unit]](Right(()))) { (accF, root) =>
      accF.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(()) =>
          rootShapeProblem(root) match {
            case Some(err) => Future.successful(Left(err))
            case None =>
              root.sourceId.map(_.trim) match {
                case Some(sid) =>
                  // HEL-2238 D1: ownership only, no stored column list.
                  dataSourceRepo.findByIdOwned(DataSourceId(sid), user).map {
                    case None    => Left(ServiceError.NotFound(s"Data source not found: $sid"))
                    case Some(_) => Right(())
                  }
                case None => Future.successful(Right(()))
              }
          }
      }
    }

  private def rootShapeProblem(req: CreatePipelineRootRequest): Option[ServiceError] = PipelineRootWrites.shapeProblem(req)

  /** Root pass (b) and everything after it, under [[InlineSourceCompensation.compensating]]. */
  private def createWithInlineRoots(
      req: CreatePipelineRequest,
      indices: Option[PipelineCreatePreflight.RootIndices],
      tag: Option[String],
      user: AuthenticatedUser,
      unit: SchemaUnit,
      writtenSchemas: Map[DataSourceId, Vector[SchemaField]]
  ): Future[Either[ServiceError, PipelineSummaryResponse]] = {
    val created = ArrayBuffer.empty[(DataSourceId, Boolean)]
    InlineSourceCompensation.compensating(inlineSourceCleanup, created, user, "create cleanup") {
      createRootSources(req.roots, user, unit, created).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(resolvedRoots) =>
          val dsIds   = resolvedRoots.map(_.id)
          // HEL-2238 D3: the lists this request's own root creations wrote (and any the caller already holds) are used as they are, never read back.
          val written = writtenSchemas ++ resolvedRoots.flatMap(r => r.written.map(r.id -> _))
          indices match {
            case None =>
              // Simple-create path: `pipelineRepo.create` re-checks each id's ownership itself.
              pipelineRepo.create(req.name.trim, dsIds, user, tag).map {
                case Right(summary)                         =>
                  audit("pipeline.create", "pipeline", Some(summary.id), user)
                  Right(toSummaryResponse(summary))
                case Left(msg) if msg.contains("not found") => Left(ServiceError.NotFound(msg))
                case Left(msg)                               => Left(ServiceError.BadRequest(msg))
              }
            case Some(rootIndices) =>
              // The transactional path needs every root's DataSource OBJECT (id and name; D1: no stored list), and, for Outputs only, each root's column list.
              lookupOwnedRoots(dsIds, user).flatMap {
                case Left(err) => Future.successful(Left(err))
                case Right(dataSources) =>
                  withSchemas(req, dataSources.map(_._1), written, user, unit)((roots, secondary) => createTransactional(req, dataSources, roots, secondary, rootIndices, user, tag))
              }
          }
      }
    }
  }

  /** HEL-2238 D2/D3: the column lists the Outputs' column check consumes (and nothing else does): each root's, one per root in request order, and each
   *  join, union or lookup step's secondary source's. None for a create without Outputs (steps or not). A source this request wrote uses its written list;
   *  every other list is read once, all under one claim ([[StoredSchemaLists]], HEL-2239: a second claim would be hold-and-wait), held until `f`'s create
   *  completes. A secondary that is not there is absent, as in analyze. */
  private def withSchemas[A](req: CreatePipelineRequest, dsIds: Vector[DataSourceId], written: Map[DataSourceId, Vector[SchemaField]], user: AuthenticatedUser, unit: SchemaUnit)(
      f: (Vector[Vector[SchemaField]], Map[String, Vector[SchemaField]]) => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] =
    if (req.outputs.isEmpty) f(dsIds.map(_ => Vector.empty), Map.empty)
    else {
      val owned = SchemaScope.Owned(user)
      // HEL-1236: cross-referenced sources already passed `validateStepCrossOwnerRefs` (run by `checkedCreate`), so they are read by id alone.
      val secondary = PipelineStepOwnership.secondarySourceIds(req.steps.map(s => s.`type` -> s.config.compactPrint))
      val refs =
        dsIds.filterNot(written.contains).map(id => StoredSchemaRef(id, owned, Some(ServiceError.NotFound(s"Data source not found: ${id.value}")))) ++
          secondary.filterNot(written.contains).map(StoredSchemaRef(_, SchemaScope.Internal))
      storedLists.withLists(refs, unit) { lists =>
        val secondaryLists = secondary.flatMap(id => written.get(id).orElse(lists.get(id, SchemaScope.Internal)).filter(_.nonEmpty).map(id.value -> _))
        f(dsIds.map(id => written.getOrElse(id, lists.get(id, owned).getOrElse(Vector.empty))), secondaryLists.toMap)
      }
    }

  private val storedLists = new StoredSchemaLists(dataSourceRepo)

  /** Root pass (b): resolves each root in request order via [[PipelineRootWrites.resolveOneRootSourceId]], recording the id of
   *  every inline source it creates in `created` (sequential, so no synchronization is needed). */
  private def createRootSources(
      roots: Vector[CreatePipelineRootRequest],
      user: AuthenticatedUser,
      unit: SchemaUnit,
      created: ArrayBuffer[(DataSourceId, Boolean)]
  ): Future[Either[ServiceError, Vector[PipelineRootWrites.ResolvedRoot]]] =
    roots.foldLeft(Future.successful[Either[ServiceError, Vector[PipelineRootWrites.ResolvedRoot]]](Right(Vector.empty))) { (accF, root) =>
      accF.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(acc) =>
          resolveOneRootSourceId(root, user, unit).map(_.map { resolved =>
            if (root.`type`.isDefined) created += ((resolved.id, InlineSourceCleanup.isImplicitConnectorRoot(root)))
            acc :+ resolved
          })
      }
    }

  private def lookupOwnedRoots(dsIds: Vector[DataSourceId], user: AuthenticatedUser): Future[Either[ServiceError, Vector[(DataSourceId, DataSource)]]] =
    dsIds.foldLeft(Future.successful[Either[ServiceError, Vector[(DataSourceId, DataSource)]]](Right(Vector.empty))) { (accF, dsId) =>
      accF.flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(acc) =>
          dataSourceRepo.findByIdOwned(dsId, user).map {
            case None     => Left(ServiceError.NotFound(s"Data source not found: ${dsId.value}"))
            case Some(ds) => Right(acc :+ ((dsId, ds)))
          }
      }
    }
}

package com.helio.services.patchsets

import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{SchemaField, SchemaReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId}
import com.helio.infrastructure.persistence.sources.SchemaScope
import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.services.pipelines.PipelineStepOwnership
import com.helio.services.sources.{StoredSchemaLists, StoredSchemaRef, StoredSchemaStep}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2239: what the forward pass of a resolved patch set needs from the source rows pool, judged and taken BEFORE its first write. An apply cannot undo
 *  every edit (a delete stays deleted), so a claim refused partway through would leave the set half done.
 *
 *  A set fits when what it keeps to the end (its data-source states, its pipeline creates' stored lists and inline REST lists) plus the most it holds for
 *  one step only (a dropped parsed list, an Output check's lists, an inline root's read or save) fits the pool. The sum does not depend on the order of the
 *  edits, so preview and apply refuse the same sets (too wide) however they are ordered. */
private[patchsets] object PatchSetForwardLists {

  /** The lists the set's pipeline creates use (their existing roots' and secondaries'), by source, together with those the data-source edits kept: the
   *  create takes them as written and reads or claims nothing. Refused (busy, or too wide) with nothing written. */
  def hold(
      resolved: Vector[ResolvedEdit],
      user: AuthenticatedUser,
      context: PatchSetApplyContext,
      unit: SchemaUnit
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, Map[DataSourceId, Vector[SchemaField]]]] = {
    val refs  = laterRefs(resolved, user)
    val lists = new StoredSchemaLists(context.dataSourceRepo)
    val kept  = edited(resolved)
    judge(resolved, refs, lists, context, unit).flatMap {
      case Left(err)         => Future.successful(Left(err))
      case Right(None)       => Future.successful(Right(kept))
      case Right(Some(step)) =>
        lists.readHeld(step, unit).map(_.map(lookup => kept ++ refs.flatMap(ref => lookup.get(ref.id, ref.scope).map(ref.id -> _))))
    }
  }

  /** Preview's side of [[hold]]: the too-wide refusal apply would give, from the stored counts alone. Nothing is read or claimed (preview writes nothing, so
   *  a momentarily busy pool is not its concern). */
  def check(
      resolved: Vector[ResolvedEdit],
      user: AuthenticatedUser,
      context: PatchSetApplyContext,
      unit: SchemaUnit
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, Unit]] =
    judge(resolved, laterRefs(resolved, user), new StoredSchemaLists(context.dataSourceRepo), context, unit).map(_.map(_ => ()))

  def tooWide: ServiceError = SourceReadRefusal.connectorFailure(SchemaReadLimits.TooWideMessage)

  /** The one verdict both sides give, with the plan of the lists to hold (`None`: there are none). */
  private def judge(resolved: Vector[ResolvedEdit], refs: Vector[StoredSchemaRef], lists: StoredSchemaLists, context: PatchSetApplyContext,
      unit: SchemaUnit)(implicit ec: ExecutionContext): Future[Either[ServiceError, Option[StoredSchemaStep]]] = {
    val planned =
      if (refs.isEmpty) Future.successful(Right(None): Either[ServiceError, Option[StoredSchemaStep]])
      else lists.plan(refs).map(_.map(Some(_)))
    planned.flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(step) =>
        outputChecks(resolved, lists, context, unit).map { checks =>
          val stored = step.filterNot(_.ordinary).fold(0L)(_.estimate)
          val inline = resolved.map(_.inlineCost)
          val kept   = unit.stateBytes + inline.map(_.kept).sum
          // Stored lists are held beside an inline root's step; a dropped list and an Output check's were not.
          val brief = Vector(unit.largestBrief, checks, stored + inline.map(_.brief).maxOption.getOrElse(0L)).max
          if (kept <= unit.capacity && brief <= unit.capacity - kept) Right(step) else Left(tooWide)
        }
    }
  }

  /** The most an Output create's check read of lists the data-source edits do not hold. An edit resolved after the check was not held beside it then, and
   *  would be in another order, so it counts here either way. Nothing to add when the set holds no edit's list. */
  private def outputChecks(resolved: Vector[ResolvedEdit], lists: StoredSchemaLists, context: PatchSetApplyContext, unit: SchemaUnit)(implicit
      ec: ExecutionContext
  ): Future[Long] =
    if (unit.stateBytes == 0L) Future.successful(0L)
    else {
      val edits     = resolved.map(_.action).collect { case ResolvedAction.DataSourceUpdate(id, _, _) => id; case ResolvedAction.DataSourceDelete(id, _) => id }.toSet
      val pipelines = resolved.map(_.action).collect { case ResolvedAction.OutputCreate(pipelineId, _) => pipelineId }.distinct
      Future.traverse(pipelines) { pipelineId =>
        PatchSetListReaders.ofPipeline(pipelineId, context).flatMap { ids =>
          lists.plan(ids.filterNot(edits.contains).map(StoredSchemaRef(_, SchemaScope.Internal))).map(_.toOption.filterNot(_.ordinary).fold(0L)(_.estimate))
        }
      }.map(_.maxOption.getOrElse(0L))
    }

  private def edited(resolved: Vector[ResolvedEdit]): Map[DataSourceId, Vector[SchemaField]] =
    PatchSetSourceStates.held(resolved).lists.map { case (id, (_, columns)) => id -> columns }

  /** What the set's pipeline creates read that no data-source edit kept, each source once. */
  private def laterRefs(resolved: Vector[ResolvedEdit], user: AuthenticatedUser): Vector[StoredSchemaRef] = {
    val kept = edited(resolved)
    // Only a create with Outputs reads lists, and only that one can fail for not having them.
    resolved.map(_.action).collect { case ResolvedAction.PipelineCreate(request) if request.outputs.nonEmpty => request }.flatMap { request =>
      request.roots.flatMap(_.sourceId.map(_.trim)).map(id => StoredSchemaRef(DataSourceId(id), SchemaScope.Owned(user))) ++
        PipelineStepOwnership.secondarySourceIds(request.steps.map(s => s.`type` -> s.config.compactPrint)).map(StoredSchemaRef(_, SchemaScope.Internal))
    }.filterNot(ref => kept.contains(ref.id)).distinct
  }
}

package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{PipelineAnalyzeService, ProjectionRefused}
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceColumns, DataSourceId, PipelineId, PipelineRootId, PipelineStep, PipelineStepId}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.ServiceError
import com.helio.services.sources.{StoredSchemaLists, StoredSchemaLookup, StoredSchemaRef, StoredSchemaStep}
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-1625: the analysis of many of the caller's pipelines at once, in a number of statements that does not depend on how many pipelines, steps or
 *  roots there are: `GET /api/pipelines/context-analyze`, the workspace context and the assistant's pipeline detail.
 *
 *  The projection itself is [[PipelineAnalyzeProjection]], shared with `analyze`; this class only prefetches. Reads (design D4): the summaries, then one
 *  batched read each for steps, step root ids and roots, then ONE read of every source the caller owns among the roots and upsert targets and ONE
 *  privileged read of every secondary source.
 *
 *  HEL-2239: the column lists are counted once for the whole request and read once, under one claim on the request's unit. Pipelines are admitted in
 *  order while what the admitted ones read together stays within half the pool; a pipeline that does not fit is left out, never the request failed. */
private[pipelines] final class PipelineContextAnalyzeReads(
    pipelineRepo:     PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo:   DataSourceRepository,
    support:          PipelineServiceSupport
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineContextAnalyzeReads])

  import support.{toAnalyzeStepResponse, toWarningResponse}

  private val storedLists = new StoredSchemaLists(dataSourceRepo)

  /** Every pipeline `GET /api/pipelines` returns for the caller, with the `steps` and `warnings` `analyze` returns for it. The lists stay claimed on
   *  `unit` until the response is written. */
  def contextAnalyzeForOwner(user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, Vector[ContextPipelineAnalysis]]] =
    (for {
      batch <- prefetch(user, only = None)
      step  <- planned(batch.ids.flatMap(batch.refs(_, user)))
      items <- admittedRead(batch, step, user, unit).flatMap { case (admitted, lookup) =>
                 batch.ids.filterNot(admitted.toSet).foreach(id => log.warn("context-analyze: omitting pipeline {}: its column lists do not fit", id.value))
                 val counted = DerivedColumnCharges.newCounted()
                 admitted.foldLeft(Future.successful(Vector.empty[ContextPipelineAnalysis])) { (accF, id) =>
                   accF.flatMap { acc =>
                     val meter = new DerivedColumnCharges(unit, counted)
                     meter.alreadyCharged(lookup.all)
                     // D6: one pipeline's failure omits that item (one WARN naming its id, never step config), not the response.
                     project(batch, id, user, lookup, meter)
                       .map(p => acc :+ ContextPipelineAnalysis(id.value, p.analyzed, p.warnings.map(toWarningResponse), toAnalyzeStepResponse))
                       .recover { case ex =>
                         meter.release()
                         log.warn("context-analyze: omitting pipeline {}: {}", id.value, ex.toString)
                         acc
                       }
                   }
                 }
               }
    } yield Right(items): Either[ServiceError, Vector[ContextPipelineAnalysis]])
      .recover { case ex => Left(PipelineService.classifyDbError(ex)) }

  /** The steps of `ids` as the workspace context and the assistant list them. The lists are claimed on `unit`, which the caller closes as soon as this
   *  answers; each pipeline's derived columns are given back as it is reduced. A pipeline of ordinary size is read by itself when it is not in the
   *  claimed batch, so a full pool never hides it. */
  def contextSteps(user: AuthenticatedUser, ids: Vector[PipelineId], unit: SchemaUnit, graphs: Option[PipelineGraphs]): Future[Map[PipelineId, ContextSteps]] =
    prefetch(user, only = Some(ids.toSet), graphs).flatMap { batch =>
      planned(batch.ids.flatMap(batch.refs(_, user))).flatMap { step =>
        admittedRead(batch, step, user, unit).flatMap { case (admitted, lookup) =>
          val inBatch = admitted.toSet
          val counted = DerivedColumnCharges.newCounted()
          def reduce(id: PipelineId, found: StoredSchemaLookup): Future[ContextSteps] = {
            val meter = new DerivedColumnCharges(unit, counted)
            meter.alreadyCharged(found.all)
            project(batch, id, user, found, meter)
              .map(p => listed(p.analyzed))
              .recover {
                case _: ProjectionRefused => ContextSteps(Vector.empty, Some(ContextSteps.TooWideMessage))
                case ex                   => failed(ex)
              }
              .map { steps => meter.release(); steps }
          }
          val missing = ids.filterNot(batch.ids.toSet).map(id => id -> ContextSteps(Vector.empty, Some(s"Pipeline not found: ${id.value}")))
          batch.ids.foldLeft(Future.successful(missing.toMap)) { (accF, id) =>
            accF.flatMap { acc =>
              val answered =
                if (inBatch(id)) reduce(id, lookup)
                else {
                  val own = step.only(batch.refs(id, user))
                  if (!own.ordinary) Future.successful(ContextSteps(Vector.empty, Some(ContextSteps.TooWideMessage)))
                  else storedLists.readOrdinary(own).flatMap {
                    case Right(found) => reduce(id, found)
                    case Left(err)    => Future.successful(ContextSteps(Vector.empty, Some(err.message)))
                  }
                }
              answered.map(steps => acc + (id -> steps))
            }
          }
        }
      }
    }.recover { case ex => ids.map(_ -> failed(ex)).toMap }

  private def failed(ex: Throwable): ContextSteps = ContextSteps(Vector.empty, Some(Option(ex.getMessage).getOrElse(ex.getClass.getName)))

  private def listed(analyzed: Vector[PipelineAnalyzeService.AnalyzedStep]): ContextSteps = {
    val tooWide = analyzed.map(_.outputSchema.size.toLong).sum > ContextSteps.MaxListedColumns
    val steps = analyzed.map { s =>
      val error = toAnalyzeStepResponse(s.copy(inputSchema = Vector.empty, outputSchema = Vector.empty)).validationError
      ContextStep(s.id, s.position, s.op, if (tooWide) Vector.empty else s.outputSchema, error)
    }
    ContextSteps(steps, Option.when(tooWide)(ContextSteps.TooWideMessage))
  }

  /** The pipelines, in order, whose refs together with those already admitted satisfy `fits`. */
  private def admit(batch: Prefetched, step: StoredSchemaStep, user: AuthenticatedUser)(fits: StoredSchemaStep => Boolean): (Vector[PipelineId], StoredSchemaStep) = {
    val (ids, refs) = batch.ids.foldLeft((Vector.empty[PipelineId], Vector.empty[StoredSchemaRef])) { case ((ids, refs), id) =>
      val more = (refs ++ batch.refs(id, user)).distinct
      if (fits(step.only(more))) (ids :+ id, more) else (ids, refs)
    }
    (ids, step.only(refs))
  }

  /** The claimed read of the admitted pipelines' lists. A refused claim leaves only the pipelines that are together of ordinary size, read without one. */
  private def admittedRead(batch: Prefetched, step: StoredSchemaStep, user: AuthenticatedUser, unit: SchemaUnit): Future[(Vector[PipelineId], StoredSchemaLookup)] = {
    val (admitted, claimedStep) = admit(batch, step, user)(s => s.ordinary || s.estimate <= unit.capacity / 2)
    storedLists.readHeld(claimedStep, unit).flatMap {
      case Right(lookup) => Future.successful((admitted, lookup))
      case Left(_) =>
        val (ordinary, smallStep) = admit(batch, step, user)(_.ordinary)
        storedLists.readOrdinary(smallStep).map {
          case Right(lookup) => (ordinary, lookup)
          case Left(err)     => throw new IllegalStateException(s"lists of ordinary size could not be read: ${err.message}")
        }
    }
  }

  private def planned(refs: Vector[StoredSchemaRef]): Future[StoredSchemaStep] =
    storedLists.plan(refs.distinct).map {
      case Right(step) => step
      case Left(err)   => throw new IllegalStateException(s"a batched read names no source as required: ${err.message}")
    }

  private def graphsOf(ids: Set[PipelineId]): Future[PipelineGraphs] =
    for {
      steps   <- pipelineStepRepo.listByPipelineInternalBatch(ids)
      rootIds <- pipelineStepRepo.rootIdsOfBatch(ids)
      roots   <- pipelineRepo.listRootDataSourceIdsInternalBatch(ids)
    } yield PipelineGraphs(steps, rootIds, roots)

  /** `graphs` are the caller's, already read for these ids; without them they are read here. */
  private def prefetch(user: AuthenticatedUser, only: Option[Set[PipelineId]], graphs: Option[PipelineGraphs] = None): Future[Prefetched] =
    for {
      summaries <- pipelineRepo.listSummaries(user, None)
      // D5: the batch assumes caller == owner (`ownerRootSchemas = None`). `listSummaries` is owner-only today; a
      // pipeline it ever returned that the caller does not own is skipped so the MCP analyzes it per pipeline, which
      // shapes a grantee's answer correctly, rather than silently skipping grantee shaping here.
      (owned, notOwned) = summaries.partition(_.ownerId == user.id.value)
      _ = notOwned.foreach(s => log.warn("context-analyze: skipping pipeline {} not owned by the caller", s.id))
      ids    = owned.map(s => PipelineId(s.id)).filter(id => only.forall(_.contains(id)))
      graph  <- graphs.fold(graphsOf(ids.toSet))(Future.successful)
      stepsByPipeline = graph.steps
      rootsByPipeline = graph.roots
      ownedIds     = sourceIdsOwned(ids, stepsByPipeline, rootsByPipeline)
      secondaryIds = secondarySourceIds(ids, stepsByPipeline)
      ownedRows    <- dataSourceRepo.findByIdsOwned(rawIds(ownedIds), user)
      internalRows <- dataSourceRepo.findByIdsInternal(rawIds(secondaryIds))
    } yield Prefetched(ids, stepsByPipeline, graph.rootIds, rootsByPipeline, ownedRows, internalRows)

  private def project(batch: Prefetched, id: PipelineId, user: AuthenticatedUser, lookup: StoredSchemaLookup, meter: DerivedColumnCharges) = {
    def resolver(rows: Map[DataSourceId, DataSource], scope: SchemaScope): PipelineAnalyzeProjection.Resolver = raw =>
      // The same lookup the single read does: the id as stored, compared as text; a malformed id simply misses.
      Future.fromTry(Try(rows.get(raw).map(row => lookup.get(raw, scope).fold(row)(DataSourceColumns.attach(row, _)))))
    val owned = resolver(batch.ownedRows, SchemaScope.Owned(user))
    val resolvers = PipelineAnalyzeProjection.Resolvers(
      rootSourceAsCaller  = owned,
      upsertTargetAsOwner = owned, // caller == owner (D5): the one owner-scoped map serves both
      secondarySource     = resolver(batch.internalRows, SchemaScope.Internal)
    )
    val steps        = batch.steps.getOrElse(id, Vector.empty)
    val rootIdOfStep = batch.rootIds.getOrElse(id, Map.empty[PipelineStepId, PipelineRootId])
    PipelineAnalyzeProjection.fetch(steps, batch.roots.getOrElse(id, Vector.empty), resolvers).map { fetched =>
      PipelineAnalyzeProjection.project(steps, rootIdOfStep, fetched, ownerSchemas = None, meter)
    }
  }

  /** Raw (untrimmed) ids the single read would have looked up as the caller: every root source and every
   *  existing-source upsert target. */
  private def sourceIdsOwned(
      ids:             Vector[PipelineId],
      stepsByPipeline: Map[PipelineId, Vector[PipelineStep]],
      rootsByPipeline: Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]]
  ): Set[String] =
    ids.flatMap { id =>
      rootsByPipeline.getOrElse(id, Vector.empty).map(_._2.value) ++ upsertTargetIds(stepsByPipeline.getOrElse(id, Vector.empty))
    }.toSet

  private def secondarySourceIds(ids: Vector[PipelineId], stepsByPipeline: Map[PipelineId, Vector[PipelineStep]]): Set[String] =
    ids.flatMap(id => stepsByPipeline.getOrElse(id, Vector.empty).flatMap(secondaryIdOf)).toSet

  private def secondaryIdOf(step: PipelineStep): Option[String] =
    Try(PipelineAnalyzeService.secondarySourceIdOf(step.kind, PipelineStepConfigCodec.encode(step))).toOption.flatten

  private def upsertTargetIds(steps: Vector[PipelineStep]): Seq[String] =
    UpsertTargetAnalysis.targetIdsOf(steps.map(s => (s.id.value, s.kind, PipelineStepConfigCodec.encode(s)))).map(_._2)

  /** The ids go to the by-id reads exactly as named: `data_sources.id` is `TEXT` and is compared as text, so any
   *  string is a safe bound parameter and one that matches no source is simply absent (as in `analyze`). */
  private def rawIds(raw: Set[String]): Set[DataSourceId] = raw.map(DataSourceId(_))

  private case class Prefetched(
      ids: Vector[PipelineId],
      steps: Map[PipelineId, Vector[PipelineStep]],
      rootIds: Map[PipelineId, Map[PipelineStepId, PipelineRootId]],
      roots: Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]],
      ownedRows: Map[DataSourceId, DataSource],
      internalRows: Map[DataSourceId, DataSource]
  ) {
    /** The lists pipeline `id` is projected from: its roots as the caller sees them, its secondaries privileged. */
    def refs(id: PipelineId, user: AuthenticatedUser): Vector[StoredSchemaRef] =
      roots.getOrElse(id, Vector.empty).map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.Owned(user)) } ++
        steps.getOrElse(id, Vector.empty).flatMap(secondaryIdOf).distinct.map(raw => StoredSchemaRef(DataSourceId(raw), SchemaScope.Internal))
  }
}

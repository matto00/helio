package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.engine.{NodeDependencyClosure, PipelineAnalyzeService}
import com.helio.domain.model.{DataSource, DataSourceId, PipelineId, PipelineStep}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2288: what one node of a pipeline reads, and whether any of it is billed per read. The unit is the node, not the pipeline: its
 *  reads are the roots its dependency closure starts from, and the source input of every ENABLED join, union or lookup in that closure.
 *  The client holds the same rule; `shared-test-fixtures/billed-source-editor/nodes.json` is tested on both sides. */
object BilledNodeReads {

  val PreviewRefusal: String =
    "These rows come from a source that bills for every read, so a preview does not read it. Run the pipeline, then read the Output's rows."
  val SampleRefusal: String = "This source bills for every read. Ask for the sample to load it."

  final case class Reads(rootIds: Vector[String], secondarySourceIds: Vector[String])

  /** The source a join, union or lookup step reads as its second input; `None` for a lane input and every other step. */
  def secondarySourceIdOf(step: PipelineStep): Option[String] =
    PipelineAnalyzeService.secondarySourceIdOf(step.kind, PipelineStepConfigCodec.encode(step))

  /** The reads of a step node. A parentless step with no recorded root belongs to the first root, as the engine resolves it. A disabled
   *  step passes its input on and reads no second source, but the roots its closure starts from are still read. */
  def ofStep(steps: Vector[PipelineStep], target: PipelineStep, rootIdOfStep: Map[String, String], firstRootId: String): Reads = {
    val closure = NodeDependencyClosure.closureOf(steps, target)
    Reads(
      rootIds = closure.filter(_.parentStepId.isEmpty).map(s => rootIdOfStep.getOrElse(s.id.value, firstRootId)).distinct,
      secondarySourceIds = closure.filter(_.enabled).flatMap(secondarySourceIdOf).distinct
    )
  }

  /** The reads of a root-bound node (an Output on the source itself). */
  def ofRoot(rootId: String): Reads = Reads(Vector(rootId), Vector.empty)

  /** The roots to hand the engine for a node with these reads, or `Left` when the node reads a billed source. `billed` says whether a
   *  source id is billed. A billed root the node does not read is left out, so evaluating the node does not read it; otherwise every
   *  root is kept (the engine needs the full set for a lane that crosses roots). */
  def rootsFor(reads: Reads, roots: Vector[(String, DataSource)], billed: Set[String]): Either[ServiceError, Vector[(String, DataSource)]] = {
    val billedRootIds = roots.collect { case (rootId, ds) if ConnectorRegistry.billedPerRead(ds.kind) => rootId }.toSet
    if (reads.rootIds.exists(billedRootIds) || reads.secondarySourceIds.exists(billed)) Left(ServiceError.SourceReadBilled(PreviewRefusal))
    else if (billedRootIds.nonEmpty) Right(roots.filter { case (rootId, _) => reads.rootIds.contains(rootId) })
    else Right(roots)
  }

  /** [[rootsFor]] for a step node, reading the step-to-root map only when there is more than one root to choose from. */
  def rootsForStep(
      pipelineId: PipelineId,
      steps: Vector[PipelineStep],
      target: PipelineStep,
      roots: Vector[(String, DataSource)],
      stepRepo: PipelineStepRepository,
      dataSourceRepo: DataSourceRepository
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, Vector[(String, DataSource)]]] = {
    val rootIdOfStep: Future[Map[String, String]] =
      if (roots.sizeIs > 1) stepRepo.rootIdsOf(pipelineId).map(_.map { case (stepId, rootId) => stepId.value -> rootId.value })
      else Future.successful(Map.empty)
    rootIdOfStep.flatMap { ids =>
      val reads = ofStep(steps, target, ids, roots.head._1)
      billedAmong(reads.secondarySourceIds, dataSourceRepo).map(rootsFor(reads, roots, _))
    }
  }

  /** The billed sources the pipeline uses, as a root (`rootSourceIds`) or as a step input, enabled or not; `None` when there is none.
   *  A stored step config that cannot be decoded leaves the roots only (the preview of such a pipeline fails as before). */
  def billedSourceIds(
      pipelineId: PipelineId,
      rootSourceIds: Vector[String],
      stepRepo: PipelineStepRepository,
      dataSourceRepo: DataSourceRepository
  )(implicit ec: ExecutionContext): Future[Option[Vector[String]]] =
    stepRepo
      .listByPipelineInternal(pipelineId)
      .map(_.flatMap(secondarySourceIdOf))
      .recover { case _: IllegalStateException => Vector.empty[String] }
      .flatMap { secondaries =>
        val used = (rootSourceIds ++ secondaries).distinct
        billedAmong(used, dataSourceRepo).map(billed => Some(used.filter(billed)).filter(_.nonEmpty))
      }

  /** Which of `sourceIds` are of a billed kind. Privileged: only the kind is used. A source that is not found is not billed (the read
   *  of it fails on its own). */
  def billedAmong(sourceIds: Vector[String], dataSourceRepo: DataSourceRepository)(implicit ec: ExecutionContext): Future[Set[String]] =
    Future
      .traverse(sourceIds.distinct)(id => dataSourceRepo.findByIdForRunInternal(DataSourceId(id)).map(_.filter(ds => ConnectorRegistry.billedPerRead(ds.kind)).map(_ => id)))
      .map(_.flatten.toSet)
}

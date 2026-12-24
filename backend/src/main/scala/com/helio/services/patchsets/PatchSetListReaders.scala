package com.helio.services.patchsets

import com.helio.api.protocols.patchsets.Edit
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, PipelineStepConfigCodec}
import com.helio.domain.model.{DataSourceId, PipelineId}
import com.helio.services.pipelines.PipelineStepOwnership
import PatchSetApplyServiceJson._

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2239 D7: the sources whose column lists a set reads besides their own edits: a pipeline create with Outputs reads its roots' and secondaries', an
 *  Output create those of its pipeline. A data-source edit keeps its parsed list only for these. Judged over the whole set, so the order of the edits makes
 *  no difference to what is held. It decides memory only: an edit it cannot make sense of fails in its own resolver. */
private[patchsets] object PatchSetListReaders {

  def of(edits: Vector[Edit], ctx: PatchSetApplyContext)(implicit ec: ExecutionContext): Future[Set[DataSourceId]] =
    if (!edits.exists(e => e.target.kind == "dataSource" && e.op != "create")) Future.successful(Set.empty)
    else
      Future.traverse(edits.filter(_.op == "create")) { edit =>
        edit.target.kind match {
          case "pipeline" => Future.successful(ofCreate(edit))
          case "output"   => edit.target.parentId.map(_.trim).filter(_.nonEmpty).fold(Future.successful(Vector.empty[DataSourceId]))(id => ofPipeline(PipelineId(id), ctx))
          case _          => Future.successful(Vector.empty[DataSourceId])
        }
      }.map(_.flatten.toSet)

  private def ofCreate(edit: Edit): Vector[DataSourceId] =
    PatchSetResolverSupport.decodeCreatePatch[CreatePipelineRequest](edit, 0).toOption.filter(_.outputs.nonEmpty).fold(Vector.empty[DataSourceId]) { request =>
      request.roots.flatMap(_.sourceId.map(_.trim)).map(DataSourceId(_)) ++
        PipelineStepOwnership.secondarySourceIds(request.steps.map(s => s.`type` -> s.config.compactPrint))
    }

  /** A saved pipeline's roots and secondaries: what an Output check of it reads. */
  def ofPipeline(pipelineId: PipelineId, ctx: PatchSetApplyContext)(implicit ec: ExecutionContext): Future[Vector[DataSourceId]] =
    (for {
      roots <- ctx.pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
      steps <- ctx.pipelineStepRepo.listByPipelineInternal(pipelineId)
    } yield roots.map(_._2).toVector ++ PipelineStepOwnership.secondarySourceIds(steps.map(s => s.kind -> PipelineStepConfigCodec.encode(s))))
      .recover { case NonFatal(_) => Vector.empty } // not a pipeline id: the Output edit's own resolver says so
}

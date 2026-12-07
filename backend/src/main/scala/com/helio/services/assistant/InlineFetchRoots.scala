package com.helio.services.assistant

import com.helio.api.protocols.patchsets.{Edit, PatchSet, PatchSetProtocol}
import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.model.DataSourceKind

import scala.util.Try

/** The one decision of which patch-set roots make a live request: a `pipeline` `create` edit's inline `rest_api` or `sql` root
 *  (no non-blank `sourceId`, canonical kind, its config present). `PatchSetPreviewService` dry-runs exactly these roots
 *  (`PipelineRootDryRun.rootSchema`), and it is the only patch-set edit that fetches a source (HEL-1862 design D10). Both the
 *  assistant's patch-set gate and the refinement gate walk it, so the decode and the "which roots fetch" rule cannot drift. */
private[services] object InlineFetchRoots extends PatchSetProtocol {

  sealed trait Fetching
  final case class Rest(config: RestApiConfigPayload) extends Fetching
  final case class Sql(config: SqlSourceConfigPayload) extends Fetching

  /** One fetching root and where it sits in the patch set. */
  final case class Located(editIndex: Int, rootIndex: Int, root: Fetching) {
    /** `edits[i].roots[j]:`, the location a refusal message starts with. */
    def location: String = s"edits[$editIndex].roots[$rootIndex]:"
  }

  /** Every fetching root, in (edit, root) order. */
  def of(patchSet: PatchSet): Iterator[Located] =
    patchSet.edits.iterator.zipWithIndex.flatMap { case (edit, i) => inEdit(edit, i) }

  private def inEdit(edit: Edit, editIndex: Int): Iterator[Located] =
    if (edit.target.kind != "pipeline" || edit.op != "create") Iterator.empty
    else
      // The same decode the resolver runs; a patch that does not decode is refused by the preview itself, before any fetch.
      edit.createPatch.flatMap(json => Try(createPipelineRequestFormat.read(json)).toOption).iterator.flatMap { request =>
        request.roots.iterator.zipWithIndex.flatMap { case (root, rootIndex) =>
          if (root.sourceId.exists(_.trim.nonEmpty)) None
          else
            DataSourceKind.canonicalize(root.`type`.getOrElse("")) match {
              case DataSourceKind.RestApi => root.restConfig.map(c => Located(editIndex, rootIndex, Rest(c)))
              case DataSourceKind.Sql     => root.sqlConfig.map(c => Located(editIndex, rootIndex, Sql(c)))
              case _                      => None
            }
        }
      }
}

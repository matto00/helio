package com.helio.services.assistant

import com.helio.api.protocols.patchsets.{Edit, PatchSet, PatchSetProtocol}
import com.helio.api.protocols.pipelines.CreatePipelineRootRequest
import com.helio.domain.model.DataSourceKind

import scala.util.Try

/** HEL-1862 (skeptic-final-1.md CR1, design D10): `propose_patch_set` previews every edit, and a `pipeline` `create` edit
 *  with an INLINE `rest_api` or `sql` root makes `PatchSetPreviewService` start a live request to the model's own url or
 *  host (`PipelineRootDryRun.rootSchema`, charged preview). That is the only patch-set edit that fetches a source
 *  (audited in design D10), so it gets the same rule `propose_pipeline` has: the identical root config must already have
 *  passed the gated `test_connection` this turn. This runs BEFORE `preview`, so a refusal makes no request at all. */
private[assistant] object AssistantPatchSetGate extends PatchSetProtocol {

  /** The refusal message for the first inline rest/sql root of a `pipeline` create edit that is not in `verified`, if any. */
  def firstUnverifiedRoot(patchSet: PatchSet, verified: Set[VerifiedConfig]): Option[String] =
    patchSet.edits.zipWithIndex.iterator.flatMap { case (edit, i) => unverifiedRoot(edit, i, verified) }.nextOption()

  private def unverifiedRoot(edit: Edit, editIndex: Int, verified: Set[VerifiedConfig]): Option[String] =
    if (edit.target.kind != "pipeline" || edit.op != "create") None
    else
      // The same decode the resolver runs; a patch that does not decode is refused by the preview itself, before any fetch.
      edit.createPatch.flatMap(json => Try(createPipelineRequestFormat.read(json)).toOption).flatMap { request =>
        request.roots.zipWithIndex.iterator.flatMap { case (root, rootIndex) => unverified(root, verified).map(_ => message(editIndex, rootIndex)) }.nextOption()
      }

  private def unverified(root: CreatePipelineRootRequest, verified: Set[VerifiedConfig]): Option[Unit] =
    if (root.sourceId.exists(_.trim.nonEmpty)) None
    else
      DataSourceKind.canonicalize(root.`type`.getOrElse("")) match {
        case DataSourceKind.RestApi => root.restConfig.filterNot(c => verified.contains(VerifiedConfig.Rest(c))).map(_ => ())
        case DataSourceKind.Sql     => root.sqlConfig.filterNot(c => verified.contains(VerifiedConfig.Sql(c))).map(_ => ())
        case _                      => None
      }

  private def message(editIndex: Int, rootIndex: Int): String =
    s"propose_patch_set: edits[$editIndex].roots[$rootIndex]: call test_connection with this exact config before proposing it"
}

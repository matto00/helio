package com.helio.api.protocols.patchsets

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import com.helio.api.protocols.dashboards.{DashboardProtocol, UpdateDashboardRequest}
import com.helio.api.protocols.panels.{PanelProtocol, UpdatePanelRequest}
import com.helio.api.protocols.pipelines.{OutputProtocol, PipelineProtocol, PipelineStepProtocol, UpdateOutputRequest, UpdatePipelineRequest, UpdatePipelineStepRequest}
import com.helio.api.protocols.sources.{DataSourceProtocol, UpdateDataSourceRequest}
import com.helio.domain.patchsets.PatchSetTargetKinds
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json._
import scala.collection.mutable

//
// A patch set describes N targeted edits across one or more EXISTING
// resources (panel/dashboard/dataSource/pipeline/pipelineStep/output) so a
// conversational refinement can be previewed and applied atomically. Unlike
// DashboardProposal/PipelineProposal, every update/delete edit references an
// EXISTING resource id. Nothing is applied here — a future apply path
// (HEL-406 and sibling tickets) consumes this artifact. The wire shape
// matches schemas/patch-sets/patch-set.schema.json. Mirrors PipelineProposalProtocol's
// hand-written, absent-optional-tolerant reader.
//
// HEL-907 task 1.2: `output` added as a target.kind (node/output/placement
// operations, design.md/spec "Patch-set operations target nodes, outputs,
// and placements") — "node" is the pre-existing `pipelineStep` kind (a
// PipelineStep IS a node) and "placement" is the pre-existing `panel` kind
// (an OutputPanel IS a placement) under their original names; only `output`
// itself was missing.
//
// HEL-914 task 5.1/D3: `EditTarget` gains `parentId`, closing the gap that
// used to block a `create` op for any child resource (a create request body
// carries no parent id — the real route takes it from the URL path, and
// `EditTarget` had no field for one). `pipelineStep` create is the first
// (and, in this change, only) consumer: a lane is a `pipelineStep` create
// naming its parent PIPELINE via `target.parentId` (the step-level tree
// shape — which EXISTING step it branches off — is carried inside the
// `createPatch` body's own `parentStepId`, exactly like `POST
// /pipelines/:id/steps`). `output` create stays UNIMPLEMENTED even though
// the parent-id gap that used to explain its absence is now closed —
// nothing in this change exercises an `output` create, and an untested op
// is worse than a documented absence (task 5.4); it is a natural follow-up
// once something needs it, not a remaining impossibility.

/** `fingerprint` (HEL-1458) is an opaque `v1:` content hash of the target's editable state, issued by
 *  preview and by refinement; apply refuses with 409 when it no longer matches. Optional so a caller that
 *  sends none keeps today's behaviour, and rejected on a `create` edit at resolution (never in the reader). */
final case class EditTarget(
    kind: String,
    id: Option[String],
    parentId: Option[String] = None,
    fingerprint: Option[String] = None,
    // HEL-1639 D2: a short name a CREATE edit may carry so a LATER edit of the same set can refer to what it creates
    // (a panel create binds `config.outputId` to `"$ref:<ref>"`). Never persisted; omitted on the wire when absent.
    ref: Option[String] = None
)

/** `op`'s `update`-patch is decoded into exactly ONE of the six `Option`
 *  fields below, selected by `target.kind` — the same multi-`Option`-field-
 *  behind-one-shared-wire-key pattern `PipelineProposalSource` uses for its
 *  four inline-source configs (design.md D1). Every field reuses an
 *  existing, already-tested `Update*Request` case class + `RootJsonFormat`
 *  verbatim — no new per-kind DTO. `createPatch` stays untyped
 *  (`Option[JsValue]`) for `op: create` — typed decoding against the
 *  matching `Create*Request` is an apply-time concern (design.md D2,
 *  HEL-406). All seven patch-carrier fields are `None` for `op: delete`. */
// HEL-904 task 3.3: `dataTypePatch`/`UpdateDataTypeRequest` REMOVED outright
// (not retargeted to an `output` field) -- per design.md's delivery-strategy
// table, `schemas/patch-sets/*` and this wire contract's eventual `output`
// target kind are P1.4's job (HEL-907), not this ticket's; this ticket only
// removes `dataType`/`metric` as valid target kinds (design.md's removal
// list groups `PatchSetApplyService` under "branches deleted", not
// "retargeted to Outputs", unlike its four sibling services in task 3.2).
final case class Edit(
    target: EditTarget,
    op: String,
    panelPatch: Option[UpdatePanelRequest],
    dashboardPatch: Option[UpdateDashboardRequest],
    dataSourcePatch: Option[UpdateDataSourceRequest],
    pipelinePatch: Option[UpdatePipelineRequest],
    pipelineStepPatch: Option[UpdatePipelineStepRequest],
    createPatch: Option[JsValue],
    // HEL-907 task 1.2: the `output` target.kind's update-patch, mirroring every sibling field's
    // reuse of an existing, already-tested Update*Request verbatim. Defaulted (unlike every
    // sibling *Patch field) and placed LAST so every pre-existing positional `Edit(...)`
    // construction site (many, across several test files) keeps compiling unchanged — Scala only
    // allows omitting a TRAILING defaulted positional param.
    outputPatch: Option[UpdateOutputRequest] = None
)

/** `proposalId` (HEL-1522): server-minted by refinement and the assistant so an apply can be made once per proposal.
 *  Optional; a patch set without it is applied exactly as before. */
final case class PatchSet(summary: Option[String], edits: Vector[Edit], proposalId: Option[String] = None)

trait PatchSetProtocol
    extends SprayJsonSupport
    with DefaultJsonProtocol
    with PanelProtocol
    with DashboardProtocol
    with DataSourceProtocol
    with PipelineProtocol
    with PipelineStepProtocol
    with OutputProtocol {

  /** Hand-written (not `jsonFormatN`) so `parentId` is TOLERATED absent at the wire level
   *  (task 6b.4d) — every update/delete target omits it, and decoding must not fail just
   *  because it's missing. Whether `parentId` is REQUIRED (a `create` targeting a child kind)
   *  is a validation-time concern enforced by the resolver (`PatchSetPipelineStepResolvers.resolvePipelineStepCreate`), never a decode failure
   *  here. The writer omits an absent `parentId` rather than emitting `null`, mirroring `id`'s
   *  own existing `Option` write convention on this same type. */
  implicit val editTargetFormat: RootJsonFormat[EditTarget] = new RootJsonFormat[EditTarget] {
    def write(t: EditTarget): JsValue = {
      val fields = mutable.Map[String, JsValue]("kind" -> JsString(t.kind))
      t.id.foreach(v => fields("id") = JsString(v))
      t.parentId.foreach(v => fields("parentId") = JsString(v))
      t.fingerprint.foreach(v => fields("fingerprint") = JsString(v))
      t.ref.foreach(v => fields("ref") = JsString(v))
      JsObject(fields.toMap)
    }
    def read(json: JsValue): EditTarget = {
      val obj = json.asJsObject
      EditTarget(
        kind     = obj.fields.get("kind").map(_.convertTo[String]).getOrElse(curatedDecodeError("edit target 'kind' is required")),
        id       = obj.fields.get("id").map(_.convertTo[String]),
        parentId = obj.fields.get("parentId").map(_.convertTo[String]),
        fingerprint = obj.fields.get("fingerprint").map(_.convertTo[String]),
        ref      = obj.fields.get("ref").map(_.convertTo[String])
      )
    }
  }

  // Recognized `target.kind`/`op` values — mirrors
  // schemas/patch-sets/patch-set.schema.json's EditTarget.kind and Edit.op enums.
  // HEL-904 task 3.3: `dataType` is REMOVED outright (metric was never a
  // recognized kind here to begin with). HEL-907 task 1.2: `output` added.
  private val recognizedKinds = PatchSetTargetKinds.AllSet
  private val recognizedOps = Set("update", "delete", "create")

  /** HEL-1907 (design.md D1): `PATCH /api/data-sources/:id` now takes `config`, but a refinement's dataSource update stays name-only. An extra
   *  key used to be silently dropped by `jsonFormat1`; it now refuses the whole patch-set. The message names `config` (a fixed word) and never
   *  echoes any other key, so no request input reaches the client. */
  private def dataSourceNameOnly(patch: JsValue): UpdateDataSourceRequest = patch match {
    case o: JsObject if o.fields.contains("config")          => curatedDecodeError("a dataSource update patch may carry only 'name'; 'config' cannot be edited by a refinement")
    case o: JsObject if !o.fields.keySet.subsetOf(Set("name")) => curatedDecodeError("a dataSource update patch may carry only 'name'")
    case other                                                => other.convertTo[UpdateDataSourceRequest]
  }

  /** Hand-written (not `jsonFormatN`) so the reader can validate `op`/
   *  `target.kind`, enforce non-blank `target.id` for `op: update`/`delete`
   *  (design.md D3), and dispatch the shared `"patch"` wire key into the ONE
   *  `Option` field matching `target.kind` for `op: update` (design.md D1);
   *  the writer re-collapses whichever field is populated back onto that
   *  same key (mirrors `pipelineProposalSourceFormat`'s write). */
  implicit val editFormat: RootJsonFormat[Edit] = new RootJsonFormat[Edit] {
    def write(e: Edit): JsValue = {
      val fields = mutable.Map[String, JsValue](
        "target" -> e.target.toJson,
        "op"     -> JsString(e.op)
      )
      e.panelPatch.foreach(v => fields("patch") = v.toJson)
      e.dashboardPatch.foreach(v => fields("patch") = v.toJson)
      e.dataSourcePatch.foreach(v => fields("patch") = v.toJson)
      e.pipelinePatch.foreach(v => fields("patch") = v.toJson)
      e.pipelineStepPatch.foreach(v => fields("patch") = v.toJson)
      e.outputPatch.foreach(v => fields("patch") = v.toJson)
      e.createPatch.foreach(v => fields("patch") = v)
      JsObject(fields.toMap)
    }

    def read(json: JsValue): Edit = {
      val obj = json.asJsObject

      val op = obj.fields
        .get("op")
        .map(_.convertTo[String])
        .getOrElse(curatedDecodeError("edit 'op' is required"))
      if (!recognizedOps.contains(op))
        curatedDecodeError(s"edit 'op' must be one of ${recognizedOps.mkString(", ")}")

      val target = obj.fields
        .get("target")
        .map(_.convertTo[EditTarget])
        .getOrElse(curatedDecodeError("edit 'target' is required"))
      if (!recognizedKinds.contains(target.kind))
        curatedDecodeError(
          s"edit target.kind must be one of ${PatchSetTargetKinds.AllList}"
        )

      if ((op == "update" || op == "delete") && target.id.forall(_.trim.isEmpty))
        curatedDecodeError(s"edit target.id is required when op is '$op'")

      // HEL-406 design.md D6: HEL-403's carried-over follow-up. A `delete`
      // edit's `patch` is unused (per this file's own header doc); a
      // populated `"patch"` key on a delete edit is rejected here — the
      // layer that actually has the signal — rather than silently discarded
      // before `Edit` is constructed, mirroring the `target.id` enforcement
      // just above (same file, same reader, same error style).
      if (op == "delete" && obj.fields.contains("patch"))
        curatedDecodeError("edit 'patch' must not be present when op is 'delete'")

      val patch = obj.fields.get("patch")

      val (panelPatch, dashboardPatch, dataSourcePatch, pipelinePatch, pipelineStepPatch, outputPatch, createPatch) =
        op match {
          case "update" =>
            target.kind match {
              case "panel"        => (patch.map(_.convertTo[UpdatePanelRequest]), None, None, None, None, None, None)
              case "dashboard"    => (None, patch.map(_.convertTo[UpdateDashboardRequest]), None, None, None, None, None)
              case "dataSource"   => (None, None, patch.map(dataSourceNameOnly), None, None, None, None)
              case "pipeline"     => (None, None, None, patch.map(_.convertTo[UpdatePipelineRequest]), None, None, None)
              case "pipelineStep" =>
                (None, None, None, None, patch.map(_.convertTo[UpdatePipelineStepRequest]), None, None)
              case "output" =>
                (None, None, None, None, None, patch.map(_.convertTo[UpdateOutputRequest]), None)
              case _ => (None, None, None, None, None, None, None)
            }
          case "create" => (None, None, None, None, None, None, patch)
          case _        => (None, None, None, None, None, None, None)
        }

      Edit(
        target            = target,
        op                = op,
        panelPatch        = panelPatch,
        dashboardPatch    = dashboardPatch,
        dataSourcePatch   = dataSourcePatch,
        pipelinePatch     = pipelinePatch,
        pipelineStepPatch = pipelineStepPatch,
        createPatch       = createPatch,
        outputPatch       = outputPatch
      )
    }
  }

  /** `summary`/`edits` — spray-json's built-in `Option` handling covers
   *  `summary` absent (design.md D4); `edits` missing raises the standard
   *  `DeserializationException`, matching `DashboardProposal`'s own
   *  precedent (`jsonFormat2`, no custom reader). */
  implicit val patchSetFormat: RootJsonFormat[PatchSet] = new RootJsonFormat[PatchSet] {
    private val base = jsonFormat3(PatchSet.apply)
    def write(p: PatchSet): JsValue = base.write(p)

    /** `proposalId` is read leniently: a non-string value from a model is dropped rather than failing the decode.
     *  Its UUID shape is enforced only where it is consumed (apply), never here, because this format also decodes
     *  preview, refinement and `propose_patch_set` input. */
    def read(json: JsValue): PatchSet = json match {
      case JsObject(fields) =>
        base.read(JsObject(fields.get("proposalId") match {
          case Some(_: JsString) | None => fields
          case Some(_)                  => fields - "proposalId"
        }))
      case other => base.read(other)
    }
  }
}

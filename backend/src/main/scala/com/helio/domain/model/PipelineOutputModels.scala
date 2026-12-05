package com.helio.domain.model

import com.helio.domain.engine.SchemaField
import java.time.Instant
import spray.json._

// HEL-1983: pipeline roots, pipelines, step/run ids, node references, Outputs, binary refs and image uploads,
// moved verbatim from `model.scala` (same package: no import-site change).

/** HEL-913 (multi-root pipelines): a pipeline no longer has exactly one source
 *  -- it has N roots, each independently loaded from `dataSourceId` and
 *  ordered by `position` (the cross-root tiebreak, R3). `Pipeline` itself no
 *  longer carries a source reference at all; every source binding lives on
 *  its own `PipelineRoot` row, resolved via [[PipelineRootRepository]]. */
final case class PipelineRootId(value: String) extends AnyVal

final case class PipelineRoot(
    id: PipelineRootId,
    pipelineId: PipelineId,
    dataSourceId: DataSourceId,
    position: Int,
    createdAt: Instant
)

final case class Pipeline(
    id: PipelineId,
    name: String,
    lastRunStatus: Option[String],
    lastRunAt: Option[Instant],
    createdAt: Instant,
    updatedAt: Instant,
    ownerId: UserId,
    // HEL-366: optional free-form grouping tag, set only at create time.
    tag: Option[String] = None
)

final case class PipelineStepId(value: String) extends AnyVal
final case class PipelineRunId(value: String) extends AnyVal

/** HEL-904 (Outputs remodel) — an Output is a panel-bindable projection of a
 *  single pipeline node, replacing the DataType/Metric split (design.md
 *  "Output model"). Additive-only at this task (1.1): repositories,
 *  rewiring, and the retirement of `Pipeline.outputDataTypeId` land in later
 *  tasks (§1.5, §3.5). */
final case class OutputId(value: String) extends AnyVal

/** A reference to the pipeline node (a step, or one of the pipeline's roots)
 *  this Output/NodeSnapshot projects. `stepId = None` means "one of the
 *  pipeline's raw root rows, before any step" — mirrors
 *  `PipelineStep.parentStepId`'s `None` = "trunk root" convention.
 *
 *  HEL-913 (design.md R12): `rootId` names WHICH root when `stepId` is
 *  `None` -- under multi-root, `stepId = None` alone is ambiguous ("every
 *  root", not "the root"). Defaulted to `None` so every pre-existing
 *  construction site keeps compiling; `OutputRepository.rowToDomain`
 *  populates it from the persisted `root_id` column (V98's CHECK guarantees
 *  it is `Some` whenever `stepId` is `None`, for a row written after V98). */
final case class NodeRef(pipelineId: PipelineId, stepId: Option[PipelineStepId], rootId: Option[PipelineRootId] = None)


final case class Output(
    id: OutputId,
    name: String,
    ownerId: UserId,
    node: NodeRef,
    kind: OutputKind,
    createdAt: Instant,
    updatedAt: Instant,
    // HEL-904 task 3.12: the Output's derived `{name, type}` schema (persisted on the `outputs`
    // row, `OutputRepository.OutputRow.schema`) -- added here, defaulted to `Vector.empty`, so
    // every pre-existing direct `Output(...)` constructor call (tests, `OutputRepository`'s own
    // `rowToDomain`/`insertInternal`) keeps compiling unchanged; only `OutputRepository` needs to
    // actually populate it.
    schema: Vector[SchemaField] = Vector.empty
)

// `PipelineStep` ADT lives in `Pipeline.scala` (sealed trait + 10 typed
// subtypes). The pre-CS2c-3a flat case class is removed.

/** Row-correlated metadata for a `binary-ref` field value (HEL-217). A
 *  derived secondary index over the same metadata already present in the
 *  field's inline JSONB value in `node_snapshots.data` — never an
 *  independent read path for row data. See `BinaryRefRepository`.
 *
 *  HEL-904 (task 3.4): re-keyed from `dataTypeId` to `(pipelineId,
 *  nodeStepId)` — the dev DB showed the only live row keys to a
 *  pipeline-output type, and there is no companion-type writer to key
 *  against a `dataSourceId` instead (see design.md's `binary_refs` row and
 *  cycle 8's own `2.8` finding). `nodeStepId = None` means the pipeline's
 *  trunk root (mirrors `NodeSnapshotRepository`'s same convention). */
final case class BinaryRef(
    id: String,
    pipelineId: String,
    nodeStepId: Option[String],
    rowIndex: Int,
    fieldName: String,
    storageKey: String,
    mimeType: String,
    filename: String,
    sizeBytes: Long,
    createdAt: Instant
)

final case class ImageUploadId(value: String) extends AnyVal

/** Standalone panel-literal image upload metadata (HEL-246). Unlike
 *  [[BinaryRef]] (keyed by `pipelineId`/`nodeStepId` post-HEL-904, not a companion-DataType
 *  row either anymore) this has no pipeline/run parent at all — it is a direct-owner
 *  upload backing an Image panel's `imageUrl`, served back unauthenticated
 *  via `GET /api/uploads/image/:id`. See design.md Decision 1. */
final case class ImageUpload(
    id: ImageUploadId,
    ownerId: UserId,
    storageKey: String,
    mimeType: String,
    filename: String,
    sizeBytes: Long,
    createdAt: Instant
)

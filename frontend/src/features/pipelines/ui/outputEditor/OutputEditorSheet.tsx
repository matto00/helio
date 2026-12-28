// Output editor sheet (task 5.1) -- kind + name + capabilities-at-node-driven
// mapping shell, built from `BindingEditor.tsx` (design.md decision 3). Opens
// against either an existing `Output` (edit) or a target step id with no
// Output yet (create). Owns its own save/create/delete + live-preview
// plumbing; `PipelineDetailPage` only owns open/close state.
//
// The per-kind editor state lives in `useOutputKindState.ts` (seeded from
// `configPatch.ts`'s `openingParams`); config assembly in `buildOutputConfig.ts`;
// the Configuration card, Preview card, footer and placements list in their
// own files beside this one. This file keeps the top-level fields and the
// save/create/delete lifecycle.

import { useEffect, useId, useMemo, useState, type ReactNode } from "react";

import { AskPanel } from "../../../ask/ui/AskPanel";
import { Modal } from "../../../../shared/ui/index";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { toChartFieldTypes } from "../../../../utils/chartTimeAxis";
import type { Output, OutputKind } from "../../types/output";
import type { AggregateConfig } from "../../types/pipelineStep";
import {
  useOutputImmediateActions,
  type OutputActions,
} from "../../hooks/useOutputImmediateActions";
import { isDraftOutput } from "../../state/draftOutputs";
import type { Step } from "../../types/step";
import { aggColumnOptions, columnOptions } from "./outputConfigTypes";
import { buildAggregateTailConfigs, canAddAsTailWithAggregate } from "./buildOutputConfig";
import { HistoryPayloadsField } from "./HistoryPayloadsField";
import { sameIdSet } from "./insightNode";
import { useInsightEditorState } from "./useInsightEditorState";
import { INSIGHT_MAX_READ_OUTPUTS } from "./outputConfigTypes";
import { OutputEditorFooter } from "./OutputEditorFooter";
import { OutputKindConfigCard } from "./OutputKindConfigCard";
import { OutputPlacementsList } from "./OutputPlacementsList";
import { OutputSheetPreviewCard } from "./OutputSheetPreviewCard";
import { useOutputKindState } from "./useOutputKindState";
import { useOutputSavedStatus } from "./useOutputSavedStatus";
import { useOutputSheetNode } from "./useOutputSheetNode";
import { draftSheetState, type OutputSheetDraft, type OutputSheetSample } from "./outputSheetDraft";
import "./OutputEditorSheet.css";

import { OutputSheetTopFields } from "./OutputSheetTopFields";
import { useOutputSheetActions } from "./useOutputSheetActions";

interface OutputEditorSheetProps {
  open: boolean;
  onClose: () => void;
  pipelineId: string;
  /** The Output being edited, or `null` when creating a new one. */
  output: Output | null;
  /** Target step for a NEW Output (`undefined` = pipeline root). Ignored when
   *  `output` is set (an existing Output's `nodeStepId` is immutable here). */
  createTargetStepId?: string;
  /** Every trunk/tail step, for the create-time step picker (task 4.4). */
  steps: Step[];
  /** task 5.6 -- "Add as tail with aggregate": creates a new `aggregate`
   *  pipeline step as a tail off `nodeStepId`, then this Output on the new
   *  step. Only meaningful while creating (an existing Output's node is
   *  immutable in this sheet). Omitted in contexts that don't wire it (e.g.
   *  tests exercising other slots) -- the affordance simply doesn't render. */
  onAddAsTailWithAggregate?: (
    parentStepId: string,
    aggregateConfig: AggregateConfig,
    outputPayload: { kind: string; name: string; config: Record<string, unknown> },
  ) => Promise<Output>;
  /** HEL-946 Bug C(2) — runs the pipeline from the never-materialized
   *  warning banner's affordance. Omitted in contexts that don't wire it
   *  (e.g. tests), same convention as `onAddAsTailWithAggregate`. */
  onRunPipeline?: () => void;
  /** HEL-1733 D3: the page's routed Output writes (a draft entry while a draft exists, an immediate write otherwise). Omitted in
   *  contexts that do not wire the page (tests): the sheet then writes immediately itself. */
  actions?: OutputActions;
  /** HEL-1733: given only while a pipeline draft exists. Save/Delete then record draft entries, the columns and preview come from the
   *  draft, and nothing is written or read by a draft-only id. */
  draft?: OutputSheetDraft;
  /** HEL-2288: the browser's rows, previewed instead of a server read when the node reads a billed source. */
  sample?: OutputSheetSample;
  /** HEL-1744: the signed-in user owns this pipeline (never "created the Output"). With the free tier it shows the insight
   *  card's upsell, since renders are charged to the pipeline owner. Omitted in contexts that do not know: no upsell. */
  isPipelineOwner?: boolean;
  /** HEL-1794: a viewer (or a role not yet known): the fields are disabled, the footer is "Close" only, the title does not say "Edit". */
  readOnly?: boolean;
}

export function OutputEditorSheet({
  open,
  onClose,
  pipelineId,
  output,
  createTargetStepId,
  steps,
  onAddAsTailWithAggregate,
  onRunPipeline,
  actions,
  draft,
  sample,
  isPipelineOwner = false,
  readOnly = true,
}: OutputEditorSheetProps) {
  const immediate = useOutputImmediateActions(pipelineId);
  const write = actions ?? immediate;
  const isCreate = output === null;
  // A created Output has no server row (its id is a client id): treated like a create for every stored-resource read.
  const hasServerRow = !isCreate && output !== null && !isDraftOutput(output);
  const kindHintId = useId();

  const [nodeStepId, setNodeStepId] = useState<string | undefined>(
    isCreate ? createTargetStepId : output?.nodeStepId,
  );
  const [kind, setKind] = useState<OutputKind>((output?.kind as OutputKind) ?? "chart");
  const [name, setName] = useState(output?.name ?? "");
  // HEL-1331 -- seeded from the stored opt-in; sent on Save only when the user changed it (below).
  const [historyPayloads, setHistoryPayloads] = useState(output?.config?.historyPayloads === true);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirmingDelete, setConfirmingDelete] = useState(false);

  // Re-seed the TOP-LEVEL fields whenever a different Output/create-target opens. The per-kind
  // state (`useOutputKindState`) is seeded once per mount, so a caller that swaps Outputs must
  // remount the sheet -- `PipelineDetailPage` keys it by Output id.
  useEffect(() => {
    if (!open) return;
    setNodeStepId(isCreate ? createTargetStepId : output?.nodeStepId);
    setKind((output?.kind as OutputKind) ?? "chart");
    setName(output?.name ?? "");
    setHistoryPayloads(output?.config?.historyPayloads === true);
    setSaveError(null);
    setConfirmingDelete(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, output?.id]);

  const { capabilities, typing, previewRows, billed, sampleTruncated } = useOutputSheetNode({
    open,
    pipelineId,
    output,
    nodeStepId,
    steps,
    draft,
    sample,
  });

  const previewFieldTypes = useMemo(
    () => toChartFieldTypes(capabilities?.columns.map((c) => ({ name: c.name, type: c.dataType }))),
    [capabilities],
  );

  const { placements, neverMaterialized } = useOutputSavedStatus(open, !hasServerRow, output);

  // HEL-1744 D2 -- the insight card's candidates, node and same-node default.
  const { insightCandidates, insightNode, insightDefaultReads, tier } = useInsightEditorState({
    pipelineId,
    output,
    nodeStepId,
    isCreate,
    draft,
  });

  const config = useMemo(() => output?.config ?? {}, [output]);
  const kindState = useOutputKindState(
    config,
    capabilities ? capabilities.columns.map((c) => c.name) : [],
    (output?.kind as OutputKind) ?? "chart",
    insightDefaultReads,
  );
  const insightTicked = kindState.insightReads;
  const insightTooMany =
    kind === "insight" &&
    insightTicked !== null &&
    !sameIdSet(insightTicked, insightDefaultReads) &&
    insightTicked.length > INSIGHT_MAX_READ_OUTPUTS;
  // HEL-1307 -- a rule the server would reject blocks Save (the editor mirrors the server's checks).
  const rulesInvalid =
    (kind === "metric" || kind === "collection" || kind === "table") &&
    kindState.conditionalFormats.hasErrors(kind);

  const fieldOptions = columnOptions(capabilities);
  const aggFieldOptions = aggColumnOptions(capabilities);
  // HEL-1311 -- the server's own "numeric for a chart value" list (the `yAxis` slot's eligibility).
  const numericColumns = capabilities?.capabilities.chart?.eligibleColumns.yAxis ?? [];

  const { handleSave, handleDelete } = useOutputSheetActions({
    output,
    kind,
    kindState,
    historyPayloads,
    capabilities,
    insightDefaultReads,
    write,
    nodeStepId,
    name,
    setSaving,
    setSaveError,
    onClose,
  });

  const { stepOptions, needsStepPick, saveWaits, hint } = draftSheetState({
    draft,
    steps,
    isCreate,
    nodeStepId,
    kind,
    typing,
  });

  // task 5.6 -- "Add as tail with aggregate": only meaningful while
  // creating, against a real node (an aggregate step needs a `parentStepId`
  // -- the pipeline root has no step id to attach off), for the two kinds
  // that carry aggregation fields in this sheet.
  const canAddTailWithAggregate =
    isCreate &&
    Boolean(nodeStepId) &&
    Boolean(onAddAsTailWithAggregate) &&
    canAddAsTailWithAggregate(kindState.params(kind));

  async function handleAddTailWithAggregate() {
    if (!onAddAsTailWithAggregate || !nodeStepId) return;
    const built = buildAggregateTailConfigs(kindState.params(kind), capabilities);
    if (!built) return;
    setSaving(true);
    setSaveError(null);
    try {
      await onAddAsTailWithAggregate(nodeStepId, built.aggregateConfig, {
        kind,
        name: name.trim() || "Untitled output",
        config: built.outputConfig,
      });
      onClose();
    } catch {
      setSaveError("Failed to add tail with aggregate.");
    } finally {
      setSaving(false);
    }
  }

  // HEL-1794: a viewer sees the same fields inside a disabled fieldset (full-strength values, default cursor).
  const readOnlyFence = (children: ReactNode) =>
    readOnly ? (
      <fieldset className="output-editor-sheet__fieldset output-editor-sheet--readonly" disabled>
        {children}
      </fieldset>
    ) : (
      children
    );

  return (
    <Modal
      title={
        readOnly
          ? (output?.name ?? "Output")
          : isCreate
            ? "New output"
            : `Edit ${output?.name ?? "output"}`
      }
      open={open}
      onClose={onClose}
      size="lg"
      footer={
        <OutputEditorFooter
          readOnly={readOnly}
          isCreate={isCreate}
          confirmingDelete={confirmingDelete}
          onDeleteClick={() => (confirmingDelete ? void handleDelete() : setConfirmingDelete(true))}
          placements={placements}
          saving={saving}
          onClose={onClose}
          canAddTailWithAggregate={canAddTailWithAggregate}
          onAddTailWithAggregate={() => void handleAddTailWithAggregate()}
          onSave={() => void handleSave()}
          saveBlocked={
            rulesInvalid ||
            (kind === "chart" && (kindState.binCountInvalid || kindState.referenceMarksInvalid)) ||
            insightTooMany ||
            saveWaits
          }
        />
      }
    >
      {readOnlyFence(
        <>
          <OutputSheetTopFields
            name={name}
            setName={setName}
            isCreate={isCreate}
            nodeStepId={nodeStepId}
            setNodeStepId={setNodeStepId}
            draft={draft}
            stepOptions={stepOptions}
            needsStepPick={needsStepPick}
            kind={kind}
            setKind={setKind}
            kindHintId={kindHintId}
            hint={hint}
          />

          <OutputKindConfigCard
            kind={kind}
            kindState={kindState}
            aggFieldOptions={aggFieldOptions}
            fieldOptions={fieldOptions}
            numericColumns={numericColumns}
            insight={
              kind === "insight"
                ? {
                    candidates: insightCandidates,
                    node: insightNode,
                    showUpsell: isPipelineOwner && tier === "free",
                    tooMany: insightTooMany,
                  }
                : undefined
            }
          />

          {/* An insight has no row payload to store (HEL-1740: its config accepts no `historyPayloads`). */}
          {!isCreate && kind !== "insight" && (
            <div className="output-editor-sheet__group output-editor-sheet__group--card">
              <h3 className="output-editor-sheet__edit-section-heading">History</h3>
              <HistoryPayloadsField
                checked={historyPayloads}
                onChange={setHistoryPayloads}
                available={output?.historyPayloadsAvailable === true}
                limits={output?.historyPayloadLimits}
              />
            </div>
          )}
        </>,
      )}

      <OutputSheetPreviewCard
        kind={kind}
        kindState={kindState}
        rows={previewRows}
        neverMaterialized={neverMaterialized}
        fieldTypes={previewFieldTypes}
        onRunPipeline={onRunPipeline}
        readOnly={readOnly}
        pipelineId={pipelineId}
        billed={billed}
        sampleTruncated={sampleTruncated}
      />

      {/* HEL-1746: only an Output with a saved server row can be asked about (never create mode, never a draft Output whose
          id is a client id). Pin is disabled with a reason while a pipeline draft exists. */}
      {hasServerRow && output !== null && (
        <details className="output-editor-sheet__group output-editor-sheet__group--card">
          <summary className="disclosure-summary tap-expand-44">Ask about this Output</summary>
          <AskPanel scope={{ kind: "output", id: output.id }} draftActive={draft !== undefined} />
        </details>
      )}

      {!isCreate && placements && <OutputPlacementsList placements={placements} />}

      <InlineError error={saveError} />
    </Modal>
  );
}

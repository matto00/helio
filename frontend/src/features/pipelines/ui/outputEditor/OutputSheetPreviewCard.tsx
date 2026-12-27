// The editor sheet's Preview card: the never-materialized banner plus the live preview pane
// (extracted verbatim from `OutputEditorSheet.tsx`).

import { useRef } from "react";

import type { ChartFieldTypes } from "../../../../utils/chartTimeAxis";
import { SAMPLE_CAVEAT } from "../../../sources/utils/describeSampleLabel";
import type { NodeSample } from "../../state/nodeSample";
import { BilledPreviewNotice, replacesPreview } from "./BilledPreviewNotice";
import type { OutputKind, RunResult } from "../../types/output";
import { VIEWER_COPY, copyFor } from "../viewerCopy";
import { OutputPreviewPane } from "./OutputPreviewPane";
import type { OutputKindState } from "./useOutputKindState";

interface OutputSheetPreviewCardProps {
  kind: OutputKind;
  kindState: OutputKindState;
  rows: RunResult | undefined;
  neverMaterialized: boolean | null;
  /** HEL-1305: the node's column types, so the preview plots a timestamp x like the dashboard. */
  fieldTypes?: ChartFieldTypes | null;
  onRunPipeline?: () => void;
  /** HEL-1794: the never-run paragraph does not invite a viewer to run the pipeline. */
  readOnly?: boolean;
  /** HEL-2288: the node reads a billed source. */
  pipelineId?: string;
  billed?: NodeSample;
  sampleTruncated?: boolean;
}

export function OutputSheetPreviewCard({
  kind,
  kindState,
  rows,
  neverMaterialized,
  fieldTypes,
  onRunPipeline,
  readOnly = true,
  pipelineId = "",
  billed,
  sampleTruncated = false,
}: OutputSheetPreviewCardProps) {
  const headingRef = useRef<HTMLHeadingElement>(null);
  const {
    chartType,
    chartFieldMapping,
    groupBy,
    chartAggFn,
    yField,
    chartOptionsState,
    annotationState,
    referenceMarks,
    tableCols,
    metricField,
    metricAggFn,
    metricLabelState,
    metricUnitState,
    metricFormat,
    markdownContent,
    conditionalFormats,
  } = kindState;
  return (
    <div className="output-editor-sheet__group output-editor-sheet__group--card">
      <h3 ref={headingRef} className="output-editor-sheet__edit-section-heading" tabIndex={-1}>
        Preview
      </h3>
      {neverMaterialized && (
        // HEL-946 Bug C(2) -- the preview below re-runs the node live and
        // always shows current data, which is why it can look fine even
        // though a dashboard panel bound to this SAVED Output currently
        // shows "No data available": this node has never had a successful
        // pipeline run since the Output was added, so nothing has been
        // written to its saved snapshot yet. Distinct from a genuinely
        // empty result (that case renders no banner at all).
        <div className="output-editor-sheet__data-section" role="status">
          <p className="output-editor-sheet__field-hint">
            {copyFor(VIEWER_COPY.outputNeverRun, !readOnly)}
          </p>
          {onRunPipeline && (
            <button
              type="button"
              className="ui-modal-btn ui-modal-btn--secondary"
              onClick={onRunPipeline}
            >
              Run pipeline
            </button>
          )}
        </div>
      )}
      {billed !== undefined && replacesPreview(billed) ? (
        <BilledPreviewNotice pipelineId={pipelineId} sample={billed} focusRef={headingRef} />
      ) : (
        <OutputPreviewPane
          kind={kind}
          rows={rows}
          loading={billed?.state === "loading"}
          chartType={chartType}
          chartFieldMapping={chartFieldMapping}
          chartGroupBy={groupBy}
          chartAggFn={chartAggFn}
          chartYField={yField}
          chartOptions={chartOptionsState}
          referenceMarks={referenceMarks}
          chartFieldTypes={fieldTypes}
          chartAnnotation={
            annotationState.mode === "literal" ? annotationState.literalValue : undefined
          }
          tableColumns={tableCols.columns.filter((c) => c.visible).map((c) => c.key)}
          metricField={metricField}
          metricAggFn={metricAggFn}
          metricLabel={
            metricLabelState.mode === "literal" ? metricLabelState.literalValue : undefined
          }
          metricUnit={metricUnitState.mode === "literal" ? metricUnitState.literalValue : undefined}
          metricFormat={metricFormat}
          markdownContent={markdownContent}
          metricConditionalFormats={
            kind === "metric" ? conditionalFormats.validRulesFor("metric") : undefined
          }
        />
      )}
      {sampleTruncated && billed !== undefined && !replacesPreview(billed) && (
        <p className="output-editor-sheet__field-hint">{SAMPLE_CAVEAT}</p>
      )}
    </div>
  );
}

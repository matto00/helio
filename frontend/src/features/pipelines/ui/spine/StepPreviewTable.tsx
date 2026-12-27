// StepPreviewTable -- HEL-1579 (design.md D8): the rows after the selected step, under the focused editor.
// Header: "Rows after step <n>", the row count (mono), the step's schema-diff chips and the step's output
// schema chips (moved here from the footer; `OutputSchemaDisclosure` above the existing threshold).
// Columns carry their data type (from analyze) in the header. States: loading (skeleton rows), error
// (`role=alert`, the named `STEP_CONFIG_INVALID` reason as the card tray shows it), empty, a disabled step
// (rows pass through unchanged, no fetch) and a step still being created (no fetch).
//
// HEL-1631: while a draft exists (`draft.active`) the table shows the step's DRAFT rows, computed in the browser, with the
// "live" marker (DESIGN.md §11: only on a surface recomputed from the draft), an updating or stale caption, and the rows
// that were not in the step's previous frame flashed once. No step-preview request is sent then; the saved-config fetch is
// keyed on the SAVED step only, so a draft edit and Discard never refetch.
//
// HEL-2288: a step that reads a source billed per read shows the rows evaluated over the loaded sample (header word "sample",
// never "live" without a draft), or the offer to load it, and sends no step-preview request.
//
// The component is keyed by the selected step id, so every selection mounts it fresh and fetches fresh.

import { isDraftClientId } from "../../state/draftOps";
import { useMemo, useRef } from "react";

import { DataGrid, Skeleton } from "../../../../shared/ui/index";
import type { ColumnDef } from "../../../../shared/ui/index";
import { SCHEMA_FIELD_VIEWER_SMALL_THRESHOLD } from "../../../../shared/ui/useSchemaFieldSearch";
import { orderColumns } from "../../../panels/state/columnOrder";
import { frameSchema } from "../../evaluator";
import type { Frame } from "../../evaluator";
import { SampleNotLoaded } from "../../../sources/ui/SampleNotLoaded";
import { isSourceReadBilled } from "../../../sources/services/sourceReadBilled";
import type { NodeSample } from "../../state/nodeSample";
import { JoinedSampleLines } from "./JoinedSampleLines";
import { rowKey, useRowFlash } from "./useRowFlash";
import { useStepPreviewFetch, type SavedPreviewCache } from "../../hooks/useStepPreviewFetch";
import { fetchStepPreview } from "../../services/pipelineService";
import { foldOrderRenamesOf } from "../../state/draftColumnOrder";
import { draftSchemaFields } from "../../state/draftSchemaFields";
import type { DraftStepView } from "../../state/draftStepView";
import type { InFlightDedupe } from "../../state/inFlightDedupe";
import { isTempStepId, renamesOf } from "../../state/stepNarrowing";
import type { SchemaField } from "../../types/pipelineStep";
import type { Step } from "../../types/step";
import { OutputSchemaDisclosure } from "../OutputSchemaDisclosure";
import { StepSchemaDiffChips } from "../StepSchemaDiffChips";
import "./StepPreviewTable.css";

/** The draft side of the table (HEL-1631). */
export interface StepPreviewDraft {
  /** A draft exists: show draft rows, send no step-preview request. */
  active: boolean;
  /** This step's draft view; `undefined` while it is not computed yet. */
  view: DraftStepView | undefined;
  /** The step as saved (its config and flag key the saved-preview fetch); `undefined` for a step the saved pipeline lacks. */
  savedStep: Step | undefined;
  /** The step's frame in the SAVED pipeline over the same sample: what the first edit is compared against for the flash. */
  baseRows: Frame | undefined;
  /** Saved previews already fetched on this page (see `SavedPreviewCache`). */
  savedCache: SavedPreviewCache;
  /** HEL-1732: the column order the draft frame is shown in (see `draftColumnOrder`); `undefined` falls back to the frame's own. */
  columnOrder?: readonly string[];
  /** HEL-2288: set when the step reads a source billed per read; `view` is then given with or without a draft. */
  billed?: NodeSample;
  /** HEL-2288: the server refused a saved preview as a billed read the page did not know about. */
  onReadRefused?: () => void;
}

interface StepPreviewTableProps {
  pipelineId: string;
  step: Step;
  /** HEL-1631: the draft state; absent where no draft can exist. */
  draft?: StepPreviewDraft;
  /** 1-based number within the step's lane (the "step <n>" in the header). */
  stepNumber: number;
  /** The step's index in its lane, folded into the refetch fingerprint so a reorder refreshes. */
  stepIndex: number;
  /** One bit per step (HEL-412 Decision 8): toggling any step can change what this prefix executes. */
  enabledBits: string;
  analyzeSchema: SchemaField[];
  analyzeOutputSchema: SchemaField[];
  /** False while a created draft is still on the anchor-derived fallback schema (HEL-1340). */
  hasOwnAnalyze: boolean;
  isCreating: boolean;
  /** Page-scoped in-flight-only dedupe, keyed here by step id + config fingerprint (design.md D8). */
  dedupe: InFlightDedupe;
  /** Resolves once every pending step save has settled (design.md D8). */
  beforeFetch: () => Promise<void>;
}

/** The one key both preview grids carry (the saved rows and the draft rows), so React keeps the grid mounted across the switch. */
const PREVIEW_GRID_KEY = "preview-grid";

export function StepPreviewTable({
  pipelineId,
  step,
  stepNumber,
  stepIndex,
  enabledBits,
  analyzeSchema,
  analyzeOutputSchema,
  hasOwnAnalyze,
  isCreating,
  dedupe,
  beforeFetch,
  draft,
}: StepPreviewTableProps) {
  const isDraft = isTempStepId(step.id);
  // The saved-config fetch follows the SAVED step (HEL-1631 D7a): a draft edit never changes what it asks for.
  const fetchStep = draft?.savedStep ?? step;
  const draftActive = draft !== undefined && draft.active;
  const billed = draft?.billed;
  // Whether the rows are the ones evaluated in the browser rather than the saved preview.
  const evaluated = draftActive || billed !== undefined;
  // A step the draft created has no saved rows to fetch: its rows are the draft's (HEL-1684).
  const canFetch =
    fetchStep.enabled &&
    !isCreating &&
    !isDraft &&
    !isDraftClientId(step.id) &&
    billed === undefined;
  const titleRef = useRef<HTMLHeadingElement>(null);
  const configFingerprint = `${stepIndex}:${enabledBits}:${JSON.stringify(fetchStep.config)}`;

  const { previewRows, previewRowCount, previewError } = useStepPreviewFetch({
    pipelineId,
    stepId: step.id,
    stepEnabled: fetchStep.enabled,
    active: canFetch,
    paused: draftActive,
    cache: draft?.savedCache,
    configFingerprint,
    fetcher: (pid, sid) =>
      dedupe
        .run(`${sid}:${configFingerprint}`, () => fetchStepPreview(pid, sid))
        .catch((err: unknown) => {
          if (isSourceReadBilled(err)) draft?.onReadRefused?.();
          throw err;
        }),
    beforeFetch,
  });

  const columns = useMemo<ColumnDef[] | undefined>(
    () =>
      analyzeOutputSchema.length > 0
        ? analyzeOutputSchema.map((f) => ({ key: f.name, header: f.name, headerType: f.type }))
        : undefined,
    [analyzeOutputSchema],
  );

  const view = evaluated ? draft?.view : undefined;
  const draftFrame = view?.rows ?? null;
  // The flash (design.md D8): rows of this step's new frame that were not in its previous frame.
  const flash = useRowFlash(draftActive, draftFrame, draft?.baseRows);
  // HEL-2288: nothing to show until someone asks for the read.
  const offersSample =
    step.enabled &&
    billed !== undefined &&
    (billed.state === "waiting" || billed.state === "failed" || billed.offer.length > 0);

  // HEL-1777: the draft grid's real render condition, read by the grid and the schema chips so they cannot drift.
  const showsDraftGrid =
    step.enabled &&
    !isCreating &&
    !isDraft &&
    evaluated &&
    !offersSample &&
    draftFrame !== null &&
    view?.status !== "notPreviewed";

  // HEL-1732: the draft's column order (declared source order, the step handlers' placement, saved analyze for server-resolved
  // steps), never the arrival order of the rows' keys; a name it lacks follows in code-unit order (`orderColumns`). HEL-1777:
  // one field list (name + type) feeds both the grid and the chips.
  const draftFields = useMemo<SchemaField[] | undefined>(() => {
    if (!showsDraftGrid || draftFrame === null) return undefined;
    return draftSchemaFields({
      frame: draftFrame,
      names: orderColumns(frameSchema(draftFrame), draft?.columnOrder ?? []),
      savedOutput: analyzeOutputSchema,
      savedInput: analyzeSchema,
      renames: foldOrderRenamesOf(step),
    });
  }, [showsDraftGrid, draftFrame, analyzeOutputSchema, analyzeSchema, draft?.columnOrder, step]);

  const draftColumns = useMemo<ColumnDef[] | undefined>(() => {
    if (draftFields === undefined) return undefined;
    return draftFields.map((field) => ({
      key: field.name,
      header: field.name,
      headerType: field.type,
      cellClassName: (row: Record<string, unknown>) =>
        flash.changed.has(rowKey(row)) ? "step-preview__cell--changed" : undefined,
    }));
  }, [draftFields, flash.changed]);

  // A zero-row draft frame has no columns to list (and an empty `columnOrder`): the chips keep the saved schema.
  const chipFields =
    draftFields !== undefined && draftFields.length > 0 ? draftFields : analyzeOutputSchema;

  const showDiff = !isDraft && hasOwnAnalyze && !draftActive;
  const draftCount = view?.count ?? null;
  const countText = evaluated
    ? draftCount === null
      ? null
      : `${draftCount.toLocaleString()} ${draftCount === 1 ? "row" : "rows"}`
    : canFetch && previewRowCount !== null && previewError === null
      ? `${previewRowCount.toLocaleString()} ${previewRowCount === 1 ? "row" : "rows"}`
      : null;
  // "live" is only for a draft (DESIGN.md §11); a billed step without one reads "sample".
  const current = draftActive ? "live" : "sample";
  const caption =
    evaluated && step.enabled && !offersSample && view !== undefined
      ? view.status === "pending"
        ? "updating"
        : view.status === "ok" && !view.frameStale
          ? current
          : view.status === "ok" || view.status === "stale" || view.status === "error"
            ? "stale"
            : null
      : null;

  let body;
  if (!step.enabled) {
    body = <p className="step-preview__note">This step is off, so rows pass through unchanged.</p>;
  } else if (isCreating || isDraft) {
    body = <p className="step-preview__note">Saving step… rows appear once it is saved.</p>;
  } else if (offersSample && billed !== undefined) {
    body = <SampleNotLoaded pipelineId={pipelineId} sample={billed} forStep focusRef={titleRef} />;
  } else if (evaluated) {
    // The grid carries `PREVIEW_GRID_KEY`, shared with the saved grid below, so it is the same child whichever branch shows it.
    body = (
      <>
        {view?.status === "notPreviewed" && <p className="step-preview__note">{view.message}</p>}
        {view !== undefined && (view.status === "error" || view.status === "stale") && (
          <p
            className={view.status === "error" ? "step-preview__error" : "step-preview__note"}
            role={view.status === "error" ? "alert" : undefined}
          >
            {view.message}
            {draftFrame !== null && view.status === "error" ? " Showing its last good rows." : ""}
          </p>
        )}
        {view?.status === "pending" && draftFrame === null && (
          <div className="step-preview__loading" role="status" aria-label="Updating preview">
            {Array.from({ length: 8 }, (_, i) => (
              <Skeleton key={i} variant="line" />
            ))}
          </div>
        )}
        {showsDraftGrid && (
          <DataGrid
            key={PREVIEW_GRID_KEY}
            variant="preview"
            density="condensed"
            className={`step-preview__grid${caption === "stale" || caption === "updating" ? " step-preview__grid--stale" : ""}`}
            rows={flash.shown}
            columns={draftColumns}
            emptyText="No rows to preview."
          />
        )}
        {view === undefined && (
          <p className="step-preview__note" role="status">
            {draftActive ? "Computing the draft preview…" : "Computing the preview…"}
          </p>
        )}
      </>
    );
  } else if (previewError !== null) {
    body = (
      <p className="step-preview__error" role="alert">
        {previewError}
      </p>
    );
  } else if (previewRowCount === null) {
    // Never settled yet (including the render before the fetch effect starts): loading, not "empty".
    body = (
      <div className="step-preview__loading" role="status" aria-label="Loading preview">
        {Array.from({ length: 8 }, (_, i) => (
          <Skeleton key={i} variant="line" />
        ))}
      </div>
    );
  } else {
    // HEL-1809: the same key as the draft grid above, inside the same kind of fragment, so the first edit, which switches the
    // rows from the saved fetch to the draft frame, keeps this grid mounted (no rebuild, no fresh layout measurement).
    body = (
      <>
        <DataGrid
          key={PREVIEW_GRID_KEY}
          variant="preview"
          density="condensed"
          className="step-preview__grid"
          rows={previewRows}
          columns={columns}
          emptyText="No rows to preview."
        />
      </>
    );
  }

  return (
    <section className="step-preview" aria-label={`Rows after step ${stepNumber}`}>
      <header className="step-preview__header">
        <h2 ref={titleRef} className="step-preview__title" tabIndex={-1}>
          Rows after step {stepNumber}
        </h2>
        {countText !== null && <span className="step-preview__count">{countText}</span>}
        {caption !== null && (
          <span
            className={`step-preview__state step-preview__state--${caption}`}
            role="status"
            aria-label={`Preview is ${caption}`}
          >
            {caption === "live" && <span className="step-preview__live-dot" aria-hidden="true" />}
            {caption}
          </span>
        )}
        {showDiff && (
          <StepSchemaDiffChips
            input={analyzeSchema}
            output={analyzeOutputSchema}
            renames={step.opType.id === "rename" ? renamesOf(step) : undefined}
          />
        )}
        {chipFields.length > 0 &&
          (chipFields.length <= SCHEMA_FIELD_VIEWER_SMALL_THRESHOLD ? (
            <span className="step-preview__schema" aria-label="Output schema">
              {chipFields.map((field) => (
                <span key={field.name} className="step-preview__schema-chip">
                  {field.name}
                </span>
              ))}
            </span>
          ) : (
            <OutputSchemaDisclosure fields={chipFields} />
          ))}
      </header>
      {billed !== undefined && step.enabled && (
        <JoinedSampleLines pipelineId={pipelineId} sourceIds={billed.reads.joinedSourceIds} />
      )}
      <div className="step-preview__body">{body}</div>
    </section>
  );
}

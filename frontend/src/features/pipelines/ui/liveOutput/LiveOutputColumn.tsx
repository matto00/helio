// LiveOutputColumn -- HEL-1632 (design.md D3/D6/D7): the pipeline page's live Output render. One Output, drawn with the
// shared panel renderers from the rows of its node in the client walk (the draft's while a draft exists), with a marker,
// a caption, two summary tiles and the one-time last-run baseline. It writes nothing and reads nothing per edit.

import { ChevronDown, ChevronRight } from "lucide-react";
import { memo, useEffect, useMemo, useRef } from "react";

import { Select } from "../../../../shared/ui/Select";
import { useSampleSourceNames } from "../../../sources/hooks/useSampleOffer";
import { billedRunNote, LiveOutputSampleOffer, noSavedDataText } from "./LiveOutputSampleOffer";
import type { usePipelineDraftPresentation } from "../../hooks/usePipelineDraftPresentation";
import { useIdleCoalesced } from "../../hooks/useIdleCoalesced";
import { useLiveOutputBaseline } from "../../hooks/useLiveOutputBaseline";
import { useLiveSampleState } from "../../hooks/useLiveSampleState";
import { clearSavedOutputRows, useSavedOutputRows } from "../../hooks/useSavedOutputRows";
import { isDraftOutput } from "../../state/draftOutputs";
import { liveOutputSource, type LiveMarker } from "../../state/liveOutput/liveOutputSource";
import {
  isSettling,
  resolveDisplayedOutput,
  type OutputPick,
} from "../../state/liveOutput/resolveDisplayedOutput";
import type { Output } from "../../types/output";
import type { PipelinePageState } from "../spine/PipelineSpineLayout";
import { VIEWER_COPY, copyFor } from "../viewerCopy";
import { LiveOutputBody, isNeverSaved } from "./LiveOutputBody";
import "./LiveOutputColumn.css";

const MARKER_TEXT: Record<Exclude<LiveMarker, "none">, string> = {
  live: "live",
  updating: "updating",
  stale: "stale",
  saved: "saved",
};

function Marker({ marker }: { marker: LiveMarker }) {
  if (marker === "none") return null;
  return (
    <span
      className={`live-output__marker live-output__marker--${marker}`}
      role="status"
      aria-label={`Output is ${MARKER_TEXT[marker]}`}
    >
      {marker === "live" && <span className="live-output__live-dot" aria-hidden="true" />}
      {MARKER_TEXT[marker]}
    </span>
  );
}

/** `column`: the desktop track; `disclosure`: the collapsible section under the preview on a narrow desktop; `phone`:
 *  full width in the Preview tab. */
export type LiveOutputLayout = "column" | "disclosure" | "phone";

interface LiveOutputColumnProps {
  page: PipelinePageState;
  presentation: ReturnType<typeof usePipelineDraftPresentation>;
  selectedStepId: string | null;
  /** The explicit Output pick. Held by the layout (HEL-1705), which resolves the displayed Output too so the draft request
   *  asks for its rows; the column only reads and sets it. */
  pick: OutputPick | null;
  onPick: (pick: OutputPick) => void;
  layout?: LiveOutputLayout;
  /** `disclosure` only: whether the body is open. */
  expanded?: boolean;
  onToggle?: () => void;
}

/** Whether `shown` lists an Output that `current` no longer has (compared by the lists' own ids, never by a pick remap). */
function holdsDeletedOutput(shown: Output[], current: Output[]): boolean {
  if (shown === current) return false;
  const ids = new Set(current.map((o) => o.id));
  return shown.some((o) => !ids.has(o.id));
}

export function LiveOutputColumn(props: LiveOutputColumnProps) {
  const { page, presentation, selectedStepId, pick, onPick, layout, expanded, onToggle } = props;
  const fresh = useMemo(
    () => ({ page, presentation, selectedStepId }),
    [page, presentation, selectedStepId],
  );
  // Per-edit changes (the page state, the walk's frames) reach the column at an idle moment, so the column's own render
  // (its hooks, source resolution, the chart) never sits between one edit and the next one's handler. A change of the
  // selected step shows at once, and so does a deletion (HEL-1905): a view that still holds an Output the draft has deleted
  // would list and render it until the next quiet moment.
  const coalesced = useIdleCoalesced(fresh);
  const shown =
    coalesced.selectedStepId === selectedStepId &&
    !holdsDeletedOutput(coalesced.page.draftOutputs, fresh.page.draftOutputs)
      ? coalesced
      : fresh;
  const displayed = resolveDisplayedOutput(
    shown.page.draftOutputs,
    pick,
    shown.selectedStepId,
    shown.page.outputPickRemap,
  );
  const settling = isSettling(displayed, fresh.presentation.frames, shown.presentation.frames);
  return (
    <LiveOutputColumnView
      page={shown.page}
      presentation={shown.presentation}
      selectedStepId={shown.selectedStepId}
      pick={pick}
      onPick={onPick}
      settling={settling}
      layout={layout}
      expanded={expanded}
      onToggle={onToggle}
    />
  );
}

const LiveOutputColumnView = memo(function LiveOutputColumnView({
  page,
  presentation,
  selectedStepId,
  pick,
  onPick,
  settling,
  layout = "column",
  expanded = true,
  onToggle,
}: {
  page: PipelinePageState;
  presentation: ReturnType<typeof usePipelineDraftPresentation>;
  selectedStepId: string | null;
  pick: OutputPick | null;
  onPick: (pick: OutputPick) => void;
  /** A newer draft frame exists than the one this view draws: a "live" marker reads "updating". */
  settling: boolean;
  layout?: LiveOutputLayout;
  /** `disclosure` only: whether the body is open. */
  expanded?: boolean;
  onToggle?: () => void;
}) {
  const outputs = page.draftOutputs;
  const output = resolveDisplayedOutput(outputs, pick, selectedStepId, page.outputPickRemap);

  const { frames, hasDraft } = presentation;
  const sample = useLiveSampleState(page.roots, page.id ?? "");
  // HEL-2288: the sample state of the Output's node, when it reads a billed source.
  const nodeId = output?.nodeStepId ?? output?.rootId;
  const billed = nodeId === undefined ? undefined : frames.billed?.get(nodeId);
  const nameOf = useSampleSourceNames(page.id ?? "");
  const billedNote = billedRunNote(billed, nameOf);
  const source = useMemo(
    () =>
      output === undefined
        ? null
        : liveOutputSource({
            output,
            hasDraft,
            sample,
            baseFrame:
              output.nodeStepId === undefined
                ? null
                : (frames.baseRows?.get(output.nodeStepId) ?? null),
            rootFrame:
              output.rootId === undefined ? null : (frames.rootRows.get(output.rootId) ?? null),
            view:
              output.nodeStepId === undefined ? undefined : frames.views?.get(output.nodeStepId),
            billed: billed === undefined ? undefined : { state: billed.state, note: billedNote },
          }),
    [output, hasDraft, sample, frames, billed, billedNote],
  );
  const eyebrowRef = useRef<HTMLSpanElement>(null);

  // A created Output has no server row: never a request naming its client id (HEL-1733 D10).
  const serverOutputId = output !== undefined && !isDraftOutput(output) ? output.id : null;
  const saved = useSavedOutputRows(serverOutputId, source?.kind === "saved");
  const history = useLiveOutputBaseline(serverOutputId, output?.config ?? null, {
    status: page.runStatus,
    isDry: page.runIsDry === true,
  });

  // A real run settling makes the saved rows (and the baseline, refreshed by the hook) the new run's.
  const settled =
    page.runIsDry !== true && (page.runStatus === "succeeded" || page.runStatus === "failed");
  useEffect(() => {
    if (settled) clearSavedOutputRows();
  }, [settled, page.runStatus]);

  // One value for the memoised body, so it re-renders only when what it draws changes. (This view itself is re-rendered only
  // at an idle moment per edit: `LiveOutputColumn` coalesces its inputs.)
  const model = useMemo(
    () => ({ output, source, saved, history, sampleTruncated: frames.sampleTruncated }),
    [output, source, saved, history, frames.sampleTruncated],
  );

  const neverSaved = source !== null && isNeverSaved(source, saved);
  // HEL-2288: a billed node's saved rows are only worth showing once a run has saved some. Until the read says so there is
  // no "last run" to caption; when it says never, the column says that in words the caller can act on, and still says why
  // the node's own rows need a run.
  const billedSaved = billed !== undefined && source?.kind === "saved";
  const unsaved = neverSaved || (billedSaved && saved?.status !== "ready");
  const noSavedData =
    billedSaved && neverSaved ? noSavedDataText(page.canEdit, hasDraft) : undefined;

  const collapsible = layout === "disclosure";
  const open = !collapsible || expanded;
  const eyebrow = collapsible ? (
    <button
      type="button"
      className="live-output__toggle eyebrow"
      aria-expanded={expanded}
      onClick={onToggle}
    >
      {expanded ? (
        <ChevronDown size={14} aria-hidden="true" />
      ) : (
        <ChevronRight size={14} aria-hidden="true" />
      )}
      Output
    </button>
  ) : (
    <span ref={eyebrowRef} className="live-output__eyebrow eyebrow" tabIndex={-1}>
      Output
    </span>
  );

  if (output === undefined || source === null) {
    return (
      <section className={`live-output live-output--${layout}`} aria-label="Live Output">
        <header className="live-output__header">{eyebrow}</header>
        {open && (
          <p className="live-output__hint">{copyFor(VIEWER_COPY.liveNoOutput, page.canEdit)}</p>
        )}
      </section>
    );
  }

  return (
    <section className={`live-output live-output--${layout}`} aria-label="Live Output">
      <header className="live-output__header">
        {eyebrow}
        <Marker marker={unsaved ? "none" : markerOf(model.source, settling)} />
      </header>
      {!open ? null : outputs.length >= 2 ? (
        <Select
          className="live-output__select"
          ariaLabel="Displayed Output"
          value={output.id}
          options={outputs.map((o) => ({ value: o.id, label: o.name }))}
          onChange={(id) => onPick({ id, forStep: selectedStepId })}
        />
      ) : (
        <p className="live-output__name">{output.name}</p>
      )}
      {open && model.output !== undefined && model.source !== null && (
        <LiveOutputBody
          output={model.output}
          source={model.source}
          saved={model.saved}
          history={model.history}
          sampleTruncated={model.sampleTruncated}
          noSavedData={noSavedData}
        />
      )}
      {open &&
        model.source !== null &&
        model.source.kind !== "loading" &&
        (!neverSaved || billed) && (
          <>
            {!unsaved && <p className="live-output__caption">{model.source.caption}</p>}
            {model.source.note !== null && <p className="live-output__note">{model.source.note}</p>}
          </>
        )}
      {open && billed !== undefined && (
        <LiveOutputSampleOffer pipelineId={page.id ?? ""} sample={billed} focusRef={eyebrowRef} />
      )}
    </section>
  );
});

function markerOf(
  source: ReturnType<typeof liveOutputSource> | null,
  settling: boolean,
): LiveMarker {
  if (source === null || source.kind === "loading") return "none";
  return settling && source.marker === "live" ? "updating" : source.marker;
}

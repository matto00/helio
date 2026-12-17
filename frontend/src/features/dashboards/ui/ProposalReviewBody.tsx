import { useMemo } from "react";
import { Trash2 } from "lucide-react";

import { TextField } from "../../../shared/ui/TextField";
import { InlineError } from "../../../shared/chrome/InlineError";
import {
  createNameIndex,
  EMPTY_NAME_INDEX,
  fieldLabel,
  mergeNameIndexes,
  type NameIndex,
} from "../../../shared/resourceNames";
import { ReviewDetails } from "../../proposals/ui/ReviewDetails";
import type { ProposalPanel } from "../types/proposal";
import { layoutWords, panelSummaryRows } from "../utils/proposalPanelSummary";
import type { ProposalDraft } from "./useProposalDraft";
import "./ProposalReview.css";
import { ICON_SIZE } from "../../../shared/ui/iconSize";

/** Minimal Output info the review needs to name a binding (HEL-907 task 4.1
 *  -- retargeted off the retired DataType model; an Output has no
 *  "source companion" concept, so there is nothing analogous to flag beyond
 *  plain existence). */
export interface ReviewOutput {
  name: string;
}

/** HEL-2043 D11: said above the panels when the workspace's Outputs could not be loaded (bound Outputs then read without
 *  names); Apply stays available. */
export const OUTPUTS_LOAD_FAILED_TEXT =
  "Couldn't load your Outputs, so bound Outputs are shown without names.";

export interface ProposalReviewBodyProps {
  draft: ProposalDraft;
  /** id → Output, for resolving binding names + flagging invalid bindings. */
  outputsById: Record<string, ReviewOutput>;
  /** Whether the workspace's Outputs have loaded. "Bound Output not found" is claimed only once they have
   *  (`succeeded`); while loading or after a failed load an Output reads "Loading…" / "an existing Output". */
  outputsStatus?: "idle" | "loading" | "succeeded" | "failed";
  /** Names for the objects the proposal references; defaults to knowing only `outputsById`. */
  nameIndex?: NameIndex;
  error?: string | null;
}

// HEL-904 task 3.10: retargeted to the one panel kind requiring an Output binding.
const DATA_PANEL_TYPES = new Set(["output"]);
const PREVIEW_COLS = 12;
const PREVIEW_ROW_PX = 16;

/** The content of the dashboard proposal review (HEL-224), without modal chrome: the name field, the panel list (type /
 *  bound Output / field mapping / layout), a small preview and the raw details. Rendered by the review modal and, since
 *  HEL-2043, inline in the assistant conversation. The reviewer edits titles and removes panels through `draft`. */
export function ProposalReviewBody({
  draft,
  outputsById,
  outputsStatus = "succeeded",
  nameIndex = EMPTY_NAME_INDEX,
  error,
}: ProposalReviewBodyProps) {
  const { proposal, name, setName, panels, updateTitle, removePanel } = draft;
  const names = useMemo(
    () =>
      mergeNameIndexes(
        createNameIndex(
          Object.entries(outputsById).map(([id, o]) => ({
            id,
            kind: "output" as const,
            name: o.name,
          })),
        ),
        nameIndex,
      ),
    [outputsById, nameIndex],
  );
  const outputsLoaded = outputsStatus === "succeeded";

  const positioned = useMemo(() => panels.filter((p) => p.layout), [panels]);
  const previewRows = useMemo(
    () => Math.max(1, ...positioned.map((p) => (p.layout ? p.layout.y + p.layout.h : 1))),
    [positioned],
  );

  const bindingIssue = (panel: ProposalPanel): string | null => {
    if (!DATA_PANEL_TYPES.has(panel.type)) return null;
    if (!panel.outputId) return "No Output bound";
    if (outputsLoaded && !outputsById[panel.outputId])
      return "Bound Output not found in this workspace";
    return null;
  };

  /** The bound Output's name, never its id; "Loading…" until the list has loaded. */
  const boundLabel = (panel: ProposalPanel): string => {
    if (!panel.outputId) return "—";
    const known = names.get(panel.outputId)?.name;
    if (known !== undefined) return known;
    return outputsStatus === "loading" || outputsStatus === "idle"
      ? "Loading…"
      : "an existing Output";
  };

  return (
    <div className="proposal-review__body">
      <label className="proposal-review__name-field">
        <span className="eyebrow">Dashboard name</span>
        <TextField
          value={name}
          onChange={(e) => setName(e.target.value)}
          aria-label="Dashboard name"
          placeholder="Dashboard name"
        />
      </label>

      {proposal.appearance && (
        <p className="proposal-review__background-note">Includes a custom background</p>
      )}

      {outputsStatus === "failed" && (
        <p className="proposal-review__issue" role="status">
          {OUTPUTS_LOAD_FAILED_TEXT}
        </p>
      )}

      <section aria-label="Proposed panels">
        <p className="eyebrow proposal-review__section-label">
          {panels.length} panel{panels.length === 1 ? "" : "s"}
        </p>
        {panels.length === 0 ? (
          <p className="proposal-review__empty">
            All panels removed — add panels or reject the proposal.
          </p>
        ) : (
          <ul className="proposal-review__panels">
            {panels.map((panel, index) => {
              const issue = bindingIssue(panel);
              const extras = panelSummaryRows(panel, names);
              return (
                <li key={index} className="proposal-review__panel">
                  <div className="proposal-review__panel-head">
                    <TextField
                      value={panel.title}
                      onChange={(e) => updateTitle(index, e.target.value)}
                      aria-label={`Panel ${index + 1} title`}
                    />
                    <span className="proposal-review__type">{fieldLabel(panel.type)}</span>
                    <button
                      type="button"
                      className="proposal-review__remove"
                      onClick={() => removePanel(index)}
                      aria-label={`Remove panel ${panel.title}`}
                    >
                      <Trash2 size={ICON_SIZE.sm} aria-hidden />
                    </button>
                  </div>
                  <dl className="proposal-review__meta">
                    {DATA_PANEL_TYPES.has(panel.type) && (
                      <div className="proposal-review__meta-row">
                        <dt>Output</dt>
                        <dd aria-busy={boundLabel(panel) === "Loading…" || undefined}>
                          {boundLabel(panel)}
                        </dd>
                      </div>
                    )}
                    {extras.map((row) => (
                      <div key={row.key} className="proposal-review__meta-row">
                        <dt>{row.label}</dt>
                        <dd>{row.value}</dd>
                      </div>
                    ))}
                    {panel.layout && (
                      <div className="proposal-review__meta-row">
                        <dt>Layout</dt>
                        <dd>{layoutWords(panel.layout)}</dd>
                      </div>
                    )}
                  </dl>
                  {issue && (
                    <p className="proposal-review__issue" role="status">
                      {issue}
                    </p>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </section>

      {positioned.length > 0 && (
        <section aria-label="Layout preview">
          <p className="eyebrow proposal-review__section-label">Preview</p>
          <div
            className="proposal-review__preview"
            style={{ height: `${previewRows * PREVIEW_ROW_PX}px` }}
          >
            {positioned.map((panel, i) => {
              const l = panel.layout!;
              return (
                <div
                  key={i}
                  className="proposal-review__preview-cell"
                  style={{
                    left: `${(l.x / PREVIEW_COLS) * 100}%`,
                    width: `${(l.w / PREVIEW_COLS) * 100}%`,
                    top: `${l.y * PREVIEW_ROW_PX}px`,
                    height: `${l.h * PREVIEW_ROW_PX}px`,
                  }}
                  title={`${panel.title} (${fieldLabel(panel.type)})`}
                >
                  <span className="proposal-review__preview-label">{panel.title}</span>
                </div>
              );
            })}
          </div>
        </section>
      )}

      <ReviewDetails value={proposal} />

      <InlineError error={error} />
    </div>
  );
}

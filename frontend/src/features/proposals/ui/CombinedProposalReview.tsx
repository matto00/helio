import { Modal } from "../../../shared/ui/Modal";
import { InlineError } from "../../../shared/chrome/InlineError";
import { InlineConnectorSetup } from "../../connectors/ui/InlineConnectorSetup";
import { brandForDraft } from "../../connectors/brandOfConnector";
import { FALLBACK_CONNECTOR_BRANDS } from "../../connectors/connectorBrands";
import { PipelineProposalSummary } from "../../pipelines/ui/proposalReview/PipelineProposalSummary";
import type { ProposalPanel } from "../../dashboards/types/proposal";
import { panelSummaryRows } from "../../dashboards/utils/proposalPanelSummary";
import { EMPTY_NAME_INDEX, fieldLabel, type NameIndex } from "../../../shared/resourceNames";
import type { CombinedProposal } from "../types/combinedProposal";
import type { UnresolvedConnectorRef } from "../utils/unresolvedConnectorRefs";
import { ReviewDetails } from "./ReviewDetails";
import "./CombinedProposalReview.css";

/** The reserved sentinel a combined proposal's dashboard panels may bind to,
 *  standing in for the pipeline's not-yet-created Output
 *  (`CombinedProposalService.OutputRefSentinel` on the backend, design.md
 *  Risk 1). Must never be resolved/displayed as a real Output id. */
const PIPELINE_OUTPUT_SENTINEL = "$pipelineOutput";

// HEL-904 task 3.10: retargeted to the one panel kind requiring an Output binding.
const DATA_PANEL_TYPES = new Set(["output"]);

export type OutputsStatus = "idle" | "loading" | "succeeded" | "failed";

/** The bound Output's name, never its id: the sentinel reads as this pipeline's own output; an unnamed Output reads
 *  "Loading…" until the workspace's Outputs have loaded, then "an existing Output" (HEL-2042 D2b). */
function boundOutputLabel(
  panel: ProposalPanel,
  index: NameIndex,
  outputsStatus: OutputsStatus,
): string | null {
  if (!DATA_PANEL_TYPES.has(panel.type)) return null;
  if (!panel.outputId) return "—";
  if (panel.outputId === PIPELINE_OUTPUT_SENTINEL) return "This pipeline's own output";
  const known = index.get(panel.outputId)?.name;
  if (known !== undefined) return known;
  return outputsStatus === "loading" || outputsStatus === "idle"
    ? "Loading…"
    : "an existing Output";
}

function DashboardPanelRow({
  panel,
  index,
  outputsStatus,
}: {
  panel: ProposalPanel;
  index: NameIndex;
  outputsStatus: OutputsStatus;
}) {
  const boundName = boundOutputLabel(panel, index, outputsStatus);
  const extras = panelSummaryRows(panel, index);
  return (
    <li className="combined-proposal-review__panel">
      <div className="combined-proposal-review__panel-head">
        <span className="combined-proposal-review__panel-title">{panel.title}</span>
        <span className="combined-proposal-review__type">{fieldLabel(panel.type)}</span>
      </div>
      <dl className="combined-proposal-review__meta">
        {boundName && (
          <div className="combined-proposal-review__meta-row">
            <dt>Output</dt>
            <dd aria-busy={boundName === "Loading…" || undefined}>{boundName}</dd>
          </div>
        )}
        {extras.map((row) => (
          <div key={row.key} className="combined-proposal-review__meta-row">
            <dt>{row.label}</dt>
            <dd>{row.value}</dd>
          </div>
        ))}
      </dl>
    </li>
  );
}

interface CombinedProposalReviewProps {
  proposal: CombinedProposal;
  /** Names for the existing objects the proposal references; defaults to knowing none. */
  nameIndex?: NameIndex;
  /** Whether the workspace's Outputs have loaded (drives "Loading…" vs "an existing Output"). */
  outputsStatus?: OutputsStatus;
  applying: boolean;
  error?: string | null;
  /** HEL-829: unresolved connector references the nested pipeline's REST
   *  source needs set up before this proposal can be applied (design.md
   *  Decision 3). The dashboard half never contributes any (no source/
   *  connector field on that type). */
  unresolvedConnectorRefs?: UnresolvedConnectorRef[];
  onConnectorResolved?: (connectorId: string, key: string) => void;
  /** Called on accept — a single action covering BOTH halves. Nothing is
   *  written until this fires. */
  onAccept: () => void;
  /** Called on reject / close — nothing is written. */
  onReject: () => void;
}

/** Combined Proposal Review UI (HEL-739). Renders the nested pipeline
 *  proposal via the unmodified `PipelineProposalSummary` (design.md D3/D8)
 *  alongside NEW, dedicated, READ-ONLY JSX for the nested dashboard proposal
 *  (dashboard name + one row per panel) — not a reuse of `ProposalReview.tsx`,
 *  which owns its own Modal chrome/footer and cannot be embedded footer-less
 *  (design.md D8, skeptic round 1 CR2). A single Accept/Reject pair covers
 *  both halves atomically. */
export function CombinedProposalReview({
  proposal,
  nameIndex = EMPTY_NAME_INDEX,
  outputsStatus = "succeeded",
  applying,
  error,
  unresolvedConnectorRefs = [],
  onConnectorResolved = () => {},
  onAccept,
  onReject,
}: CombinedProposalReviewProps) {
  const { pipeline, dashboard } = proposal;
  const blocked = unresolvedConnectorRefs.length > 0;

  const footer = (
    <>
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--secondary"
        onClick={onReject}
        disabled={applying}
      >
        Reject
      </button>
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--primary"
        onClick={onAccept}
        disabled={applying || blocked}
      >
        {applying ? "Creating…" : "Accept & create"}
      </button>
    </>
  );

  return (
    <Modal
      open
      onClose={onReject}
      size="lg"
      title="Review combined proposal"
      description="Nothing is created until you accept. One Accept creates both the pipeline and the dashboard."
      footer={footer}
      className="combined-proposal-review"
    >
      <div className="combined-proposal-review__body">
        <section aria-label="Proposed pipeline">
          <p className="eyebrow combined-proposal-review__section-label">
            Pipeline — {pipeline.pipelineName}
          </p>
          <PipelineProposalSummary proposal={pipeline} nameIndex={nameIndex} />
          {unresolvedConnectorRefs.map((ref) => (
            <InlineConnectorSetup
              key={ref.key}
              brand={brandForDraft(ref.draft, FALLBACK_CONNECTOR_BRANDS)}
              reference={ref}
              onResolved={onConnectorResolved}
            />
          ))}
        </section>

        <section aria-label="Proposed dashboard">
          <p className="eyebrow combined-proposal-review__section-label">
            Dashboard — {dashboard.dashboardName}
          </p>
          {dashboard.appearance && (
            <p className="combined-proposal-review__background-note">
              Includes a custom background
            </p>
          )}
          {dashboard.panels.length === 0 ? (
            <p className="combined-proposal-review__empty">No panels proposed.</p>
          ) : (
            <ul className="combined-proposal-review__panels">
              {dashboard.panels.map((panel, index) => (
                <DashboardPanelRow
                  key={index}
                  panel={panel}
                  index={nameIndex}
                  outputsStatus={outputsStatus}
                />
              ))}
            </ul>
          )}
        </section>

        <ReviewDetails value={proposal} />

        <InlineError error={error} />
      </div>
    </Modal>
  );
}

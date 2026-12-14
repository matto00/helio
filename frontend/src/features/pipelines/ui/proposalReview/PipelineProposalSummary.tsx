import "./PipelineProposalReview.css";
import {
  EMPTY_NAME_INDEX,
  looksLikeRawId,
  summaryFields,
  type NameIndex,
} from "../../../../shared/resourceNames";
import type {
  PipelineProposal,
  PipelineProposalOutput,
  PipelineProposalStep,
} from "../../types/pipelineProposal";
import { buildProposalLaneGraph } from "../../utils/proposalLaneGraph";
import { secondaryInputOf } from "../../state/laneLayout";
import type { PipelineStepConfig } from "../../types/pipelineStep";

/** A proposal-local client id ("s1") is a label; an id-shaped one is scrubbed so a review never prints a real id. */
const localLabel = (id: string): string => (looksLikeRawId(id) ? "an earlier step" : id);

function SettingsList({ rows }: { rows: ReturnType<typeof summaryFields> }) {
  return (
    <dl className="pipeline-proposal-review__meta">
      {rows.map((row) => (
        <div key={row.key} className="pipeline-proposal-review__meta-row">
          <dt>{row.label}</dt>
          <dd>{row.value}</dd>
        </div>
      ))}
    </dl>
  );
}

function SourceSummary({
  source,
  index,
}: {
  source: PipelineProposal["roots"][number];
  index: NameIndex;
}) {
  if (source.sourceId) {
    const name = index.get(source.sourceId)?.name;
    return (
      <dl className="pipeline-proposal-review__meta">
        <div className="pipeline-proposal-review__meta-row">
          <dt>Source</dt>
          <dd>
            {name === undefined ? "An existing data source" : `Existing data source: ${name}`}
          </dd>
        </div>
      </dl>
    );
  }

  return (
    <>
      <dl className="pipeline-proposal-review__meta">
        <div className="pipeline-proposal-review__meta-row">
          <dt>Source</dt>
          <dd>
            New {source.type ?? "unknown"} source{source.name ? ` "${source.name}"` : ""}
          </dd>
        </div>
      </dl>
      <SettingsList rows={summaryFields(source.config, { index })} />
    </>
  );
}

/** HEL-914 task 6.8: `step`'s config, when it names a `lane`-kind secondary input (a rejoin --
 *  join/union/lookup consuming another node's frame instead of a fresh DataSource), surfaces
 *  that second input's step clientId. `secondaryInputOf` is the SAME shape-check
 *  `computeLaneLayout` already uses to build `rejoinEdges` -- reused here, not re-derived. */
function rejoinSecondInputOf(step: PipelineProposalStep): string | undefined {
  const secondary = secondaryInputOf(step.config as unknown as PipelineStepConfig);
  return secondary?.kind === "lane" ? secondary.stepId : undefined;
}

function StepRow({
  step,
  index,
  outputsByStep,
  nameIndex,
}: {
  step: PipelineProposalStep;
  index: number;
  outputsByStep: Map<string, PipelineProposalOutput[]>;
  nameIndex: NameIndex;
}) {
  const rejoinTarget = rejoinSecondInputOf(step);
  const boundOutputs = outputsByStep.get(step.clientId) ?? [];
  const settings = summaryFields(step.config, { index: nameIndex });
  return (
    <li className="pipeline-proposal-review__step">
      <div className="pipeline-proposal-review__step-head">
        <span className="pipeline-proposal-review__step-index mono">{index + 1}</span>
        <span className="pipeline-proposal-review__type">{step.type}</span>
        {step.enabled === false && (
          <span className="pipeline-proposal-review__disabled">Disabled</span>
        )}
      </div>
      {!step.parentStepId && step.rootClientId && (
        <p className="pipeline-proposal-review__step-config">
          root: {looksLikeRawId(step.rootClientId) ? "a root" : step.rootClientId}
        </p>
      )}
      {rejoinTarget && (
        <p className="pipeline-proposal-review__step-config">
          second input (rejoin): step {localLabel(rejoinTarget)}
        </p>
      )}
      {settings.length === 0 ? (
        <p className="pipeline-proposal-review__step-config">No settings</p>
      ) : (
        <SettingsList rows={settings} />
      )}
      {boundOutputs.length > 0 && (
        <p className="pipeline-proposal-review__step-config">
          Outputs: {boundOutputs.map((o) => o.name).join(", ")}
        </p>
      )}
    </li>
  );
}

/** One proposed Output (HEL-907 task 4.1 — replaces the retired single
 *  `outputDataTypeName` row). `nodeStepClientId` absent means it attaches
 *  directly to a root. */
function OutputRow({ output, index }: { output: PipelineProposalOutput; index: number }) {
  return (
    <li className="pipeline-proposal-review__step">
      <div className="pipeline-proposal-review__step-head">
        <span className="pipeline-proposal-review__step-index mono">{index + 1}</span>
        <span className="pipeline-proposal-review__type">{output.kind}</span>
      </div>
      <dl className="pipeline-proposal-review__meta">
        <div className="pipeline-proposal-review__meta-row">
          <dt>Name</dt>
          <dd>{output.name}</dd>
        </div>
        <div className="pipeline-proposal-review__meta-row">
          <dt>Attached to</dt>
          <dd>
            {output.nodeStepClientId ? `step ${localLabel(output.nodeStepClientId)}` : "a root"}
          </dd>
        </div>
      </dl>
    </li>
  );
}

interface PipelineProposalSummaryProps {
  proposal: PipelineProposal;
  /** Names for the existing objects the proposal references (HEL-2042); defaults to knowing none. */
  nameIndex?: NameIndex;
}

/** Read-only render of a `PipelineProposal`'s roots, lane structure, and
 *  proposed Outputs (design.md D4/D5, HEL-914 task 6.8) — reused inside
 *  `CombinedProposalReview`. Renders nothing else; the Modal chrome +
 *  Accept/Reject footer live in the wrapping `PipelineProposalReview`. */
export function PipelineProposalSummary({
  proposal,
  nameIndex = EMPTY_NAME_INDEX,
}: PipelineProposalSummaryProps) {
  const stepByClientId = new Map(proposal.steps.map((s) => [s.clientId, s]));
  const outputsByStep = new Map<string, PipelineProposalOutput[]>();
  for (const output of proposal.outputs ?? []) {
    if (!output.nodeStepClientId) continue;
    const existing = outputsByStep.get(output.nodeStepClientId);
    if (existing) existing.push(output);
    else outputsByStep.set(output.nodeStepClientId, [output]);
  }
  const { graph } = buildProposalLaneGraph(proposal.steps, proposal.roots);

  return (
    <div className="pipeline-proposal-review__summary">
      <section aria-label="Proposed roots">
        <p className="eyebrow pipeline-proposal-review__section-label">
          {proposal.roots.length} root{proposal.roots.length === 1 ? "" : "s"}
        </p>
        {proposal.roots.map((root, index) => (
          <div key={root.clientId ?? index} className="pipeline-proposal-review__step">
            <div className="pipeline-proposal-review__step-head">
              <span className="pipeline-proposal-review__step-index mono">{index + 1}</span>
            </div>
            <SourceSummary source={root} index={nameIndex} />
          </div>
        ))}
      </section>

      <section aria-label="Proposed steps">
        <p className="eyebrow pipeline-proposal-review__section-label">
          {proposal.steps.length} step{proposal.steps.length === 1 ? "" : "s"}
          {graph.lanes.length > 1 ? ` across ${graph.lanes.length} lanes` : ""}
        </p>
        {proposal.steps.length === 0 ? (
          <p className="pipeline-proposal-review__empty">No transform steps proposed.</p>
        ) : (
          graph.lanes.map((lane) => (
            <div key={lane.id} className="pipeline-proposal-review__lane">
              <p className="pipeline-proposal-review__lane-label">
                {/* HEL-968: `primaryLaneId` retired -- every root-level lane
                 * (`parentStepId === undefined`) renders the same
                 * unprefixed label a single root's lane always did; no
                 * root is styled/labelled as primary (R3). */}
                {lane.parentStepId === undefined
                  ? "Primary lane"
                  : `Lane branching off step ${localLabel(lane.parentStepId)}`}
              </p>
              <ul className="pipeline-proposal-review__steps">
                {lane.steps.map((laneStep) => {
                  const original = stepByClientId.get(laneStep.id);
                  if (!original) return null;
                  const overallIndex = proposal.steps.indexOf(original);
                  return (
                    <StepRow
                      key={laneStep.id}
                      step={original}
                      index={overallIndex}
                      outputsByStep={outputsByStep}
                      nameIndex={nameIndex}
                    />
                  );
                })}
              </ul>
            </div>
          ))
        )}
      </section>

      <section aria-label="Proposed outputs">
        <p className="eyebrow pipeline-proposal-review__section-label">
          {(proposal.outputs ?? []).length} Output{(proposal.outputs ?? []).length === 1 ? "" : "s"}
        </p>
        {(proposal.outputs ?? []).length === 0 ? (
          <p className="pipeline-proposal-review__empty">No Outputs proposed yet.</p>
        ) : (
          <ul className="pipeline-proposal-review__steps">
            {(proposal.outputs ?? []).map((output, index) => (
              <OutputRow key={index} output={output} index={index} />
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

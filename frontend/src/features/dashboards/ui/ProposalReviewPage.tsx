import { useEffect, useMemo, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageShell } from "../../../shared/ui/PageShell";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { ERROR_KIND_ICON } from "../../../shared/chrome/InlineError";
import { IS_DEV } from "../../../config/env";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import { fetchOutputs, type OutputSummary } from "../services/outputsService";
import { applyProposal } from "../state/dashboardsSlice";
import { EMPTY_WORKSPACE_COPY } from "../utils/emptyWorkspaceCopy";
import {
  classifyRequestError,
  type RequestErrorKind,
} from "../../../services/classifyRequestError";
import { ProposalReview, type ReviewOutput } from "./ProposalReview";
import { useDashboardProposalReviewData } from "./useDashboardProposalReviewData";
import type { DashboardProposal } from "../types/proposal";
import { Columns3 } from "lucide-react";

/** Route container for the DEV-only demo fixture of the Proposal Review UI (HEL-224).
 *
 *  Since HEL-2043 a dashboard proposal is reviewed, applied and rejected in the assistant conversation
 *  (`ProposalCard`), and `/proposals/review` is registered only in DEV builds (`AppRoutes`): the demo proposal
 *  synthesized from the first Output in the workspace, the fixture path used for local development and Playwright
 *  (hel1584's motion spec). A router-state proposal is still honoured here, and a page opened without either (DEV
 *  without Outputs, or any build in a unit test) shows "Nothing to review". */
export function ProposalReviewPage() {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const location = useLocation();
  const stateProposal = (location.state as { proposal?: DashboardProposal } | null)?.proposal;

  const [outputs, setOutputs] = useState<OutputSummary[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [loadErrorKind, setLoadErrorKind] = useState<RequestErrorKind | null>(null);
  // HEL-539: bumped by the Retry action to re-trigger the load effect below;
  // `retrying` drives the button's disabled/"Retrying…" state.
  const [retryToken, setRetryToken] = useState(0);
  const [retrying, setRetrying] = useState(false);
  const [applying, setApplying] = useState(false);
  const [applyError, setApplyError] = useState<string | null>(null);

  // F-002: the demo-fixture fallback is a DEV-only convenience for local
  // development/Playwright — never in a production build, regardless of
  // whether `location.state` is empty.
  const useDemoFixture = IS_DEV && !stateProposal;

  useEffect(() => {
    if (!useDemoFixture) return;
    let active = true;
    fetchOutputs()
      .then((fetched) => {
        if (active) {
          setOutputs(fetched);
          setRetrying(false);
        }
      })
      .catch((err: unknown) => {
        if (active) {
          const classified = classifyRequestError(
            err,
            "Could not load Outputs for this workspace.",
          );
          setLoadError(classified.message);
          setLoadErrorKind(classified.kind);
          setRetrying(false);
        }
      });
    return () => {
      active = false;
    };
    // retryToken deliberately re-triggers this effect on Retry — see
    // handleRetryLoad below.
  }, [useDemoFixture, retryToken]);

  // HEL-539 (design.md D5/task 2.8) — clearing the error state in addition to bumping retryToken guarantees the
  // EmptyState error branch below stops rendering the instant a retry starts, not only once it resolves.
  function handleRetryLoad() {
    setLoadError(null);
    setLoadErrorKind(null);
    setRetrying(true);
    setRetryToken((t) => t + 1);
  }

  const proposal = useMemo<DashboardProposal | null>(() => {
    if (stateProposal) return stateProposal;
    if (!useDemoFixture || !outputs) return null;
    return synthesizeDemoProposal(outputs);
  }, [stateProposal, useDemoFixture, outputs]);

  // HEL-2042 D2a / HEL-2043 D9: the review data shared with the conversation card. The router-state path names bound
  // Outputs from the store's all-Outputs list; the DEV demo fixture keeps its own fetch above.
  const reviewData = useDashboardProposalReviewData(stateProposal);
  const demoOutputsById = useMemo<Record<string, ReviewOutput>>(() => {
    const map: Record<string, ReviewOutput> = {};
    for (const output of outputs ?? []) map[output.id] = { name: output.name };
    return map;
  }, [outputs]);
  const outputsById = stateProposal ? reviewData.outputsById : demoOutputsById;
  const outputsStatus = stateProposal
    ? reviewData.outputsStatus
    : outputs !== null
      ? ("succeeded" as const)
      : ("loading" as const);

  const handleAccept = async (edited: DashboardProposal) => {
    setApplying(true);
    setApplyError(null);
    try {
      // The thunk's fulfilled reducer inserts and selects the created dashboard
      // in the same dispatch cycle, so the sidebar list is never stale (HEL-290).
      await dispatch(applyProposal(edited)).unwrap();
      navigate("/dashboards");
    } catch (err) {
      setApplyError(typeof err === "string" ? err : "Failed to apply the proposal.");
      setApplying(false);
    }
  };

  const handleReject = () => navigate("/dashboards");

  // F-002: no proposal handed off via navigation state, and not a DEV build
  // — there is nothing to review and, unlike the DEV fixture path, no
  // reasonable proposal to synthesize.
  if (!stateProposal && !useDemoFixture) {
    return (
      <PageShell>
        <EmptyState
          icon={<Columns3 />}
          title="Nothing to review"
          description="This page reviews a dashboard proposal handed off from another flow. Start from the dashboards list instead."
          cta={{ label: "Back to dashboards", onClick: () => navigate("/dashboards") }}
        />
      </PageShell>
    );
  }

  if (loadError) {
    const kind = loadErrorKind ?? "error";
    const Icon = ERROR_KIND_ICON[kind];
    const description =
      kind === "not-found"
        ? "We couldn't find this workspace. It may have been deleted, or you may not have access to it."
        : kind === "forbidden"
          ? "You don't have access to this workspace."
          : loadError;
    return (
      <PageShell>
        {/* D5/D7 — this fetch is DEV-only demo-fixture data; Retry only for a generic "error" kind,
            and "Back to dashboards" stays available in every case (secondaryCta renders it alongside
            Retry rather than replacing it). */}
        <PageStatus
          status="failed"
          icon={<Icon />}
          title="Couldn't load the workspace"
          message={description}
          onRetry={kind === "error" ? handleRetryLoad : undefined}
          retrying={retrying}
          secondaryCta={{ label: "Back to dashboards", onClick: () => navigate("/dashboards") }}
        />
      </PageShell>
    );
  }

  if (!proposal) {
    return (
      <PageShell>
        <PageStatus status="loading" loadingLabel="Loading proposal" />
      </PageShell>
    );
  }

  if (proposal.panels.length === 0) {
    return (
      <PageShell>
        <EmptyState
          icon={<Columns3 />}
          title={EMPTY_WORKSPACE_COPY.title}
          description={EMPTY_WORKSPACE_COPY.description}
          cta={{ label: "Back to dashboards", onClick: () => navigate("/dashboards") }}
        />
      </PageShell>
    );
  }

  return (
    <PageShell>
      <ProposalReview
        proposal={proposal}
        outputsById={outputsById}
        outputsStatus={outputsStatus}
        nameIndex={reviewData.nameIndex}
        applying={applying}
        error={applyError}
        onAccept={handleAccept}
        onReject={handleReject}
      />
    </PageShell>
  );
}

/** Build a valid demo proposal from the first Output in the workspace, so the
 *  fixture path is always applyable. Returns an empty-panel proposal when the
 *  workspace has no Output yet (the page then shows guidance). An `output`
 *  panel needs only `outputId` (really the Output id, kept under that name
 *  for wire stability) -- `fieldMapping` is not meaningful for it (the
 *  Output's own schema is already the grounding source), unlike the retired
 *  metric/chart/table panel kinds this fixture used to synthesize. */
function synthesizeDemoProposal(outputs: OutputSummary[]): DashboardProposal {
  const output = outputs[0];
  if (!output) return { dashboardName: "Proposed dashboard", panels: [] };

  return {
    dashboardName: `${output.name} overview`,
    panels: [
      {
        title: output.name,
        type: "output",
        outputId: output.id,
        layout: { x: 0, y: 0, w: 12, h: 6 },
      },
    ],
  };
}

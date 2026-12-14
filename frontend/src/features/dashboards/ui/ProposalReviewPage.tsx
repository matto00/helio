import { useEffect, useMemo, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageShell } from "../../../shared/ui/PageShell";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { ERROR_KIND_ICON } from "../../../shared/chrome/InlineError";
import { IS_DEV } from "../../../config/env";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import {
  createNameIndex,
  entriesFromProposal,
  mergeNameIndexes,
} from "../../../shared/resourceNames";
import { selectStoreNameIndex } from "../../../shared/resourceNames/storeNameIndex";
import {
  fetchAllOutputs,
  selectAllOutputs,
  selectAllOutputsStatus,
} from "../../pipelines/state/outputsSlice";
import { fetchOutputs, type OutputSummary } from "../services/outputsService";
import { postAuthoringOutcome } from "../services/authoringService";
import { applyProposal } from "../state/dashboardsSlice";
import { EMPTY_WORKSPACE_COPY } from "../utils/emptyWorkspaceCopy";
import {
  classifyRequestError,
  type RequestErrorKind,
} from "../../../services/classifyRequestError";
import { ProposalReview, type ReviewOutput } from "./ProposalReview";
import type { DashboardProposal } from "../types/proposal";
import { Columns3 } from "lucide-react";

/** Route container for the Proposal Review UI (HEL-224).
 *
 *  The proposal comes from either (a) router `location.state.proposal` (e.g.
 *  produced by the MCP `propose_dashboard` tool and handed to the app) or
 *  (b) — DEV builds only (F-002) — a demo proposal synthesized from the first
 *  Output in the workspace, the fixture path used for
 *  local development and Playwright. This route sits inside `ProtectedRoute`
 *  with no other gate, so a signed-in production user landing here with no
 *  `location.state` (a stale bookmark, a back-navigation, a typo) used to get
 *  a *live, applyable* proposal synthesized from their own real data instead
 *  of a "nothing to review" message — see F-002. Wiring an in-app
 *  natural-language → Claude author for the proposal is a deliberate
 *  follow-on and is intentionally not done here. */
export function ProposalReviewPage() {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const location = useLocation();
  const routeState = location.state as {
    proposal?: DashboardProposal;
    authoringRequestId?: string;
  } | null;
  const stateProposal = routeState?.proposal;
  // HEL-401 design.md D4 — additive, alongside `proposal`. Present only when the proposal came
  // from a successful AI-authoring call (AuthoringChatDrawer's "Review & apply"); absent for the
  // pre-existing MCP hand-off and demo-fixture paths, which never carry one — Accept/Reject below
  // skip the new outcome call entirely in that case, unchanged from today's behavior.
  const authoringRequestId = routeState?.authoringRequestId;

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
  // whether `location.state` is empty. A signed-in prod user reaching this
  // route with no state (stale bookmark, back-navigation) gets an explicit
  // "nothing to review" message instead of a live proposal synthesized from
  // their own real data.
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

  // HEL-539 (design.md D5/task 2.8) — today's single `.catch`-only setter
  // above never resets `loadError`/`loadErrorKind`, so a successful retry
  // would otherwise still render the stale error forever. Clearing them here
  // (in addition to bumping retryToken) guarantees the EmptyState error
  // branch below stops rendering the instant a retry starts, not only once
  // it resolves.
  function handleRetryLoad() {
    setLoadError(null);
    setLoadErrorKind(null);
    setRetrying(true);
    setRetryToken((t) => t + 1);
  }

  // HEL-2042 D2a: on the real hand-off path the workspace's Outputs come from the store's all-Outputs list, loaded once
  // here when idle (the command palette is the only other loader), so a bound Output is named and "not found" is only
  // claimed after the list has loaded. The DEV demo-fixture path keeps its own fetch above.
  const storeOutputs = useAppSelector(selectAllOutputs);
  const storeOutputsStatus = useAppSelector(selectAllOutputsStatus);
  const storeIndex = useAppSelector(selectStoreNameIndex);
  const requestedOutputs = useRef(false);
  useEffect(() => {
    if (!stateProposal || storeOutputsStatus !== "idle" || requestedOutputs.current) return;
    requestedOutputs.current = true;
    void dispatch(fetchAllOutputs());
  }, [stateProposal, storeOutputsStatus, dispatch]);

  const reviewOutputs = useMemo(
    () => (stateProposal ? storeOutputs : (outputs ?? [])),
    [stateProposal, storeOutputs, outputs],
  );
  const outputsStatus = stateProposal
    ? storeOutputsStatus
    : outputs !== null
      ? ("succeeded" as const)
      : ("loading" as const);

  const outputsById = useMemo<Record<string, ReviewOutput>>(() => {
    const map: Record<string, ReviewOutput> = {};
    for (const output of reviewOutputs) map[output.id] = { name: output.name };
    return map;
  }, [reviewOutputs]);

  const proposal = useMemo<DashboardProposal | null>(() => {
    if (stateProposal) return stateProposal;
    if (!useDemoFixture || !outputs) return null;
    return synthesizeDemoProposal(outputs);
  }, [stateProposal, useDemoFixture, outputs]);

  const nameIndex = useMemo(
    () => mergeNameIndexes(createNameIndex(entriesFromProposal("dashboard", proposal)), storeIndex),
    [proposal, storeIndex],
  );

  const handleAccept = async (edited: DashboardProposal) => {
    setApplying(true);
    setApplyError(null);
    try {
      // The thunk's fulfilled reducer inserts and selects the created dashboard
      // in the same dispatch cycle, so the sidebar list is never stale (HEL-290).
      await dispatch(applyProposal(edited)).unwrap();
      // HEL-401 design.md D4: fired AFTER apply succeeds, only when this proposal came from a
      // successful AI-authoring call — fire-and-forget (telemetry only, never blocks/affects the
      // real navigation below on failure).
      if (authoringRequestId) {
        postAuthoringOutcome(authoringRequestId, "accepted").catch(() => {
          // Telemetry data loss doesn't corrupt or block any real user-facing action — the apply
          // above already completed (design.md's own stated trade-off).
        });
      }
      navigate("/dashboards");
    } catch (err) {
      setApplyError(typeof err === "string" ? err : "Failed to apply the proposal.");
      setApplying(false);
    }
  };

  const handleReject = () => {
    // HEL-401 design.md D4: fire-and-forget, closing the one confirmed gap — reject previously had
    // no backend touchpoint at all. Only fires when this proposal came from a successful
    // AI-authoring call, never for the pre-existing MCP/demo entry paths.
    if (authoringRequestId) {
      postAuthoringOutcome(authoringRequestId, "rejected").catch(() => {
        // See handleAccept's identical rationale — telemetry loss is acceptable.
      });
    }
    navigate("/dashboards");
  };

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
        nameIndex={nameIndex}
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

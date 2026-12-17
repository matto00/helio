import { isAnyOf } from "@reduxjs/toolkit";

import type { AppStartListening } from "../../../store/listenerMiddleware";
import type { AppDispatch, RootState } from "../../../store/store";
import { fetchDashboards as fetchDashboardsRequest } from "../../dashboards/services/dashboardService";
import { dashboardRemoved, dashboardUpserted } from "../../dashboards/state/dashboardsSlice";
import { withPendingLayoutKept } from "../../dashboards/state/dashboardsSliceHelpers";
import { refreshLoadedDashboardPanels } from "../../patchSets/state/patchSetsSlice";
import { refreshListsForEdits } from "../../patchSets/state/refreshListsForEdits";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import { conversationCreated, converse, selectConversation } from "./assistantConversationsSlice";
import {
  outcomeRecorded,
  selectConversationLoaded,
  selectProposalOutcomes,
} from "./proposalOutcomesSlice";

// HEL-2043 (evaluation-3): the store learns of an applied proposal in ONE place, whether or not a card is mounted. An
// outcome becoming `applied` (this tab's 200, a 409 from another tab, the poll, or a conversation response read after the
// reader had left) brings dashboards, pipelines, sources and the loaded dashboard's panels up to date, once per apply.
// A delete is in the outcome's notes, not its links, so a fresh patch set reconciles the whole lists instead of only what
// the links name. An outcome that is already applied when a conversation first loads only makes sure its dashboards are in.

async function refreshAfterApplied(
  outcome: ProposalOutcome,
  fresh: boolean,
  dispatch: AppDispatch,
  getState: () => RootState,
): Promise<void> {
  const linked = outcome.links.filter((l) => l.kind === "dashboard").map((l) => l.id);
  // Taken BEFORE the list request is sent: a dashboard created while it is in flight is not in this set, so the reconcile
  // below can never remove it.
  const knownBefore = new Set(getState().dashboards.items.map((d) => d.id));
  const missing = linked.some((id) => !knownBefore.has(id));
  if (fresh || missing) {
    try {
      const list = await fetchDashboardsRequest();
      for (const id of linked) {
        const found = list.find((d) => d.id === id);
        if (found) dispatch(dashboardUpserted(withPendingLayoutKept(found, getState().dashboards)));
      }
      if (fresh && outcome.kind === "patch") {
        const listed = new Set(list.map((d) => d.id));
        for (const id of knownBefore) {
          if (!listed.has(id)) dispatch(dashboardRemoved(id));
        }
      }
    } catch {
      // The link then opens what the store has; the next list load fixes it.
    }
  }
  if (!fresh) return;
  const panelIds = new Set(linked);
  const loaded = getState().panels.loadedDashboardId;
  if (outcome.kind === "patch" && loaded) panelIds.add(loaded);
  for (const id of panelIds) refreshLoadedDashboardPanels(id, dispatch, getState);
  // A patch set does not say here which edits it held, so every list it can touch is read; any other outcome reads the
  // lists it links to.
  refreshListsForEdits(
    outcome.kind === "patch"
      ? "all"
      : outcome.links.flatMap((l) =>
          l.kind === "dashboard" ? [] : [{ target: { kind: l.kind }, op: "create" }],
        ),
    dispatch,
    getState,
  );
}

// When this tab started. An outcome the server stamped after it was applied while this tab was open, even when this tab
// meets it for the first time (another tab applied it while the reader was elsewhere), so the lists the tab holds are
// older than it. A client clock that runs ahead of the server only makes an old outcome look old; one that runs behind
// makes it look new, which costs one extra refresh.
const TAB_STARTED_AT = Date.now();
const appliedSinceTabStart = (outcome: ProposalOutcome) =>
  Date.parse(outcome.updatedAt) > TAB_STARTED_AT;

const outcomeSources = isAnyOf(
  outcomeRecorded,
  selectConversation.fulfilled,
  converse.fulfilled,
  conversationCreated,
);

export function addProposalOutcomeListeners(startListening: AppStartListening) {
  startListening({
    matcher: outcomeSources,
    effect: (action, api) => {
      // Read the previous state synchronously: it is gone once the effect awaits.
      const isRecord = outcomeRecorded.match(action);
      const conversationId = isRecord ? action.payload.conversationId : action.payload?.id;
      if (!conversationId) return;
      const original = api.getOriginalState();
      const conversationHeld = selectConversationLoaded(original, conversationId);
      const before = selectProposalOutcomes(original, conversationId);
      const after = selectProposalOutcomes(api.getState(), conversationId);
      for (const outcome of Object.values(after)) {
        if (outcome.status !== "applied" || before[outcome.toolUseId]?.status === "applied")
          continue;
        // A recorded outcome is always something this session just learned. One that arrives with a conversation
        // response is fresh when the store already held this conversation (another tab, or a slow answer the reader left
        // behind, applied it since); only a conversation loaded for the first time carries outcomes that are old news.
        const fresh =
          isRecord ||
          conversationHeld ||
          before[outcome.toolUseId] !== undefined ||
          appliedSinceTabStart(outcome);
        void api.dispatch((d, getState) => refreshAfterApplied(outcome, fresh, d, getState));
      }
    },
  });
}

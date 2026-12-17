import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { patchSetsReducer } from "../../patchSets/state/patchSetsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { nameIndexReducers } from "../../../test/nameIndexReducers";
import { assistantConversationsReducer } from "../state/assistantConversationsSlice";
import { outcomeRecorded, proposalOutcomesReducer } from "../state/proposalOutcomesSlice";
import type { ExtractedProposal } from "../proposalExtraction";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import { ProposalCard } from "../ui/proposalCard/ProposalCard";
import type { DashboardProposal } from "../../dashboards/types/proposal";
import type { PatchSet, PatchSetPreviewResponse } from "../../patchSets/types/patchSet";

// HEL-2043: the shared setup of the ProposalCard specs. Each spec file declares its own jest.mock calls (hoisting).

export const CONVERSATION_ID = "conv-1";
export const DASHBOARD_TOOL_USE = "tu_dash";
export const PATCH_TOOL_USE = "tu_patch";
export const PANEL_ID = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";

export const dashboardProposal: DashboardProposal = {
  dashboardName: "Sales overview",
  panels: [{ title: "Notes", type: "text", content: "hello" }],
};

export const patchSet: PatchSet = {
  summary: "Rename the panel",
  proposalId: "22222222-2222-4222-8222-222222222222",
  edits: [{ target: { kind: "panel", id: PANEL_ID }, op: "update", patch: { title: "New title" } }],
};

export const patchPreview: PatchSetPreviewResponse = {
  edits: [
    {
      index: 0,
      kind: "panel",
      op: "update",
      before: { id: PANEL_ID, title: "Old title" },
      after: { id: PANEL_ID, title: "New title" },
      impact: [],
      fingerprint: "fp-1",
    },
  ],
};

export const dashboardExtracted: ExtractedProposal = {
  toolUseId: DASHBOARD_TOOL_USE,
  kind: "dashboard",
  input: dashboardProposal,
  turnIndex: 1,
};

export const patchExtracted: ExtractedProposal = {
  toolUseId: PATCH_TOOL_USE,
  kind: "patch",
  input: patchSet,
  turnIndex: 1,
};

export function outcomeOf(
  toolUseId: string,
  kind: ProposalOutcome["kind"],
  status: ProposalOutcome["status"],
  extra: Partial<ProposalOutcome> = {},
): ProposalOutcome {
  return {
    toolUseId,
    kind,
    status,
    retryable: false,
    links: [],
    notes: [],
    updatedAt: "2026-01-01T00:00:00Z",
    ...extra,
  };
}

export function makeCardStore(outcomes: ProposalOutcome[] = []) {
  const store = configureStore({
    reducer: {
      ...nameIndexReducers,
      dashboards: dashboardsReducer,
      panels: panelsReducer,
      patchSets: patchSetsReducer,
      toasts: toastsReducer,
      assistantConversations: assistantConversationsReducer,
      proposalOutcomes: proposalOutcomesReducer,
    },
    middleware: (getDefault) => getDefault({ serializableCheck: false }),
  });
  for (const outcome of outcomes) {
    store.dispatch(outcomeRecorded({ conversationId: CONVERSATION_ID, outcome }));
  }
  return store;
}

export function renderCard(
  proposal: ExtractedProposal,
  options: { outcomes?: ProposalOutcome[]; replaced?: boolean } = {},
) {
  const store = makeCardStore(options.outcomes);
  const view = render(
    <Provider store={store}>
      <MemoryRouter>
        <ProposalCard
          conversationId={CONVERSATION_ID}
          proposal={proposal}
          replaced={options.replaced ?? false}
        />
      </MemoryRouter>
    </Provider>,
  );
  return { store, ...view };
}

export function stubDialog() {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
}

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import {
  dashboardExtracted,
  dashboardProposal,
  outcomeOf,
  patchExtracted,
  patchPreview,
  patchSet,
  renderCard,
  stubDialog,
  CONVERSATION_ID,
  DASHBOARD_TOOL_USE,
  PANEL_ID,
  PATCH_TOOL_USE,
} from "../../test/proposalCardHarness";
import type { ProposalDecision } from "../../services/proposalOutcomeService";

// HEL-2043 D8: what a click does. One apply per click and none re-sent, the 409 shapes, the patch re-preview rules.

jest.mock("../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../pipelines/services/outputService"),
  listAllOutputs: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../../patchSets/services/patchSetService", () => ({
  ...jest.requireActual("../../../patchSets/services/patchSetService"),
  previewPatchSet: jest.fn(),
  undoPatchSet: jest.fn(),
}));
jest.mock("../../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../../services/proposalOutcomeService", () => ({
  applyProposalOutcome: jest.fn(),
  rejectProposalOutcome: jest.fn(),
}));
jest.mock("../../services/assistantConversationsService", () => ({
  ...jest.requireActual("../../services/assistantConversationsService"),
  getConversation: jest.fn(),
}));

import { fetchDashboards } from "../../../dashboards/services/dashboardService";
import { previewPatchSet, undoPatchSet } from "../../../patchSets/services/patchSetService";
import { listAllOutputs } from "../../../pipelines/services/outputService";
import { getConversation } from "../../services/assistantConversationsService";
import { applyProposalOutcome, rejectProposalOutcome } from "../../services/proposalOutcomeService";

const apply = jest.mocked(applyProposalOutcome);
const reject = jest.mocked(rejectProposalOutcome);
const preview = jest.mocked(previewPatchSet);
const undo = jest.mocked(undoPatchSet);

beforeAll(stubDialog);
beforeEach(() => {
  jest.resetAllMocks();
  // `resetAllMocks` also strips the dialog stub's implementation, so it is installed again.
  stubDialog();
  jest.mocked(fetchDashboards).mockResolvedValue([]);
  jest.mocked(listAllOutputs).mockResolvedValue([]);
  preview.mockResolvedValue(patchPreview);
  // `resetAllMocks` also strips the undo mock, so it is installed again (HEL-2179).
  undo.mockResolvedValue({ edits: [{ index: 0, status: "restored" }] });
});

const applied = (id: string, kind: "dashboard" | "patch") =>
  ({
    kind: "recorded",
    outcome: outcomeOf(id, kind, "applied", {
      links: [{ kind: "dashboard", id: "d1", name: "Sales overview" }],
      applicationId: kind === "patch" ? "app-1" : undefined,
    }),
  }) as ProposalDecision;

describe("ProposalCard: dashboard actions", () => {
  it("Apply sends the reviewed copy once and renders the recorded outcome", async () => {
    apply.mockResolvedValue(applied(DASHBOARD_TOOL_USE, "dashboard"));
    renderCard(dashboardExtracted);
    fireEvent.change(await screen.findByDisplayValue("Sales overview"), {
      target: { value: "Renamed board" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await screen.findByText("Applied");
    expect(apply).toHaveBeenCalledTimes(1);
    expect(apply).toHaveBeenCalledWith(CONVERSATION_ID, DASHBOARD_TOOL_USE, {
      proposal: { dashboardName: "Renamed board", panels: dashboardProposal.panels },
    });
    expect(screen.getByRole("link", { name: "Sales overview" })).toBeInTheDocument();
  });

  it("a double click sends one apply and both actions are disabled until the response", async () => {
    let finish: (d: ProposalDecision) => void = () => undefined;
    apply.mockReturnValue(new Promise<ProposalDecision>((resolve) => (finish = resolve)));
    renderCard(dashboardExtracted);
    const button = await screen.findByRole("button", { name: "Apply" });
    fireEvent.click(button);
    fireEvent.click(button);
    expect(apply).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Reject" })).toBeDisabled();
    await act(async () => finish(applied(DASHBOARD_TOOL_USE, "dashboard")));
    expect(await screen.findByText("Applied")).toBeInTheDocument();
  });

  it("a 409 already-decided renders the outcome it carries", async () => {
    apply.mockResolvedValue({
      kind: "decided",
      outcome: outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "rejected"),
    });
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    expect(await screen.findByText("Rejected")).toBeInTheDocument();
  });

  it("a 409 PROPOSAL_REPLACED renders Replaced by a later proposal (second tab)", async () => {
    apply.mockResolvedValue({ kind: "replaced" });
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    expect(await screen.findByText("Replaced by a later proposal")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
  });

  it("a refused apply that recorded a retryable failure offers Apply again, and retry sends again", async () => {
    apply.mockResolvedValueOnce({
      kind: "recorded",
      outcome: outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "failed", {
        retryable: true,
        reason: "Panel 1 is bound to an Output that does not exist.",
      }),
    });
    apply.mockResolvedValueOnce(applied(DASHBOARD_TOOL_USE, "dashboard"));
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Didn't apply:");
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByText("Applied")).toBeInTheDocument();
    expect(apply).toHaveBeenCalledTimes(2);
  });

  it("a request error that is not a recorded outcome shows the message and keeps the actions", async () => {
    apply.mockResolvedValue({ kind: "failed", message: "Not found." });
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Not found.");
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
  });

  it("Reject records Rejected", async () => {
    reject.mockResolvedValue({
      kind: "recorded",
      outcome: outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "rejected"),
    });
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Reject" }));
    expect(await screen.findByText("Rejected")).toBeInTheDocument();
    expect(reject).toHaveBeenCalledWith(CONVERSATION_ID, DASHBOARD_TOOL_USE);
  });

  it("a Reject with no response shows an error, never Applying…, starts no poll and keeps both actions (re-sending a reject is safe)", async () => {
    reject.mockResolvedValue({ kind: "no-response" });
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Reject" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Couldn't reach the server. Try again.",
    );
    expect(screen.queryByText("Applying…")).not.toBeInTheDocument();
    expect(screen.getByRole("group", { name: /dashboard proposal/i })).not.toHaveAttribute(
      "aria-busy",
    );
    expect(screen.getByRole("button", { name: "Reject" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
    expect(jest.mocked(getConversation)).not.toHaveBeenCalled();
    reject.mockResolvedValue({
      kind: "recorded",
      outcome: outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "rejected"),
    });
    fireEvent.click(screen.getByRole("button", { name: "Reject" }));
    expect(await screen.findByText("Rejected")).toBeInTheDocument();
    expect(reject).toHaveBeenCalledTimes(2);
  });

  it("Open full size shows the same body and actions in a dialog, once", async () => {
    renderCard(dashboardExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Open full size" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toBeInTheDocument();
    expect(screen.getAllByDisplayValue("Sales overview")).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: "Apply" })).toHaveLength(1);
  });
});

describe("ProposalCard: patch actions", () => {
  it("Apply sends the patch set stamped with the previewed fingerprints, then shows the Undo toast once", async () => {
    apply.mockResolvedValue(applied(PATCH_TOOL_USE, "patch"));
    const { store } = renderCard(patchExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    await screen.findByText("Applied");
    const body = apply.mock.calls[0][2] as { patchSet: typeof patchSet };
    expect(body.patchSet.edits[0].target.fingerprint).toBe("fp-1");
    expect(body.patchSet.proposalId).toBe(patchSet.proposalId);
    const toasts = store.getState().toasts.items;
    expect(toasts).toHaveLength(1);
    expect(toasts[0]).toMatchObject({ message: "Applied.", action: { label: "Undo" } });
  });

  it("an undo that answers 200 with the edit not undone names the panel the preview knows, never Undone. (HEL-2179)", async () => {
    // The edit's own patch carries no title: "Sales" is known only from the preview, so the card must hand its name
    // index to the applied toast.
    const unnamed = {
      ...patchExtracted,
      input: {
        ...patchSet,
        edits: [{ target: { kind: "panel", id: PANEL_ID }, op: "update", patch: { config: {} } }],
      },
    } as unknown as typeof patchExtracted;
    preview.mockResolvedValue({
      edits: [
        {
          ...patchPreview.edits[0],
          before: { id: PANEL_ID, title: "Sales" },
          after: { id: PANEL_ID, title: "Sales" },
        },
      ],
    });
    apply.mockResolvedValue(applied(PATCH_TOOL_USE, "patch"));
    undo.mockResolvedValue({ edits: [{ index: 0, status: "failed" }] });
    const { store } = renderCard(unnamed);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    await screen.findByText("Applied");
    const action = store.getState().toasts.items[0].action;
    if (!action) throw new Error("expected an Undo action");
    await act(async () => {
      action.onClick();
    });
    await waitFor(() => expect(undo).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(store.getState().toasts.items.length).toBeGreaterThan(0));
    const items = store.getState().toasts.items;
    const toast = items[items.length - 1];
    expect(toast.message).not.toBe("Undone.");
    expect(toast.message).toContain("Nothing was undone");
    expect(toast.message).toContain("the Sales panel");
  });

  it("a PATCH_SET_STALE 409 shows the conflict banner and Re-preview; Re-preview previews again", async () => {
    apply.mockResolvedValue({
      kind: "stale",
      rejection: {
        code: "PATCH_SET_STALE",
        message: "changed",
        staleTargets: [{ index: 0, kind: "panel", id: "p1" }],
      },
    });
    renderCard(patchExtracted);
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    expect(await screen.findByText(/changed since this preview/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Re-preview" }));
    await waitFor(() => expect(preview).toHaveBeenCalledTimes(2));
    expect(await screen.findByRole("button", { name: "Apply" })).toBeEnabled();
  });

  it("a retry after a retryable failure re-previews before it applies, with the fresh fingerprints", async () => {
    apply.mockResolvedValue(applied(PATCH_TOOL_USE, "patch"));
    preview.mockResolvedValue({
      edits: [{ ...patchPreview.edits[0], fingerprint: "fp-fresh" }],
    });
    renderCard(patchExtracted, {
      outcomes: [
        outcomeOf(PATCH_TOOL_USE, "patch", "failed", {
          retryable: true,
          reason: "Panel not found.",
        }),
      ],
    });
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    await screen.findByText("Applied");
    expect(preview.mock.invocationCallOrder[preview.mock.calls.length - 1]).toBeLessThan(
      apply.mock.invocationCallOrder[0],
    );
    const body = apply.mock.calls[0][2] as { patchSet: typeof patchSet };
    expect(body.patchSet.edits[0].target.fingerprint).toBe("fp-fresh");
  });

  it("a retry whose re-preview fails shows the preview error, keeps Reject, and sends no apply", async () => {
    preview.mockRejectedValue(new Error("gone"));
    renderCard(patchExtracted, {
      outcomes: [
        outcomeOf(PATCH_TOOL_USE, "patch", "failed", {
          retryable: true,
          reason: "Panel not found.",
        }),
      ],
    });
    expect(await screen.findByText(/Couldn't preview these changes/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Reject" })).toBeEnabled();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    expect(apply).not.toHaveBeenCalled();
  });
});

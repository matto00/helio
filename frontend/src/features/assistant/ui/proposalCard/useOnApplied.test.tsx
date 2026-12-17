import { act, renderHook, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import type { ReactNode } from "react";

import { undoPatchSet } from "../../../patchSets/services/patchSetService";
import { makeStore } from "../../../patchSets/test/PatchSetReviewPageFixtures";
import type { PatchSet } from "../../../patchSets/types/patchSet";
import type { ExtractedProposal } from "../../proposalExtraction";
import type { ProposalOutcome } from "../../proposalOutcomeTypes";
import { useOnApplied } from "./useOnApplied";

jest.mock("../../../patchSets/services/patchSetService", () =>
  require("../../../patchSets/test/PatchSetReviewPageMockFactories").patchSetServiceMock(),
);

const mockedUndo = jest.mocked(undoPatchSet);

function proposalFor(patchSet: PatchSet): ExtractedProposal {
  return { kind: "patch", input: patchSet } as unknown as ExtractedProposal;
}

const outcome = { applicationId: "app-1" } as unknown as ProposalOutcome;

function setup(patchSet: PatchSet) {
  const store = makeStore();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <Provider store={store}>{children}</Provider>
  );
  const { result } = renderHook(() => useOnApplied(proposalFor(patchSet)), { wrapper });
  act(() => result.current(outcome));
  return store;
}

describe("useOnApplied, the in-conversation Applied toast (HEL-2176)", () => {
  it("shows a plain sentence, never target.kind, when the server refuses to undo an Output edit", async () => {
    mockedUndo.mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 409,
        data: { message: "edit 0: no undo path for target.kind 'output' op 'update'" },
      },
    });
    const store = setup({
      edits: [{ target: { kind: "output", id: "o1" }, op: "update", patch: { name: "N" } }],
    });
    const action = store.getState().toasts.items[0].action;
    if (!action) throw new Error("expected an Undo action");
    await act(async () => {
      action.onClick();
    });
    await waitFor(() =>
      expect(store.getState().toasts.items.some((t) => t.variant === "error")).toBe(true),
    );
    const error = store.getState().toasts.items.find((t) => t.variant === "error");
    expect(error?.message).not.toContain("target.kind");
    expect(error?.message).toBe(
      "Nothing was undone: something this change touched has been edited or removed since.",
    );
  });

  it("does not say Undone. when the undo answers 200 with an edit not undone (HEL-2179)", async () => {
    mockedUndo.mockResolvedValueOnce({
      edits: [
        { index: 0, status: "failed" },
        { index: 1, status: "restored" },
      ],
    });
    const store = setup({
      edits: [
        { target: { kind: "panel", id: "p1" }, op: "update", patch: { title: "Revenue" } },
        { target: { kind: "panel", id: "p2" }, op: "update", patch: { title: "Costs" } },
      ],
    });
    const action = store.getState().toasts.items[0].action;
    if (!action) throw new Error("expected an Undo action");
    await act(async () => {
      action.onClick();
    });
    await waitFor(() => expect(mockedUndo).toHaveBeenCalled());
    await waitFor(() => expect(store.getState().toasts.items.length).toBeGreaterThan(0));
    const items = store.getState().toasts.items;
    const toast = items[items.length - 1];
    expect(toast.message).not.toBe("Undone.");
    expect(toast.message).toContain("Partly undone");
    expect(toast.message).toContain("Revenue");
    expect(toast.message).not.toContain("Costs");
  });

  it("says nothing was undone when the only edit came back not undone (HEL-2179)", async () => {
    mockedUndo.mockResolvedValueOnce({ edits: [{ index: 0, status: "notAttempted" }] });
    const store = setup({
      edits: [{ target: { kind: "panel", id: "p1" }, op: "update", patch: { title: "Revenue" } }],
    });
    const action = store.getState().toasts.items[0].action;
    if (!action) throw new Error("expected an Undo action");
    await act(async () => {
      action.onClick();
    });
    await waitFor(() => expect(mockedUndo).toHaveBeenCalled());
    await waitFor(() => expect(store.getState().toasts.items.length).toBeGreaterThan(0));
    const items = store.getState().toasts.items;
    const toast = items[items.length - 1];
    expect(toast.message).not.toBe("Undone.");
    expect(toast.message).toContain("Nothing was undone");
    expect(toast.message).toContain("Revenue");
  });

  it("offers no Undo for an applied Output delete", () => {
    const store = setup({ edits: [{ target: { kind: "output", id: "o1" }, op: "delete" }] });
    const toast = store.getState().toasts.items[0];
    expect(toast.action).toBeUndefined();
    expect(toast.message).toBe(
      "Applied. Undo isn't available: removing an Output can't be undone.",
    );
  });
});

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchDashboards } from "../../dashboards/services/dashboardService";
import { fetchPanels } from "../../panels/services/panelService";
import { applyPatchSet, previewPatchSet, undoPatchSet } from "../services/patchSetService";
import type { PatchSet, PatchSetUndoResponse } from "../types/patchSet";
import {
  demoDashboard,
  demoPanel,
  renderPage,
  sampleApplyResponseWithApplicationId,
  samplePreview,
} from "../test/PatchSetReviewPageFixtures";

// HEL-2179: an undo that answers 200 with some edits not undone must not say "Undone." on the review page.

jest.mock("../../dashboards/services/dashboardService", () =>
  require("../test/PatchSetReviewPageMockFactories").dashboardServiceMock(),
);
jest.mock("../../panels/services/panelService", () =>
  require("../test/PatchSetReviewPageMockFactories").panelServiceMock(),
);
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
}));
jest.mock("../services/patchSetService", () =>
  require("../test/PatchSetReviewPageMockFactories").patchSetServiceMock(),
);

const mockedPreviewPatchSet = jest.mocked(previewPatchSet);
const mockedApplyPatchSet = jest.mocked(applyPatchSet);
const mockedUndoPatchSet = jest.mocked(undoPatchSet);

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

beforeEach(() => {
  jest.clearAllMocks();
  jest.mocked(fetchDashboards).mockResolvedValue([demoDashboard]);
  jest.mocked(fetchPanels).mockResolvedValue([demoPanel]);
});

const threeEdits: PatchSet = {
  summary: "Rename three things",
  edits: [
    { target: { kind: "panel", id: "panel-2" }, op: "update", patch: { title: "Sales" } },
    { target: { kind: "panel", id: "panel-3" }, op: "update", patch: { title: "Revenue" } },
    { target: { kind: "panel", id: "panel-4" }, op: "update", patch: { title: "Costs" } },
  ],
};
const oneEdit: PatchSet = {
  summary: "Rename a panel",
  edits: [{ target: { kind: "panel", id: "panel-3" }, op: "update", patch: { title: "Revenue" } }],
};

async function undoWith(patchSet: PatchSet, response: PatchSetUndoResponse) {
  mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("x"));
  mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
  mockedUndoPatchSet.mockResolvedValueOnce(response);
  const { store } = renderPage({ patchSet });
  await screen.findByRole("button", { name: /accept & apply/i });
  fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));
  await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
  const undoAction = store.getState().toasts.items[0].action;
  if (!undoAction) throw new Error("expected an Undo action on the toast");
  await act(async () => {
    undoAction.onClick();
  });
  await waitFor(() => expect(mockedUndoPatchSet).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(store.getState().toasts.items.length).toBeGreaterThan(0));
  return store.getState().toasts.items[store.getState().toasts.items.length - 1];
}

describe("PatchSetReviewPage undo that answers 200 with edits not undone (HEL-2179)", () => {
  it("says the undo was partial and names what was not undone, by name, without internals", async () => {
    const toast = await undoWith(threeEdits, {
      edits: [
        { index: 0, status: "notAttempted" },
        { index: 1, status: "failed" },
        { index: 2, status: "restored" },
      ],
    });
    expect(toast.message).not.toBe("Undone.");
    expect(toast.message).toContain("Partly undone");
    expect(toast.message).toContain("Sales");
    expect(toast.message).toContain("Revenue");
    expect(toast.message).not.toContain("Costs");
    expect(toast.message).not.toMatch(/failed|notAttempted|edit \d|panel-\d/);
  });

  it("says nothing was undone when the one edit came back not undone", async () => {
    const toast = await undoWith(oneEdit, { edits: [{ index: 0, status: "failed" }] });
    expect(toast.message).not.toBe("Undone.");
    expect(toast.message).toContain("Nothing was undone");
    expect(toast.message).toContain("Revenue");
    expect(toast.variant).not.toBe("success");
  });
});

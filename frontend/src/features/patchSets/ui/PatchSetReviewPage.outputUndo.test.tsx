import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchDashboards } from "../../dashboards/services/dashboardService";
import { fetchPanels } from "../../panels/services/panelService";
import { applyPatchSet, previewPatchSet, undoPatchSet } from "../services/patchSetService";
import type { PatchSet } from "../types/patchSet";
import {
  demoDashboard,
  demoPanel,
  renderPage,
  sampleApplyResponseWithApplicationId,
  samplePreview,
} from "../test/PatchSetReviewPageFixtures";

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

const outputUpdateSet: PatchSet = {
  summary: "Rename an Output",
  edits: [
    { target: { kind: "output", id: "o1" }, op: "update", patch: { name: "Sales by region" } },
  ],
};
const outputDeleteSet: PatchSet = {
  summary: "Remove an Output",
  edits: [{ target: { kind: "output", id: "o1" }, op: "delete" }],
};

/** Applies `patchSet` on the review page and returns the store once the "Applied." toast is up. */
async function applyOn(patchSet: PatchSet) {
  mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("x"));
  mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
  const { store } = renderPage({ patchSet });
  await screen.findByRole("button", { name: /accept & apply/i });
  fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));
  await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
  return store;
}

async function clickUndoAndGetErrorMessage(patchSet: PatchSet, rejection: unknown) {
  mockedUndoPatchSet.mockRejectedValueOnce(rejection);
  const store = await applyOn(patchSet);
  const undoAction = store.getState().toasts.items[0].action;
  if (!undoAction) throw new Error("expected an Undo action on the toast");
  await act(async () => {
    undoAction.onClick();
  });
  await waitFor(() =>
    expect(store.getState().toasts.items.some((t) => t.variant === "error")).toBe(true),
  );
  return store.getState().toasts.items.find((t) => t.variant === "error")?.message ?? "";
}

function conflict(message: string) {
  return { isAxiosError: true, response: { status: 409, data: { message } } };
}

describe("PatchSetReviewPage undo of an Output edit (HEL-2176)", () => {
  it("never shows the server's internal kind text when the undo is refused", async () => {
    const message = await clickUndoAndGetErrorMessage(
      outputUpdateSet,
      conflict("edit 0: no undo path for target.kind 'output' op 'update'"),
    );
    expect(message).not.toContain("target.kind");
    expect(message).not.toContain("edit 0");
    expect(message).toBe(
      "Nothing was undone: something this change touched has been edited or removed since.",
    );
  });

  it("keeps the named detail of a refusal and drops the edit number and internal kind", async () => {
    const message = await clickUndoAndGetErrorMessage(
      outputUpdateSet,
      conflict(
        'edit 0 (panel create): 2 panel(s) were added to the Output "Sales" on dashboard "Q3"; remove or rebind them before undoing',
      ),
    );
    expect(message).toBe(
      'Nothing was undone: 2 panel(s) were added to the Output "Sales" on dashboard "Q3"; remove or rebind them before undoing.',
    );
  });

  it("offers no Undo for an applied Output delete, and says why in plain words", async () => {
    const store = await applyOn(outputDeleteSet);
    const toast = store.getState().toasts.items[0];
    expect(toast.action).toBeUndefined();
    expect(toast.message).toBe(
      "Applied. Undo isn't available: removing an Output can't be undone.",
    );
  });

  it("still offers Undo for an applied Output update", async () => {
    const store = await applyOn(outputUpdateSet);
    expect(store.getState().toasts.items[0].action?.label).toBe("Undo");
  });
});

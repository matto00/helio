import { act, screen, waitFor, fireEvent } from "@testing-library/react";

import { fetchDashboards } from "../../dashboards/services/dashboardService";
import { fetchPanels } from "../../panels/services/panelService";
import { applyPatchSet, previewPatchSet, undoPatchSet } from "../services/patchSetService";
import {
  demoDashboard,
  demoPanel,
  explicitPatchSet,
  renderPage,
  sampleApplyResponse,
  sampleApplyResponseWithApplicationId,
  samplePreview,
  sampleUndoResponse,
} from "../test/PatchSetReviewPageFixtures";

jest.mock("../../dashboards/services/dashboardService", () =>
  require("../test/PatchSetReviewPageMockFactories").dashboardServiceMock(),
);
jest.mock("../../panels/services/panelService", () =>
  require("../test/PatchSetReviewPageMockFactories").panelServiceMock(),
);
jest.mock("../services/patchSetService", () =>
  require("../test/PatchSetReviewPageMockFactories").patchSetServiceMock(),
);

const mockedFetchDashboards = jest.mocked(fetchDashboards);
const mockedFetchPanels = jest.mocked(fetchPanels);
const mockedPreviewPatchSet = jest.mocked(previewPatchSet);
const mockedApplyPatchSet = jest.mocked(applyPatchSet);
const mockedUndoPatchSet = jest.mocked(undoPatchSet);

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively (PatchSetReview.tsx renders a
  // native <dialog>) — mirrors ProposalReviewPage.test.tsx's own stub.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

beforeEach(() => {
  jest.clearAllMocks();
  mockedFetchDashboards.mockResolvedValue([demoDashboard]);
  mockedFetchPanels.mockResolvedValue([demoPanel]);
});

describe("PatchSetReviewPage", () => {
  // F-002: the demo-fixture synthesis path (`synthesizeDemoPatchSet`) is
  // DEV-build-only now — `config/env`'s `IS_DEV` is mocked `false` under
  // Jest (`src/test/envMock.ts`), so this exercises the same "no
  // location.state" entry a production user would actually hit. Route guard
  // regression: this must never reach a live, applyable patch set (or an
  // Accept/Apply dispatch) built from the workspace's own real data with no
  // explicit hand-off.
  it("shows a 'nothing to review' empty state — never synthesizes a demo patch set — when no router state is supplied", async () => {
    renderPage();

    await screen.findByText("Nothing to review");
    expect(mockedFetchDashboards).not.toHaveBeenCalled();
    expect(mockedFetchPanels).not.toHaveBeenCalled();
    expect(mockedPreviewPatchSet).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: /accept/i })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /back to dashboards/i }));
    await waitFor(() => {
      expect(screen.getByTestId("home-route")).toBeInTheDocument();
    });
  });

  it("renders location.state.patchSet's preview when one is supplied, skipping demo synthesis", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));

    renderPage({ patchSet: explicitPatchSet });

    await screen.findByText("Renamed");
    expect(mockedFetchDashboards).not.toHaveBeenCalled();
    expect(mockedPreviewPatchSet).toHaveBeenCalledWith(explicitPatchSet);
  });

  it("Accept dispatches applyPatchSet and navigates to /dashboards", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponse);

    renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(screen.getByTestId("home-route")).toBeInTheDocument();
    });
    expect(mockedApplyPatchSet).toHaveBeenCalledWith(explicitPatchSet);
  });

  it("does not restore an applyable review when Back is pressed after a successful apply (HEL-1458)", async () => {
    mockedPreviewPatchSet.mockResolvedValue(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValue(sampleApplyResponse);

    renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));
    await screen.findByTestId("home-route");

    fireEvent.click(screen.getByRole("button", { name: /history back/i }));
    // Let the remounted page's preview request settle, so an applyable review would be on screen by now.
    await act(async () => {
      await Promise.resolve();
    });

    expect(screen.queryByRole("button", { name: /accept & apply/i })).not.toBeInTheDocument();
    expect(mockedApplyPatchSet).toHaveBeenCalledTimes(1);
  });

  it("applies the patch set with the fingerprints from the preview it showed (HEL-1458)", async () => {
    const withFingerprint = samplePreview("Renamed");
    withFingerprint.edits[0].fingerprint = "v1:previewed";
    mockedPreviewPatchSet.mockResolvedValueOnce(withFingerprint);
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponse);

    renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => expect(mockedApplyPatchSet).toHaveBeenCalledTimes(1));
    expect(mockedApplyPatchSet.mock.calls[0][0].edits[0].target).toEqual({
      kind: "panel",
      id: "panel-2",
      fingerprint: "v1:previewed",
    });
  });

  it("shows the stale targets and a Re-preview action when apply answers 409, then re-previews on request (HEL-1458)", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 409,
        data: {
          message: "Nothing was applied: changed since the preview: edit 0 (panel panel-2).",
          code: "PATCH_SET_STALE",
          staleTargets: [{ index: 0, kind: "panel", id: "panel-2" }],
        },
      },
    });

    renderPage({ patchSet: explicitPatchSet });
    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    expect(
      await screen.findByText(/edit 1 \(the Renamed panel\) changed since this preview/i),
    ).toBeInTheDocument();
    expect(screen.queryByTestId("home-route")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /accept & apply/i })).not.toBeInTheDocument();

    const refreshed = samplePreview("Renamed again");
    refreshed.edits[0].fingerprint = "v1:fresh";
    mockedPreviewPatchSet.mockResolvedValueOnce(refreshed);
    fireEvent.click(screen.getByRole("button", { name: /re-preview/i }));

    await screen.findByText("Renamed again");
    expect(mockedPreviewPatchSet).toHaveBeenCalledTimes(2);
    expect(screen.queryByText(/changed since this preview/i)).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: /accept & apply/i })).toBeEnabled();
  });

  it("shows a final already-applied state, with no Apply or Re-preview action, when apply answers 409 PATCH_SET_ALREADY_APPLIED (HEL-1522)", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 409,
        data: { message: "This proposal was already applied.", code: "PATCH_SET_ALREADY_APPLIED" },
      },
    });

    renderPage({
      patchSet: { ...explicitPatchSet, proposalId: "0b8b5c4e-3d0a-4f3b-9d77-2a8d3c1f6a10" },
    });
    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    expect(await screen.findByText(/this proposal was already applied/i)).toBeInTheDocument();
    expect(screen.getByText(/ask for a new proposal/i)).toBeInTheDocument();
    expect(mockedApplyPatchSet.mock.calls[0][0].proposalId).toBe(
      "0b8b5c4e-3d0a-4f3b-9d77-2a8d3c1f6a10",
    );
    expect(screen.queryByRole("button", { name: /accept & apply/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /re-preview/i })).not.toBeInTheDocument();
    expect(screen.queryByTestId("home-route")).not.toBeInTheDocument();
  });

  it("Accept pushes an Undo toast with duration 0 when the apply response carries an applicationId", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);

    const { store } = renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(store.getState().toasts.items).toHaveLength(1);
    });
    const toast = store.getState().toasts.items[0];
    expect(toast.message).toBe("Applied.");
    expect(toast.duration).toBe(0);
    expect(toast.action?.label).toBe("Undo");
  });

  it("Accept does NOT push an Undo toast when the apply response carries no applicationId", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponse);

    const { store } = renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(screen.getByTestId("home-route")).toBeInTheDocument();
    });
    expect(store.getState().toasts.items).toHaveLength(0);
  });

  it("clicking the Undo toast action calls the undo endpoint with the applicationId, dismisses the Applied toast, and shows a follow-up toast", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
    mockedUndoPatchSet.mockResolvedValueOnce(sampleUndoResponse);

    const { store } = renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(store.getState().toasts.items).toHaveLength(1);
    });
    const appliedToastId = store.getState().toasts.items[0].id;

    const undoAction = store.getState().toasts.items[0].action;
    if (!undoAction) throw new Error("expected an Undo action on the toast");
    await act(async () => {
      undoAction.onClick();
    });

    expect(mockedUndoPatchSet).toHaveBeenCalledWith("app-1");
    await waitFor(() => {
      expect(store.getState().toasts.items.some((t) => t.message === "Undone.")).toBe(true);
    });
    // skeptic-final-1.md CR2 (final-gate REFUTE) / design.md D6: the "Applied." toast is
    // dismissed by its own Undo click, not left behind as a stale, still-clickable affordance
    // alongside the new "Undone." toast.
    expect(store.getState().toasts.items.some((t) => t.id === appliedToastId)).toBe(false);
  });
});

import { configureStore } from "@reduxjs/toolkit";
import { act, render, screen, waitFor, fireEvent } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { nameIndexReducers } from "../../../test/nameIndexReducers";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { patchSetsReducer } from "../state/patchSetsSlice";
import { fetchDashboards } from "../../dashboards/services/dashboardService";
import { fetchPanels } from "../../panels/services/panelService";
import { applyPatchSet, previewPatchSet, undoPatchSet } from "../services/patchSetService";
import { PatchSetReviewPage, baseTitle } from "./PatchSetReviewPage";
import type { Panel } from "../../panels/types/panel";
import {
  demoDashboard,
  demoPanel,
  explicitPatchSet,
  HomeProbe,
  renderPage,
  sampleApplyResponse,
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
  it("shows each kept inline source on its own line of one warning toast after an undo (HEL-1493)", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
    mockedUndoPatchSet.mockResolvedValueOnce({
      edits: [
        {
          index: 0,
          status: "restored",
          inlineSources: [
            { id: "s1", name: "Sales", result: "kept", reason: "Still used by pipeline P." },
            { id: "s2", result: "kept", reason: "The data source could not be removed." },
          ],
        },
      ],
    });

    const { store } = renderPage({ patchSet: explicitPatchSet });
    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));
    await waitFor(() => {
      expect(store.getState().toasts.items).toHaveLength(1);
    });
    const undoAction = store.getState().toasts.items[0].action;
    if (!undoAction) throw new Error("expected an Undo action on the toast");
    await act(async () => {
      undoAction.onClick();
    });

    await waitFor(() => {
      expect(store.getState().toasts.items.some((t) => t.variant === "warning")).toBe(true);
    });
    const warning = store.getState().toasts.items.find((t) => t.variant === "warning");
    expect(warning?.message.split("\n")).toEqual([
      "Undone.",
      'Kept data source "Sales": Still used by pipeline P.',
      "Kept a data source: The data source could not be removed.",
    ]);
  });

  it("clicking the Undo toast action shows an error toast when the undo call is rejected (e.g. a conflict)", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
    mockedUndoPatchSet.mockRejectedValueOnce({
      isAxiosError: true,
      response: { data: { message: "Cannot undo: the panel was changed since it was applied" } },
    });

    const { store } = renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(store.getState().toasts.items).toHaveLength(1);
    });

    const undoAction = store.getState().toasts.items[0].action;
    if (!undoAction) throw new Error("expected an Undo action on the toast");
    await act(async () => {
      undoAction.onClick();
    });

    await waitFor(() => {
      expect(
        store
          .getState()
          .toasts.items.some(
            (t) => t.message === "Cannot undo: the panel was changed since it was applied",
          ),
      ).toBe(true);
    });
  });

  // A currently-loaded panels slice, seeded via `preloadedState` — mirrors
  // what `App.tsx`'s own `fetchPanels` effect would have already populated
  // before the user ever navigated to `/patch-sets/review`.
  function preloadedPanelsState(loadedDashboardId: string | null, items: Panel[]) {
    return {
      items,
      loadedDashboardId,
      status: "succeeded" as const,
      error: null,
      pendingPanelUpdates: {},
      lastSavedAt: null,
      paginationState: {},
      interactionState: {},
      crossFilter: null,
      // HEL-548 D1/D5a — PanelsState grew these two fields; this literal is
      // checked against the real (uncast) reducer type, so both are required.
      staleDashboardId: null,
      panelCreationModalOpen: false,
      latestFetchRequestId: {},
    };
  }

  function renderPageWithStore(preloadedState: {
    panels: ReturnType<typeof preloadedPanelsState>;
  }) {
    const store = configureStore({
      reducer: {
        ...nameIndexReducers,
        patchSets: patchSetsReducer,
        panels: panelsReducer,
        dashboards: dashboardsReducer,
        toasts: toastsReducer,
      },
      preloadedState,
    });
    render(
      <Provider store={store}>
        <MemoryRouter
          initialEntries={[
            { pathname: "/patch-sets/review", state: { patchSet: explicitPatchSet } },
          ]}
        >
          <Routes>
            <Route path="/patch-sets/review" element={<PatchSetReviewPage />} />
            <Route path="/dashboards" element={<HomeProbe />} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    );
    return store;
  }

  // skeptic evaluation-1.md CR1 (Phase 3 UI review FAIL): Accept succeeding
  // must genuinely refresh the SPA's cached panel state for the touched
  // dashboard, not just navigate home while the old data stays cached.
  it("Accept refreshes the touched dashboard's cached panels, when it IS the currently displayed one", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponse);

    // "dash-1" (the edit's touched dashboard, per `sampleApplyResponse`) is
    // ALSO the currently-loaded one — the case the fix must still handle.
    const store = renderPageWithStore({
      panels: preloadedPanelsState("dash-1", [{ ...demoPanel, title: "Revenue (stale)" }]),
    });

    // `explicitPatchSet`'s router-state entry point never calls `fetchDashboards`/
    // `fetchPanels` up front (no demo synthesis) — any call to the panel-list
    // service below is therefore attributable ONLY to Accept's invalidation.
    expect(mockedFetchPanels).not.toHaveBeenCalled();

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(mockedFetchPanels).toHaveBeenCalledWith("dash-1");
    });
    // The panels slice genuinely re-fetched (not merely marked stale and left
    // hanging) — `loadedDashboardId` is set back once the re-fetch resolves.
    await waitFor(() => {
      expect(store.getState().panels.loadedDashboardId).toBe("dash-1");
      expect(store.getState().panels.items).toEqual([demoPanel]);
    });
  });

  // skeptic-final-1.md CR1 (final-gate REFUTE): the live-reproduced defect —
  // an unconditional refetch silently overwrote the panel grid with a
  // DIFFERENT, not-currently-displayed dashboard's panels. Here the user is
  // actively viewing "dash-OTHER" (its own real panel cached) while the
  // patch set touches "dash-1" — the currently-displayed dashboard's cache
  // MUST be left completely untouched.
  it("does NOT touch the currently-displayed dashboard's panels when the patch set touches a DIFFERENT dashboard", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponse);

    const otherDashboardPanel: Panel = {
      ...demoPanel,
      id: "panel-other",
      dashboardId: "dash-OTHER",
      title: "Isolation Pie",
    };
    const store = renderPageWithStore({
      panels: preloadedPanelsState("dash-OTHER", [otherDashboardPanel]),
    });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(screen.getByTestId("home-route")).toBeInTheDocument();
    });

    // The touched dashboard ("dash-1") is NOT the one on screen
    // ("dash-OTHER") — no refetch should ever have fired, and the displayed
    // dashboard's own panel must be exactly what it was before Accept.
    expect(mockedFetchPanels).not.toHaveBeenCalled();
    expect(store.getState().panels.loadedDashboardId).toBe("dash-OTHER");
    expect(store.getState().panels.items).toEqual([otherDashboardPanel]);
  });

  // HEL-413 evaluation-1.md CR2: the SAME live-reproduced stale-cache bug class as the Accept-side
  // regression above ("Accept refreshes the touched dashboard's cached panels"), now for Undo --
  // clicking the Undo toast action must refresh the SPA's cached panels too, not just show a
  // follow-up toast while the grid keeps showing the pre-undo (post-apply) data.
  it("Undo refreshes the touched dashboard's cached panels, when it IS the currently displayed one", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));
    mockedApplyPatchSet.mockResolvedValueOnce(sampleApplyResponseWithApplicationId);
    mockedUndoPatchSet.mockResolvedValueOnce({
      edits: [
        {
          index: 0,
          status: "restored",
          resultingState: { id: "panel-2", dashboardId: "dash-1", title: "Original title" },
        },
      ],
    });

    const store = renderPageWithStore({
      panels: preloadedPanelsState("dash-1", [{ ...demoPanel, title: "Renamed (stale)" }]),
    });

    await screen.findByRole("button", { name: /accept & apply/i });
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));

    await waitFor(() => {
      expect(store.getState().toasts.items).toHaveLength(1);
    });
    // Accept's own invalidation already fired once here -- clear the spy so the assertion below
    // is attributable ONLY to Undo's invalidation, not a leftover call from Accept.
    await waitFor(() => expect(mockedFetchPanels).toHaveBeenCalledWith("dash-1"));
    mockedFetchPanels.mockClear();

    const undoAction = store.getState().toasts.items[0].action;
    if (!undoAction) throw new Error("expected an Undo action on the toast");
    await act(async () => {
      undoAction.onClick();
    });

    await waitFor(() => {
      expect(mockedFetchPanels).toHaveBeenCalledWith("dash-1");
    });
  });

  // F-002 + HEL-1154: mirrors `PanelMutationRepository`'s backend baseTitle/copyTitleRegex
  // pattern — repeated demo-fixture triggers against the same panel must converge to exactly
  // one " (previewed)" marker, even from an already-compounded title.
  describe("baseTitle (F-002 idempotency)", () => {
    it("strips a single trailing '(previewed)' suffix", () => {
      expect(baseTitle("Revenue (previewed)")).toBe("Revenue");
    });

    it("strips the whole trailing run of markers (HEL-1154)", () => {
      expect(baseTitle("Revenue (previewed) (previewed)")).toBe("Revenue");
    });

    it.each([0, 1, 2, 3, 4, 5])(
      "re-appending one marker to a title with %i markers yields exactly one",
      (n) => {
        const built = `${baseTitle("Revenue" + " (previewed)".repeat(n))} (previewed)`;
        expect(built).toBe("Revenue (previewed)");
      },
    );

    it("leaves a marker in the middle of a title untouched", () => {
      expect(baseTitle("A (previewed) B")).toBe("A (previewed) B");
    });

    it("leaves an un-suffixed title unchanged", () => {
      expect(baseTitle("Revenue")).toBe("Revenue");
    });
  });

  it("Reject navigates to /dashboards without applying", async () => {
    mockedPreviewPatchSet.mockResolvedValueOnce(samplePreview("Renamed"));

    renderPage({ patchSet: explicitPatchSet });

    await screen.findByRole("button", { name: /reject/i });
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));

    await waitFor(() => {
      expect(screen.getByTestId("home-route")).toBeInTheDocument();
    });
    expect(mockedApplyPatchSet).not.toHaveBeenCalled();
  });
});

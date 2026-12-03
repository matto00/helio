import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  findStepRow,
  openStepSheet,
  stepRows,
  stepSheet,
  stubDialogMethods,
} from "./pipelineMobileTestKit";
import {
  runPipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  updatePipeline,
  updatePipelineStep,
  createPipelineStep,
  deletePipelineStep,
  analyzePipeline,
  getPipelineSchedule,
  getPipelineStepCatalog,
  updatePipelineStepEnabled,
  duplicatePipelineStep,
} from "../services/pipelineService";
import type { PipelineStep } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  renderDetailPageSettled,
} from "../test/PipelineDetailPageFixtures";

jest.mock("../services/pipelineService", () =>
  require("../test/PipelineDetailPageMockFactories").pipelineServiceMock(),
);

const runPipelineMock = jest.mocked(runPipeline);
const fetchRunHistoryMock = jest.mocked(fetchRunHistory);
const getPipelineByIdMock = jest.mocked(getPipelineById);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineMock = jest.mocked(updatePipeline);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const createPipelineStepMock = jest.mocked(createPipelineStep);
const deletePipelineStepMock = jest.mocked(deletePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);
const updatePipelineStepEnabledMock = jest.mocked(updatePipelineStepEnabled);
const duplicatePipelineStepMock = jest.mocked(duplicatePipelineStep);

// Default across the whole file: no schedule set (404), mirroring the common
// case — individual tests override with mockResolvedValueOnce/mockRejectedValueOnce.
getPipelineScheduleMock.mockRejectedValue(axiosError(404));
getPipelineStepCatalogMock.mockResolvedValue(stepCatalogFixture);

// The page tests assert the phone layout (HEL-1582: header, Steps / Preview / Runs tabs, step list and sheet, floating
// run pills) and layout-independent page logic reached through its DOM; jsdom has no `matchMedia`, so stub the phone
// shell. The desktop step spine has its own tests (`PipelineDetailPage.spine*.test.tsx`).
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    runPipelineMock.mockResolvedValue({
      rowCount: 0,
      rows: [],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    deletePipelineStepMock.mockResolvedValue(undefined);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    updatePipelineStepMock.mockResolvedValue({
      id: "step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
    createPipelineStepMock.mockResolvedValue({
      id: "step-uuid-new",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // HEL-412 — page-local `handleToggleStepEnabled`/`handleDuplicateStep`:
  // optimistic flip → PATCH → reconcile / revert-on-failure for the toggle
  // (mirrors handleReorderSteps' convention); non-optimistic POST → splice
  // for duplicate (design.md Decision 7). Tasks 3.4/4.1.
  describe("disable/enable + duplicate (HEL-412)", () => {
    const persistedRename: PipelineStep = {
      id: "x1",
      pipelineId: "pipe-1",
      position: 0,
      type: "rename",
      config: { renames: {} },
      createdAt: "",
      updatedAt: "",
      enabled: true,
    };
    const persistedFilter: PipelineStep = {
      id: "y1",
      pipelineId: "pipe-1",
      position: 1,
      type: "filter",
      config: { combinator: "AND", conditions: [] },
      createdAt: "",
      updatedAt: "",
      enabled: true,
    };

    beforeEach(() => {
      getPipelineStepsMock.mockResolvedValue([persistedRename, persistedFilter]);
    });

    it("toggling disable mutes the step at once as a draft change, sends no PATCH, and replaces its preview with the 'step is off' note", async () => {
      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      // The open step's editor and its preview table are in the sheet.
      const sheet = openStepSheet(/Rename column/i);
      expect(within(sheet).getByRole("region", { name: "Rows after step 1" })).toBeInTheDocument();
      expect(within(sheet).queryByText(/This step is off/)).not.toBeInTheDocument();

      fireEvent.click(within(sheet).getByRole("button", { name: "Disable step" }));

      expect(container.querySelector(".spine-row--disabled")).toBeInTheDocument();
      expect(updatePipelineStepEnabledMock).not.toHaveBeenCalled();
      expect(within(sheet).getByRole("button", { name: "Enable step" })).toBeInTheDocument();
      // The muted step's preview is hidden: the note replaces the table (the sibling's, not open, is unaffected).
      expect(within(sheet).getByText(/This step is off/)).toBeInTheDocument();
      expect(container.querySelectorAll(".spine-row--disabled")).toHaveLength(1);
      expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
        "Draft · unsaved changes",
      );
    });

    it("toggling a step back to its saved state leaves no draft", async () => {
      renderDetailPage();
      await findStepRow(/Rename column/i);
      const sheet = openStepSheet(/Rename column/i);

      fireEvent.click(within(sheet).getByRole("button", { name: "Disable step" }));
      fireEvent.click(within(sheet).getByRole("button", { name: "Enable step" }));

      expect(document.querySelector('[data-slot="draft-status"]')).toBeEmptyDOMElement();
      expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    });

    it("duplicate resyncs from the server with the clone directly after the original", async () => {
      const duplicatedRename = { ...persistedRename, id: "x1-clone" };
      duplicatePipelineStepMock.mockResolvedValueOnce(duplicatedRename);
      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      function stepLabels(): string[] {
        return Array.from(container.querySelectorAll(".spine-row__title")).map(
          (el) => el.textContent ?? "",
        );
      }
      expect(stepLabels()).toEqual(["Rename column", "Filter rows"]);

      // CR10 fix — `handleDuplicateStep` now resyncs the full step list from
      // the server after the create resolves (evaluation-3.md CR10), rather
      // than splicing just the one new element in locally; queue the
      // post-duplicate server truth for that follow-up `getPipelineSteps`
      // call, exactly mirroring CR9's fix for the other three create paths.
      getPipelineStepsMock.mockResolvedValueOnce([
        persistedRename,
        duplicatedRename,
        persistedFilter,
      ]);

      const sheet = openStepSheet(/Rename column/i);
      await act(async () => {
        fireEvent.click(within(sheet).getByRole("button", { name: "Duplicate step" }));
      });

      expect(duplicatePipelineStepMock).toHaveBeenCalledWith("x1");
      expect(stepLabels()).toEqual(["Rename column", "Rename column", "Filter rows"]);
      // The step the duplicate added opens in the sheet.
      expect(within(stepSheet()).getByLabelText("Step 2 Rename column")).toBeInTheDocument();
    });

    // HEL-1476: duplicate now returns the write path's 422; its server message must reach the user.
    it("a rejected duplicate (422) surfaces the server's message in an error toast", async () => {
      duplicatePipelineStepMock.mockRejectedValueOnce(
        axiosError(422, "cast: unsupported target type 'binary-ref' for field 'doc'"),
      );
      const store = makeStore();
      await renderDetailPageSettled("pipe-1", store);

      openStepSheet(/Rename column/i);
      fireEvent.click(screen.getByRole("button", { name: "Duplicate step" }));

      await waitFor(() => {
        const toasts = store.getState().toasts.items;
        expect(toasts).toHaveLength(1);
        expect(toasts[0].variant).toBe("error");
        expect(toasts[0].message).toContain("unsupported target type 'binary-ref'");
      });
    });

    it("HEL-706: two synchronous activations of Duplicate step on the same step fire the duplicate call exactly once", async () => {
      let resolveDuplicate!: (step: PipelineStep) => void;
      duplicatePipelineStepMock.mockReturnValueOnce(
        new Promise<PipelineStep>((resolve) => {
          resolveDuplicate = resolve;
        }),
      );
      renderDetailPage();
      await findStepRow(/Rename column/i);
      openStepSheet(/Rename column/i);

      // Fire both activations before any re-render commits -- a rendered
      // `isDuplicating`-disabled button would block the second click on its
      // own regardless of whether the ref-based guard exists, which
      // wouldn't prove the synchronous check is doing anything (the direct
      // hook test in useInFlightGuard.test.ts already covers that check).
      const duplicateButton = screen.getByRole("button", { name: "Duplicate step" });
      fireEvent.click(duplicateButton);
      fireEvent.click(duplicateButton);

      expect(duplicatePipelineStepMock).toHaveBeenCalledTimes(1);

      await act(async () => {
        resolveDuplicate({ ...persistedRename, id: "x1-clone" });
      });
    });

    it("HEL-706: the Duplicate step button re-enables after the request resolves, and a further click fires a new call", async () => {
      let resolveDuplicate!: (step: PipelineStep) => void;
      duplicatePipelineStepMock.mockReturnValueOnce(
        new Promise<PipelineStep>((resolve) => {
          resolveDuplicate = resolve;
        }),
      );
      renderDetailPage();
      await findStepRow(/Rename column/i);
      openStepSheet(/Rename column/i);

      const duplicateButton = screen.getByRole("button", { name: "Duplicate step" });
      fireEvent.click(duplicateButton);
      expect(duplicateButton).toBeDisabled();

      const duplicatedRename = { ...persistedRename, id: "x1-clone" };
      getPipelineStepsMock.mockResolvedValueOnce([
        persistedRename,
        duplicatedRename,
        persistedFilter,
      ]);
      duplicatePipelineStepMock.mockResolvedValueOnce({ ...persistedRename, id: "x1-clone-2" });

      await act(async () => {
        resolveDuplicate(duplicatedRename);
      });

      // The step the duplicate added now holds the sheet; reopen the ORIGINAL step: its button is enabled again.
      fireEvent.click(stepRows()[0]);
      const reEnabledButton = screen.getByRole("button", { name: "Duplicate step" });
      expect(within(stepSheet()).getByLabelText("Step 1 Rename column")).toBeInTheDocument();
      expect(reEnabledButton).toBeEnabled();

      await act(async () => {
        fireEvent.click(reEnabledButton);
      });

      expect(duplicatePipelineStepMock).toHaveBeenCalledTimes(2);
    });

    it("HEL-706: the Duplicate step button re-enables after the request rejects, and a further click fires a new call", async () => {
      duplicatePipelineStepMock.mockRejectedValueOnce(new Error("Server error"));
      renderDetailPage();
      await findStepRow(/Rename column/i);
      openStepSheet(/Rename column/i);

      const duplicateButton = screen.getByRole("button", { name: "Duplicate step" });
      await act(async () => {
        fireEvent.click(duplicateButton);
      });

      expect(duplicateButton).toBeEnabled();

      duplicatePipelineStepMock.mockResolvedValueOnce({ ...persistedRename, id: "x1-clone" });
      getPipelineStepsMock.mockResolvedValueOnce([
        persistedRename,
        { ...persistedRename, id: "x1-clone" },
        persistedFilter,
      ]);

      await act(async () => {
        fireEvent.click(duplicateButton);
      });

      expect(duplicatePipelineStepMock).toHaveBeenCalledTimes(2);
    });

    it("a failed duplicate leaves the step list unchanged and surfaces an error toast", async () => {
      duplicatePipelineStepMock.mockRejectedValueOnce(new Error("Server error"));
      const store = makeStore();
      const { container } = renderDetailPage("pipe-1", store);
      await findStepRow(/Rename column/i);
      openStepSheet(/Rename column/i);

      await act(async () => {
        fireEvent.click(screen.getByRole("button", { name: "Duplicate step" }));
      });

      const labels = Array.from(container.querySelectorAll(".spine-row__title")).map(
        (el) => el.textContent ?? "",
      );
      expect(labels).toEqual(["Rename column", "Filter rows"]);
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].variant).toBe("error");
      expect(toasts[0].message).toMatch(/failed to duplicate step/i);
    });

    it("toggling a step is a draft change: no PATCH and no analyze, however long it waits", async () => {
      renderDetailPage();
      await findStepRow(/Rename column/i);

      openStepSheet(/Rename column/i);

      // Let the mount-triggered fingerprint settle before taking the baseline.
      await act(async () => {
        await new Promise((resolve) => setTimeout(resolve, 350));
      });
      const callsBeforeToggle = analyzePipelineMock.mock.calls.length;

      fireEvent.click(screen.getByRole("button", { name: "Disable step" }));
      await act(async () => {
        await new Promise((resolve) => setTimeout(resolve, 700));
      });

      expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeToggle);
      expect(updatePipelineStepEnabledMock).not.toHaveBeenCalled();
    });
  });
});

import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  chooseStepAction,
  findStepRow,
  openStepSheet,
  stepRows,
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
  reorderPipelineSteps,
} from "../services/pipelineService";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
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
const reorderPipelineStepsMock = jest.mocked(reorderPipelineSteps);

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

  it("removing a persisted step is a draft change: the row goes, no DELETE is sent, Discard brings it back", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "abc-123-def",
        pipelineId: "pipe-1",
        position: 0,
        type: "rename",
        config: { renames: {} },
        createdAt: "",
        updatedAt: "",
      },
    ]);

    renderDetailPage();

    // The step renders from the fetched (already-persisted) data with its real id.
    await findStepRow(/Rename column/i);
    openStepSheet(/Rename column/i);
    fireEvent.click(screen.getByRole("button", { name: "Remove step" }));

    expect(screen.queryByText("Rename column")).not.toBeInTheDocument();
    expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
      "Draft · unsaved changes",
    );
    expect(deletePipelineStepMock).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    expect(await findStepRow(/Rename column/i)).toBeInTheDocument();
    expect(deletePipelineStepMock).not.toHaveBeenCalled();
  });

  // HEL-535 D5/5.12 pinned a rejected immediate DELETE (restore the step, one error toast, never a doubled "Failed to delete
  // step: Failed to delete step."). A delete is now a draft change with no request of its own; a server refusal arrives with
  // Save & run, and PipelineDetailPage.draftMode.test.tsx covers that notice.

  // HEL-407 (design.md Decision 7) — page-local `handleReorderSteps`: snapshot
  // → optimistic reorder → persisted-ids-only PUT → reconcile by id on
  // success → revert + toast on failure. Task 3.1.
  describe("reorder (HEL-407)", () => {
    const persistedRename: PipelineStep = {
      id: "x1",
      pipelineId: "pipe-1",
      position: 0,
      type: "rename",
      config: { renames: {} },
      createdAt: "",
      updatedAt: "",
    };
    const persistedFilter: PipelineStep = {
      id: "y1",
      pipelineId: "pipe-1",
      position: 1,
      type: "filter",
      config: { combinator: "AND", conditions: [] },
      createdAt: "",
      updatedAt: "",
    };

    function stepLabels(container: HTMLElement): string[] {
      return Array.from(container.querySelectorAll(".spine-row__title")).map(
        (el) => el.textContent ?? "",
      );
    }

    beforeEach(() => {
      getPipelineStepsMock.mockResolvedValue([persistedRename, persistedFilter]);
    });

    it("reorders optimistically, calls the service with persisted ids only, and reconciles temp steps stay in place", async () => {
      // A temp step whose POST never settles during this test — it must
      // never disappear from view across the reorder.
      createPipelineStepMock.mockReturnValueOnce(new Promise<never>(() => {}));

      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      fireEvent.click(screen.getByRole("button", { name: "+ Add transformation step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Limit rows/i }));
      expect(stepLabels(container)).toEqual(["Rename column", "Filter rows", "Limit rows"]);

      let resolveReorder!: (steps: PipelineStep[]) => void;
      reorderPipelineStepsMock.mockReturnValueOnce(
        new Promise<PipelineStep[]>((resolve) => {
          resolveReorder = resolve;
        }),
      );

      openStepSheet(/Filter rows/i);
      chooseStepAction(/^Move step up/);

      // Optimistic — order updates immediately, before the PUT resolves. The
      // temp "Limit rows" step (still POSTing) is excluded from the call but
      // stays visible in place, at the end.
      expect(stepLabels(container)).toEqual(["Filter rows", "Rename column", "Limit rows"]);
      expect(reorderPipelineStepsMock).toHaveBeenCalledWith("pipe-1", ["y1", "x1"]);

      await act(async () => {
        resolveReorder([
          { ...persistedFilter, position: 0 },
          { ...persistedRename, position: 1 },
        ]);
      });

      // Reconciled from the response — still correct, temp step never vanished.
      expect(stepLabels(container)).toEqual(["Filter rows", "Rename column", "Limit rows"]);
    });

    it("a failed reorder reverts to the previous order and surfaces an error toast", async () => {
      reorderPipelineStepsMock.mockRejectedValueOnce(new Error("Conflict"));
      const store = makeStore();
      const { container } = renderDetailPage("pipe-1", store);
      await findStepRow(/Rename column/i);

      expect(stepLabels(container)).toEqual(["Rename column", "Filter rows"]);

      openStepSheet(/Filter rows/i);

      chooseStepAction(/^Move step up/);
      await act(async () => {});

      // Reverted to the pre-reorder order.
      expect(stepLabels(container)).toEqual(["Rename column", "Filter rows"]);
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].variant).toBe("error");
      expect(toasts[0].message).toMatch(/failed to reorder steps/i);
    });

    // HEL-973 task 6.2 — the payload must be EXACTLY each root's own trunk lane, never a
    // filter over every root-level lane: a root with a tail has SEVERAL root-level lanes
    // (buildLaneGraph seeds one per root-level step), and the tail's id would 422 if included.
    it("on a two-root pipeline whose one root has a tail, the persisted payload is exactly the two roots' trunk ids and contains no tail id", async () => {
      const twoRootPipeline: PipelineSummary = {
        ...defaultPipeline,
        roots: [
          { id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" },
          { id: "root-2", dataSourceId: "src-2", dataSourceName: "Shipments" },
        ],
      };
      getPipelineByIdMock.mockResolvedValue(twoRootPipeline);
      getPipelineStepsMock.mockResolvedValue([
        // root-1's trunk: a1 (head) -> b1 -> c1. "Move step up" below moves c1 past b1,
        // never touching a1's head position, so the trunk's own root-carrying head is
        // undisturbed by this interaction.
        {
          id: "a1",
          pipelineId: "pipe-1",
          position: 0,
          rootId: "root-1",
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "b1",
          pipelineId: "pipe-1",
          position: 0,
          parentStepId: "a1",
          type: "filter",
          config: { combinator: "AND", conditions: [] },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "c1",
          pipelineId: "pipe-1",
          position: 0,
          parentStepId: "b1",
          type: "limit",
          config: { count: 5 },
          createdAt: "",
          updatedAt: "",
        },
        // A root-level TAIL off root-1 (its own lane, sibling of a1 at the root) -- must
        // never be sent: this is exactly what a `filter`-over-every-root-level-lane reading
        // (task 6.1's named wrong reading) would incorrectly include.
        {
          id: "tail1",
          pipelineId: "pipe-1",
          position: 1,
          rootId: "root-1",
          type: "cast",
          config: { casts: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "x1",
          pipelineId: "pipe-1",
          position: 0,
          rootId: "root-2",
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
      ]);
      reorderPipelineStepsMock.mockResolvedValue([]);

      const store = makeStore([], { currentPipeline: twoRootPipeline });
      renderDetailPage("pipe-1", store);
      await waitFor(() => expect(stepRows().length).toBeGreaterThan(0));

      openStepSheet(/Limit rows/i);
      chooseStepAction(/^Move step up/);

      expect(reorderPipelineStepsMock).toHaveBeenCalledTimes(1);
      const persistedIds = reorderPipelineStepsMock.mock.calls[0][1];
      expect(persistedIds).not.toContain("tail1");
      expect(new Set(persistedIds)).toEqual(new Set(["a1", "b1", "c1", "x1"]));
    });
  });
});

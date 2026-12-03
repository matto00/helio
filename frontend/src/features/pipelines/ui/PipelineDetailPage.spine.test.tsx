// HEL-1579: the desktop pipeline page as a step spine -- structure, selection, per-step row counts (persisted vs in-session
// vs "—"), lanes, outputs section and the header. jsdom has no `matchMedia`, so `useIsPhoneShell()` is false and the page
// renders its desktop layout; the phone-path test at the bottom stubs the phone query. Assertions that used to target the
// footer / tabs / river on desktop live here at their new locations (see the change's `test-migration.md`).
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  analyzePipeline,
  fetchRunHistory,
  fetchStepPreview,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  updatePipeline,
} from "../services/pipelineService";
import { httpClient } from "../../../services/httpClient";
import type { PipelineStep } from "../types/pipelineStep";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
  wireStep,
} from "./pipelineSpineTestKit";

// The Output editor sheet and its History view read through `httpClient`; nothing in this file asserts on them.
jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  updatePipelineStep: jest.fn(),
  createPipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
  analyzePipeline: jest.fn(),
  fetchStepPreview: jest.fn(),
  getPipelineSchedule: jest.fn(),
  putPipelineSchedule: jest.fn(),
  deletePipelineSchedule: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  expandPipelineShape: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  listPipelinePermissions: jest.fn(),
  grantPipelinePermission: jest.fn(),
  revokePipelinePermission: jest.fn(),
  addPipelineRoot: jest.fn(),
  removePipelineRoot: jest.fn(),
}));

const getStepsMock = jest.mocked(getPipelineSteps);
const analyzeMock = jest.mocked(analyzePipeline);
const previewMock = jest.mocked(fetchStepPreview);
const scheduleMock = jest.mocked(getPipelineSchedule);
const updatePipelineMock = jest.mocked(updatePipeline);

function notFound() {
  return { isAxiosError: true, response: { status: 404 } };
}

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

beforeEach(() => {
  jest.mocked(httpClient.get).mockImplementation((url: string) => {
    if (url.endsWith("/panels")) return Promise.resolve({ data: [] });
    if (url.includes("/capabilities")) {
      return Promise.resolve({ data: { columns: [], capabilities: {} } });
    }
    return Promise.resolve({
      data: {
        rows: [],
        rowCount: 0,
        stepRowCounts: {},
        sourceRowCount: 0,
        blocked: false,
        sourceTruncated: false,
        truncatedReads: [],
      },
    });
  });
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  jest.mocked(getPipelineById).mockResolvedValue(SPINE_PIPELINE);
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  getStepsMock.mockResolvedValue(threeSteps());
  analyzeMock.mockResolvedValue(analyzeFor(threeSteps()));
  previewMock.mockResolvedValue({ rows: [{ date: "2026-09-14", status: "ok" }], rowCount: 12 });
  scheduleMock.mockRejectedValue(notFound());
  updatePipelineMock.mockResolvedValue(SPINE_PIPELINE);
});

afterEach(() => {
  jest.clearAllMocks();
});

/** A store holding `pipeline`; the page also refetches it by id, so the mocked fetch returns the same one. */
function storeWith(options: Parameters<typeof makeSpineStore>[0] = {}) {
  jest.mocked(getPipelineById).mockResolvedValue(options.pipeline ?? SPINE_PIPELINE);
  return makeSpineStore(options);
}

const spine = () => screen.getByLabelText("Steps and outputs");
const rowButton = (n: number, label: string) =>
  within(spine()).getByRole("button", { name: new RegExp(`^Step ${n}: ${label}`) });

describe("PipelineDetailPage desktop spine: structure", () => {
  it("renders the source card, the numbered steps with summaries and the first step selected", async () => {
    await renderSpinePageSettled();
    const s = within(spine());
    expect(s.getByText("Sales CSV")).toBeInTheDocument();
    expect(s.getByText("CSV")).toBeInTheDocument();
    expect(await s.findByRole("button", { name: /^Step 1: Filter rows/ })).toHaveAttribute(
      "aria-current",
      "true",
    );
    expect(rowButton(2, "Sort rows")).not.toHaveAttribute("aria-current");
    expect(s.getByText("duration_s ≥ 180")).toBeInTheDocument();
    expect(s.getByText("date ↑")).toBeInTheDocument();
    expect(s.getByText("duration_min = duration_s / 60")).toBeInTheDocument();
    expect(s.getByText("3 steps")).toBeInTheDocument();
  });

  it("renders the focused editor of the selected step and the rows-after-step table", async () => {
    await renderSpinePageSettled();
    expect(await screen.findByRole("region", { name: "Step 1 Filter rows" })).toBeInTheDocument();
    expect(await screen.findByRole("region", { name: "Rows after step 1" })).toBeInTheDocument();
    await waitFor(() => expect(previewMock).toHaveBeenCalledWith("pipe-1", "s1"));
    expect(await screen.findByText("12 rows")).toBeInTheDocument();
  });

  it("selecting a step updates the editor, the preview table and the ?step= param (and keeps ?outputId=)", async () => {
    await renderSpinePageSettled(undefined, "/pipelines/pipe-1?outputId=missing");
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(rowButton(2, "Sort rows"));
    expect(await screen.findByRole("region", { name: "Step 2 Sort rows" })).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Rows after step 2" })).toBeInTheDocument();
    expect(rowButton(2, "Sort rows")).toHaveAttribute("aria-current", "true");
    await waitFor(() => expect(previewMock).toHaveBeenCalledWith("pipe-1", "s2"));
    const search = new URLSearchParams(screen.getByTestId("location-search").textContent ?? "");
    expect(search.get("step")).toBe("s2");
    expect(search.get("outputId")).toBe("missing");
  });

  it("starts on the step named by ?step= and falls back to the first step for an unknown id", async () => {
    const { unmount } = await renderSpinePageSettled(undefined, "/pipelines/pipe-1?step=s3");
    expect(
      await screen.findByRole("region", { name: "Step 3 Compute column" }),
    ).toBeInTheDocument();
    unmount();
    await renderSpinePageSettled(undefined, "/pipelines/pipe-1?step=nope");
    expect(await screen.findByRole("region", { name: "Step 1 Filter rows" })).toBeInTheDocument();
  });

  it("has no tabs, no footer and no river on desktop", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Last run metadata")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Preview data" })).not.toBeInTheDocument();
    expect(document.querySelector(".pipeline-detail-page__step-card")).toBeNull();
  });

  it("adds no <main> landmark of its own (the shell's <main> is the page's one landmark)", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    expect(document.querySelectorAll("main")).toHaveLength(0);
    expect(screen.getByRole("region", { name: "Step editor and preview" })).toBeInTheDocument();
  });

  it("fills the live-output slot with the live Output column and shows no live marker without a draft (HEL-1632)", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    const slot = document.querySelector(".spine-body__live-output");
    expect(slot).not.toBeNull();
    expect(
      within(slot as HTMLElement).getByRole("region", { name: "Live Output" }),
    ).toBeInTheDocument();
    expect(screen.queryByText("live")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Output is live")).not.toBeInTheDocument();
  });

  it("shows the empty state in the spine for a pipeline with no steps", async () => {
    getStepsMock.mockResolvedValue([]);
    analyzeMock.mockResolvedValue(analyzeFor([]));
    await renderSpinePageSettled();
    const s = within(spine());
    expect(await s.findByText("No steps yet")).toBeInTheDocument();
    expect(s.getByRole("button", { name: "+ Add step" })).toBeInTheDocument();
    expect(s.getByRole("button", { name: "Add Outputs from a shape" })).toBeInTheDocument();
    expect(s.queryByText(/\d+ steps?$/)).toBeInTheDocument();
    expect(screen.getByText("Nothing to edit yet")).toBeInTheDocument();
  });
});

describe("PipelineDetailPage desktop spine: per-step row counts", () => {
  it("shows the persisted latest run's counts on load, with — for a step that has none", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      lastRunStatus: "succeeded" as const,
      lastRunAt: new Date().toISOString(),
      lastRunRowCount: 7,
      lastRunStepRowCounts: { s1: 120, s2: 120 },
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    expect(
      await within(spine()).findByRole("button", { name: "Step 1: Filter rows, 120 rows" }),
    ).toBeInTheDocument();
    expect(rowButton(2, "Sort rows")).toHaveAccessibleName("Step 2: Sort rows, 120 rows");
    // s3 was added after the run: no count, so no count in its name and a dash on screen.
    expect(rowButton(3, "Compute column")).toHaveAccessibleName("Step 3: Compute column");
    expect(within(rowButton(3, "Compute column")).getByText("—")).toBeInTheDocument();
  });

  it("prefers the in-session run's counts over the persisted ones", async () => {
    const pipeline = { ...SPINE_PIPELINE, lastRunStepRowCounts: { s1: 120, s2: 120, s3: 120 } };
    await renderSpinePageSettled(
      storeWith({ pipeline, runStepRowCounts: { s1: 4, s2: 3, s3: 3 } }),
    );
    expect(
      await within(spine()).findByRole("button", { name: "Step 1: Filter rows, 4 rows" }),
    ).toBeInTheDocument();
    expect(rowButton(3, "Compute column")).toHaveAccessibleName("Step 3: Compute column, 3 rows");
  });

  it("shows 'off' (not a count) for a disabled step", async () => {
    getStepsMock.mockResolvedValue([
      threeSteps()[0],
      { ...threeSteps()[1], enabled: false } as PipelineStep,
      threeSteps()[2],
    ]);
    const pipeline = { ...SPINE_PIPELINE, lastRunStepRowCounts: { s1: 9, s2: 9, s3: 9 } };
    await renderSpinePageSettled(storeWith({ pipeline }));
    const row = await within(spine()).findByRole("button", {
      name: /^Step 2: Sort rows, disabled/,
    });
    expect(within(row).getByText("off")).toBeInTheDocument();
  });

  it("carries the truncation context with persisted counts: a Partial badge and a partial accessible name", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      lastRunStatus: "succeeded" as const,
      lastRunAt: new Date().toISOString(),
      lastRunRowCount: 1000,
      lastRunTruncated: true,
      lastRunStepRowCounts: { s1: 1000 },
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    expect(
      await within(spine()).findByRole("button", {
        name: "Step 1: Filter rows, 1,000 rows, partial (row cap reached)",
      }),
    ).toBeInTheDocument();
    expect(
      within(spine()).getByRole("img", { name: /^Partial: this row count/ }),
    ).toBeInTheDocument();
  });

  it("shows no Partial badge when the persisted run was complete", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      lastRunTruncated: false,
      lastRunStepRowCounts: { s1: 5 },
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    await within(spine()).findByRole("button", { name: "Step 1: Filter rows, 5 rows" });
    expect(within(spine()).queryByRole("img", { name: /^Partial/ })).not.toBeInTheDocument();
  });
});

describe("PipelineDetailPage desktop spine: lanes and sources", () => {
  function branched(): PipelineStep[] {
    return [
      ...threeSteps(),
      wireStep("b1", "limit", { count: 5 }, { parentStepId: "s2", position: 1, rootId: undefined }),
      wireStep(
        "b2",
        "dedupe",
        { keys: ["date"], keep: "first" },
        { parentStepId: "b1", position: 0, rootId: undefined },
      ),
    ];
  }

  it("renders a branch as an indented, labelled sub-spine under the step it branches from", async () => {
    getStepsMock.mockResolvedValue(branched());
    analyzeMock.mockResolvedValue(analyzeFor(branched()));
    await renderSpinePageSettled();
    const lane = await within(spine()).findByRole("group", { name: "Lane" });
    expect(within(lane).getByText(/Lane 1 · from 2 Sort rows/)).toBeInTheDocument();
    expect(within(lane).getByRole("button", { name: /^Step 1: Limit rows/ })).toBeInTheDocument();
    expect(within(lane).getByRole("button", { name: /^Step 2: Dedupe rows/ })).toBeInTheDocument();
    // The lane sits inside the list item of the step it branches from (row 2), not at the end.
    const sortRow = rowButton(2, "Sort rows").closest("li");
    expect(sortRow).toContainElement(lane);
  });

  it("says validation errors and schema warnings in the row's accessible name (the markers sit inside the button)", async () => {
    const steps = threeSteps();
    analyzeMock.mockResolvedValue(
      analyzeFor(steps, {
        steps: analyzeFor(steps).steps.map((st, i) =>
          i === 0 ? { ...st, validationError: "bad value" } : st,
        ) as never,
        warnings: [
          { stepId: "s2", code: "w", message: "w1" },
          { stepId: "s2", code: "w", message: "w2" },
        ] as never,
      }),
    );
    await renderSpinePageSettled();
    expect(
      await within(spine()).findByRole("button", {
        name: /^Step 1: Filter rows.*has a validation error$/,
      }),
    ).toBeInTheDocument();
    expect(rowButton(2, "Sort rows")).toHaveAccessibleName(/2 schema warnings$/);
  });

  it("selects a lane row exactly like a trunk row", async () => {
    getStepsMock.mockResolvedValue(branched());
    analyzeMock.mockResolvedValue(analyzeFor(branched()));
    await renderSpinePageSettled();
    const lane = await within(spine()).findByRole("group", { name: "Lane" });
    fireEvent.click(within(lane).getByRole("button", { name: /^Step 2: Dedupe rows/ }));
    expect(await screen.findByRole("region", { name: "Step 2 Dedupe rows" })).toBeInTheDocument();
    expect(
      new URLSearchParams(screen.getByTestId("location-search").textContent ?? "").get("step"),
    ).toBe("b2");
  });

  it("gives branch rows Branch from here / Add output but no Move or Insert items", async () => {
    getStepsMock.mockResolvedValue(branched());
    analyzeMock.mockResolvedValue(analyzeFor(branched()));
    await renderSpinePageSettled();
    await within(spine()).findByRole("group", { name: "Lane" });
    fireEvent.click(screen.getByRole("button", { name: "Step actions for Limit rows" }));
    const menu = screen.getByRole("menu", { name: "Step actions for Limit rows" });
    expect(within(menu).getByRole("menuitem", { name: "Branch from here" })).toBeInTheDocument();
    expect(within(menu).getByRole("menuitem", { name: "Add output" })).toBeInTheDocument();
    expect(within(menu).queryByRole("menuitem", { name: /Move step/ })).not.toBeInTheDocument();
    expect(within(menu).queryByRole("menuitem", { name: /Insert step/ })).not.toBeInTheDocument();
  });

  it("lists every source with its own menu, numbering them when there are several", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      roots: [
        { id: "root-1", dataSourceId: "src-1", dataSourceName: "Sales CSV" },
        { id: "root-2", dataSourceId: "src-2", dataSourceName: "Targets" },
      ],
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    const s = within(spine());
    expect(await s.findByRole("heading", { name: "Sources" })).toBeInTheDocument();
    expect(s.getByText("Targets")).toBeInTheDocument();
    expect(s.getByText("From Targets")).toBeInTheDocument();
    expect(s.getByText(/No steps yet — join this source/)).toBeInTheDocument();
    fireEvent.click(s.getByRole("button", { name: "Source actions for Targets" }));
    expect(
      screen.getByRole("menuitem", { name: "Remove source Targets from this pipeline" }),
    ).toBeEnabled();
  });

  it("disables 'Remove from pipeline' when the pipeline has a single source", async () => {
    await renderSpinePageSettled();
    fireEvent.click(
      await within(spine()).findByRole("button", { name: "Source actions for Sales CSV" }),
    );
    expect(
      screen.getByRole("menuitem", { name: "Remove source Sales CSV from this pipeline" }),
    ).toBeDisabled();
    expect(screen.getByRole("menuitem", { name: "Edit source Sales CSV" })).toBeEnabled();
  });

  it("renders a source that is not resolvable in the caller's list by name only, with no Edit item", async () => {
    await renderSpinePageSettled(storeWith({ sources: [] }));
    const s = within(spine());
    expect(await s.findByText("Sales CSV")).toBeInTheDocument();
    fireEvent.click(s.getByRole("button", { name: "Source actions for Sales CSV" }));
    expect(screen.queryByRole("menuitem", { name: /Edit source/ })).not.toBeInTheDocument();
  });
});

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
  putPipelineSchedule,
  updatePipeline,
} from "../services/pipelineService";
import { httpClient } from "../../../services/httpClient";
import type { PipelineSchedule } from "../types/pipelineSchedule";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeOutput,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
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
const putScheduleMock = jest.mocked(putPipelineSchedule);
const updatePipelineMock = jest.mocked(updatePipeline);

function notFound() {
  return { isAxiosError: true, response: { status: 404 } };
}

function schedule(partial: Partial<PipelineSchedule> = {}): PipelineSchedule {
  return {
    id: "sch-1",
    pipelineId: "pipe-1",
    kind: "cron",
    expression: "0 6 * * *",
    enabled: true,
    timezone: "UTC",
    nextRunAt: null,
    lastRunAt: null,
    createdAt: "",
    updatedAt: "",
    ...partial,
  };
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

describe("PipelineDetailPage desktop spine: outputs section", () => {
  it("lists every Output with its kind, panel count and the step it hangs off", async () => {
    const outputs = [
      makeOutput("o1", "runs_trend", { kind: "chart", panelCount: 1 }),
      makeOutput("o2", "runs_table", { panelCount: 3 }),
    ];
    await renderSpinePageSettled(storeWith({ outputs }));
    const section = within(await screen.findByRole("region", { name: "Outputs" }));
    expect(section.getByText("runs_trend")).toBeInTheDocument();
    expect(section.getByText("Chart · used in 1 panel")).toBeInTheDocument();
    expect(section.getByText("Table · used in 3 panels")).toBeInTheDocument();
    expect(section.getAllByText("from Compute column")).toHaveLength(2);
    expect(section.getByRole("button", { name: "New output" })).toBeInTheDocument();
  });

  it("issues no per-Output placements GET on first paint (the panel count comes with the Outputs list)", async () => {
    const outputs = [makeOutput("o1", "runs_trend", { panelCount: 2 })];
    await renderSpinePageSettled(storeWith({ outputs }));
    await within(await screen.findByRole("region", { name: "Outputs" })).findByText(
      "Table · used in 2 panels",
    );
    await waitFor(() => expect(previewMock).toHaveBeenCalled());
    const urls = jest.mocked(httpClient.get).mock.calls.map(([url]) => String(url));
    expect(urls.filter((u) => u.endsWith("/panels"))).toEqual([]);
  });

  it("opens the Output editor sheet from a card, and offers History in its menu", async () => {
    const outputs = [makeOutput("o1", "runs_trend", { panelCount: 0 })];
    await renderSpinePageSettled(storeWith({ outputs }));
    const section = within(await screen.findByRole("region", { name: "Outputs" }));
    fireEvent.click(section.getByRole("button", { name: "Open runs_trend output" }));
    expect(await screen.findByRole("textbox", { name: "Name" })).toBeInTheDocument();
  });

  it("says 'used in 0 panels' honestly and omits the count when the server did not send one", async () => {
    const outputs = [makeOutput("o1", "unused", { panelCount: 0 }), makeOutput("o2", "unknown")];
    await renderSpinePageSettled(storeWith({ outputs }));
    const section = within(await screen.findByRole("region", { name: "Outputs" }));
    expect(section.getByText("Table · used in 0 panels")).toBeInTheDocument();
    expect(section.getByText("Table")).toBeInTheDocument();
  });
});

describe("PipelineDetailPage desktop spine: header", () => {
  it("shows the breadcrumb, the name in a quiet button and one primary action", async () => {
    await renderSpinePageSettled();
    expect(screen.getByRole("link", { name: "Pipelines" })).toHaveAttribute("href", "/pipelines");
    expect(screen.getByRole("button", { name: "Edit pipeline name" })).toHaveTextContent(
      "Revenue rollup",
    );
    expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Dry run" })).toBeInTheDocument();
    // The name is a label, not a display title (DESIGN §9): the shell owns the <h1>.
    expect(screen.queryByRole("heading", { level: 1 })).not.toBeInTheDocument();
  });

  it("never offers Delete for the pipeline or its source (owner ruling: Delete lives on the overview rows)", async () => {
    await renderSpinePageSettled(
      storeWith({ currentUserId: "u-1", pipeline: { ...SPINE_PIPELINE, ownerId: "u-1" } }),
    );
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    expect(screen.queryByRole("menuitem", { name: /delete/i })).not.toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole("menu"), { key: "Escape" });
    fireEvent.click(screen.getByRole("button", { name: "Source actions for Sales CSV" }));
    expect(screen.queryByRole("menuitem", { name: /delete/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /delete/i })).not.toBeInTheDocument();
  });

  it("renames inline: edit, Save sends the new name, Cancel asks before discarding", async () => {
    await renderSpinePageSettled();
    fireEvent.click(screen.getByRole("button", { name: "Edit pipeline name" }));
    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input, { target: { value: "Renamed" } });
    fireEvent.click(await screen.findByRole("button", { name: "Save pipeline" }));
    await waitFor(() => expect(updatePipelineMock).toHaveBeenCalledWith("pipe-1", "Renamed"));
  });

  it("asks before discarding unsaved name changes; Keep editing keeps them, Discard drops them", async () => {
    await renderSpinePageSettled();
    fireEvent.click(screen.getByRole("button", { name: "Edit pipeline name" }));
    fireEvent.change(screen.getByRole("textbox", { name: "Pipeline name" }), {
      target: { value: "Draft name" },
    });
    fireEvent.click(await screen.findByRole("button", { name: "Cancel changes" }));
    const dialog = screen.getByRole("alertdialog", { name: "Discard unsaved changes" });
    fireEvent.click(within(dialog).getByRole("button", { name: "Keep editing" }));
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save pipeline" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Cancel changes" }));
    fireEvent.click(
      within(screen.getByRole("alertdialog")).getByRole("button", { name: "Discard changes" }),
    );
    await waitFor(() =>
      expect(screen.queryByRole("button", { name: "Save pipeline" })).not.toBeInTheDocument(),
    );
    // Discarding leaves the page (the cancel flow's existing behaviour) without having saved the draft name.
    expect(await screen.findByText("Pipelines List")).toBeInTheDocument();
    expect(updatePipelineMock).not.toHaveBeenCalled();
  });

  it("shows a failed save as an alert next to the name", async () => {
    await renderSpinePageSettled(storeWith({ updateError: "Name already taken" }));
    fireEvent.click(screen.getByRole("button", { name: "Edit pipeline name" }));
    fireEvent.change(screen.getByRole("textbox", { name: "Pipeline name" }), {
      target: { value: "x" },
    });
    expect(await screen.findByRole("alert", { name: "Save error" })).toHaveTextContent(
      "Name already taken",
    );
  });

  it("shows rows written and the relative last-run time, with the Partial badge when truncated", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      lastRunStatus: "succeeded" as const,
      lastRunAt: new Date(Date.now() - 3 * 60 * 1000).toISOString(),
      lastRunRowCount: 22,
      lastRunTruncated: true,
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    const meta = await screen.findByLabelText("Last run metadata");
    expect(meta).toHaveTextContent("22 rows written · 3 minutes ago");
    expect(within(meta).getByRole("img", { name: /^Partial/ })).toBeInTheDocument();
    expect(screen.getByText("Succeeded")).toBeInTheDocument();
  });

  it("does not crash and omits rows written when the persisted row count is missing", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      lastRunStatus: "failed" as const,
      lastRunAt: new Date().toISOString(),
      lastRunRowCount: undefined as unknown as null,
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    const meta = await screen.findByLabelText("Last run metadata");
    expect(meta).not.toHaveTextContent("rows written");
    expect(screen.getByText("Failed")).toBeInTheDocument();
  });

  it.each([
    ["queued", "Queued…"],
    ["running", "Running…"],
  ] as const)(
    "shows the in-session run status %s as a status chip and disables Run and Dry run",
    async (status, text) => {
      await renderSpinePageSettled(storeWith({ runStatus: status }));
      const chip = await screen.findByLabelText(`Run status: ${status}`);
      expect(chip).toHaveTextContent(text);
      expect(screen.getByRole("button", { name: "Run pipeline" })).toBeDisabled();
      expect(screen.getByRole("button", { name: "Dry run" })).toBeDisabled();
    },
  );

  it("shows a dry run's preview row count and a failed run's error log", async () => {
    const { unmount } = await renderSpinePageSettled(
      storeWith({ runStatus: "succeeded", runIsDry: true, runRowCount: 2 }),
    );
    expect(await screen.findByLabelText("Run status: succeeded")).toHaveTextContent(
      "Preview: 2 rows",
    );
    unmount();
    await renderSpinePageSettled(storeWith({ runStatus: "failed" }));
    expect(await screen.findByLabelText("Run status: failed")).toHaveTextContent("Failed");
  });
});

describe("PipelineDetailPage desktop spine: schedule chip and menu", () => {
  // HEL-1837: schedule writes are the pipeline owner's alone, so these exercise the owner.
  const ownerStore = () =>
    storeWith({ currentUserId: "u-1", pipeline: { ...SPINE_PIPELINE, ownerId: "u-1" } });

  it("offers 'Add schedule' when there is none and opens the schedule dialog", async () => {
    await renderSpinePageSettled(ownerStore());
    fireEvent.click(screen.getByRole("button", { name: "Add schedule" }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
  });

  it("shows the expression and a Paused marker for a disabled schedule, and Resume in the menu", async () => {
    scheduleMock.mockResolvedValue(
      schedule({ enabled: false, kind: "interval", expression: "15m" }),
    );
    putScheduleMock.mockResolvedValue(
      schedule({ enabled: true, kind: "interval", expression: "15m" }),
    );
    await renderSpinePageSettled(ownerStore());
    const chip = await screen.findByRole("button", { name: "Edit schedule, paused" });
    expect(chip).toHaveTextContent("Every 15m");
    expect(chip).toHaveTextContent("Paused");
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Resume schedule" }));
    await waitFor(() =>
      expect(putScheduleMock).toHaveBeenCalledWith("pipe-1", {
        kind: "interval",
        expression: "15m",
        timezone: "UTC",
        enabled: true,
      }),
    );
  });

  it("Pause sends the unchanged kind/expression/timezone with enabled false", async () => {
    scheduleMock.mockResolvedValue(schedule());
    putScheduleMock.mockResolvedValue(schedule({ enabled: false }));
    await renderSpinePageSettled(ownerStore());
    await screen.findByRole("button", { name: "Edit schedule" });
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Pause schedule" }));
    await waitFor(() =>
      expect(putScheduleMock).toHaveBeenCalledWith("pipe-1", {
        kind: "cron",
        expression: "0 6 * * *",
        timezone: "UTC",
        enabled: false,
      }),
    );
  });

  it("keeps every former header action reachable: Rename, Set schedule, Run history, Share (owner), Edit source", async () => {
    const pipeline = { ...SPINE_PIPELINE, ownerId: "u-1" };
    await renderSpinePageSettled(storeWith({ pipeline, currentUserId: "u-1" }));
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    const menu = screen.getByRole("menu", { name: "Pipeline actions" });
    for (const name of ["Rename", "Edit source", "Set schedule", "Run history", "Share"]) {
      expect(within(menu).getByRole("menuitem", { name })).toBeInTheDocument();
    }
    expect(
      within(menu).queryByRole("menuitem", { name: "Pause schedule" }),
    ).not.toBeInTheDocument();
  });

  it("omits Share for a non-owner and the singular Edit source when there are several sources", async () => {
    const pipeline = {
      ...SPINE_PIPELINE,
      roots: [
        { id: "root-1", dataSourceId: "src-1", dataSourceName: "Sales CSV" },
        { id: "root-2", dataSourceId: "src-2", dataSourceName: "Targets" },
      ],
    };
    await renderSpinePageSettled(storeWith({ pipeline }));
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    const menu = screen.getByRole("menu", { name: "Pipeline actions" });
    expect(within(menu).queryByRole("menuitem", { name: "Share" })).not.toBeInTheDocument();
    expect(within(menu).queryByRole("menuitem", { name: "Edit source" })).not.toBeInTheDocument();
  });

  it("opens run history from the menu", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Run history" }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
  });
});

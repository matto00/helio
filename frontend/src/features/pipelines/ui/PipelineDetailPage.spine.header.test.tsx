// HEL-1579: the desktop pipeline page as a step spine -- structure, selection, per-step row counts (persisted vs in-session
// vs "—"), lanes, outputs section and the header. jsdom has no `matchMedia`, so `useIsPhoneShell()` is false and the page
// renders its desktop layout; the phone-path test at the bottom stubs the phone query. Assertions that used to target the
// footer / tabs / river on desktop live here at their new locations (see the change's `test-migration.md`).
import { screen, within } from "@testing-library/react";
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
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  SPINE_PIPELINE,
  analyzeFor,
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

describe("PipelineDetailPage desktop spine: status strip", () => {
  it("shows the cost-verdict denial with 'Run to update' under the header", async () => {
    analyzeMock.mockResolvedValue(
      analyzeFor(threeSteps(), {
        costVerdict: {
          autoRunnable: false,
          stepCount: 3,
          reasons: [{ code: "ai-step", detail: "uses AI" }],
          canRun: true,
        },
      }),
    );
    await renderSpinePageSettled();
    const denial = (await screen.findByText(/wasn't updated automatically/)).closest(
      '[role="status"]',
    ) as HTMLElement;
    expect(within(denial).getByRole("button", { name: "Run to update" })).toBeInTheDocument();
  });

  it("shows the live truncation notice, else the persisted one", async () => {
    await renderSpinePageSettled(
      storeWith({
        runSourceTruncated: true,
        runTruncationNotice: "Only 1,000 of 5,000 rows read.",
      }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Only 1,000 of 5,000 rows read.");
  });
});

describe("PipelineDetailPage phone path (HEL-1582)", () => {
  let restore: () => void;
  beforeEach(() => {
    restore = installPhoneShell();
  });
  afterEach(() => restore());

  it("renders the phone layout at the phone breakpoint: header, Steps / Preview / Runs tabs, step list and floating run pills; no river, Outputs tab or footer, and not the spine", async () => {
    await renderSpinePageSettled();
    expect(screen.getByRole("tab", { name: "Steps" })).toHaveAttribute("aria-selected", "true");
    expect(screen.getByRole("tab", { name: "Preview" })).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Runs" })).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: /Outputs/ })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to pipelines" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Pipeline actions" })).toBeInTheDocument();
    expect(await screen.findByText("+ Add step")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Dry run" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Steps and outputs")).not.toBeInTheDocument();
    expect(document.querySelector(".pipeline-detail-page--spine")).toBeNull();
    expect(document.querySelector(".pipeline-detail-page--mobile")).not.toBeNull();
    // Retired: the river, its ribbon and footer, and the phone Outputs gallery.
    for (const retired of [
      ".pipeline-detail-page__river",
      ".pipeline-detail-page__footer",
      ".pipeline-detail-page__footer-region",
      ".pipeline-detail-header",
      ".outputs-gallery",
    ]) {
      expect(document.querySelector(retired)).toBeNull();
    }
  });
});

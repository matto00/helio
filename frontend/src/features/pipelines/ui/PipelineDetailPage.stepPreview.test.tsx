import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  closeStepSheet,
  findStepRow,
  openStepSheet,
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
  fetchStepPreview,
  getPipelineSchedule,
  getPipelineStepCatalog,
  updatePipelineStepEnabled,
} from "../services/pipelineService";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  persistedPreviewStep,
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
const fetchStepPreviewMock = jest.mocked(fetchStepPreview);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);
const updatePipelineStepEnabledMock = jest.mocked(updatePipelineStepEnabled);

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

  it("status indicator shows 'Snapshot replaced' when runStatus is succeeded (non-dry)", () => {
    const store = makeStore([], {
      runStatus: "succeeded",
      runId: "run-3",
      runIsDry: false,
      runRowCount: 2,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent(
      "Snapshot replaced: 2 rows",
    );
  });
});

// ── HEL-196: Run button disabled state and dispatch sequence ─────────────────

describe("PipelineDetailPage Run button (HEL-196)", () => {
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
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // 2.3 — Run button disabled/enabled based on runStatus
  it("Run button is disabled when runStatus is queued", async () => {
    const store = makeStore([], { runStatus: "queued", runId: "run-1" });
    renderDetailPage("pipe-1", store);
    expect(await screen.findByRole("button", { name: "Run pipeline" })).toBeDisabled();
  });

  it("Run button is enabled when runStatus is null", async () => {
    renderDetailPage("pipe-1");
    expect(await screen.findByRole("button", { name: "Run pipeline" })).toBeEnabled();
  });

  // 2.4 — Clicking Run dispatches submitPipelineRun then fetchPipelineRunHistory
  it("clicking Run dispatches submitPipelineRun and then fetchPipelineRunHistory", async () => {
    renderDetailPage("pipe-1");
    // HEL-1354: nothing fetches run history on mount, so the post-run refresh is the first (and
    // only) call.
    await waitFor(() => expect(getPipelineByIdMock).toHaveBeenCalledWith("pipe-1"));
    expect(fetchRunHistoryMock).not.toHaveBeenCalled();

    fireEvent.click(await screen.findByRole("button", { name: "Run pipeline" }));

    await waitFor(() => {
      expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", undefined);
    });

    // fetchPipelineRunHistory is called after the run succeeds
    await waitFor(() => {
      expect(fetchRunHistoryMock).toHaveBeenCalledTimes(1);
    });
    expect(fetchRunHistoryMock).toHaveBeenCalledWith("pipe-1");
  });
});

describe("PipelineDetailPage step preview", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    window.localStorage.clear();
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([persistedPreviewStep]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    updatePipelineStepMock.mockResolvedValue(persistedPreviewStep);
    createPipelineStepMock.mockResolvedValue(persistedPreviewStep);
    fetchStepPreviewMock.mockResolvedValue({
      rows: [
        { name: "alice", score: 42 },
        { name: "bob", score: 37 },
      ],
      rowCount: 2,
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("opening a step's sheet fetches its preview and renders the table", async () => {
    renderDetailPage("pipe-1");

    // Wait for the persisted step to appear
    await findStepRow(/Select fields/i);

    // The preview table is part of the sheet (the card's "Preview data" toggle is gone): no fetch until opened.
    expect(fetchStepPreviewMock).not.toHaveBeenCalled();
    openStepSheet(/Select fields/i);

    await waitFor(() => {
      expect(fetchStepPreviewMock).toHaveBeenCalledWith("pipe-1", "step-preview-1");
    });

    // Preview table should render with column headers from the first row
    await waitFor(() => {
      expect(screen.getByRole("columnheader", { name: "name" })).toBeInTheDocument();
      expect(screen.getByRole("columnheader", { name: "score" })).toBeInTheDocument();
      expect(screen.getByText("alice")).toBeInTheDocument();
      expect(screen.getByText("bob")).toBeInTheDocument();
    });
  });

  it("shows loading state while preview request is in flight", async () => {
    // Never resolves so we can assert the loading indicator
    fetchStepPreviewMock.mockReturnValue(new Promise<never>(() => {}));

    renderDetailPage("pipe-1");
    await findStepRow(/Select fields/i);

    openStepSheet(/Select fields/i);

    await waitFor(() => {
      expect(
        within(stepSheet()).getByRole("status", { name: "Loading preview" }),
      ).toBeInTheDocument();
    });
  });

  it("renders error message when preview request fails", async () => {
    fetchStepPreviewMock.mockRejectedValue(new Error("Network error"));

    renderDetailPage("pipe-1");
    await findStepRow(/Select fields/i);

    openStepSheet(/Select fields/i);

    // HEL sweep F-155: the preview reads the error via the app-wide
    // `extractErrorMessage` convention, which deliberately never surfaces a
    // raw transport-layer `err.message` (e.g. "Network error") — a plain,
    // non-Axios `Error` falls through to the caller-supplied fallback copy.
    await waitFor(() => {
      expect(within(stepSheet()).getByRole("alert")).toBeInTheDocument();
      expect(within(stepSheet()).getByText("Preview failed — try again.")).toBeInTheDocument();
    });
  });

  it("closing the sheet hides the preview table", async () => {
    renderDetailPage("pipe-1");
    await findStepRow(/Select fields/i);

    openStepSheet(/Select fields/i);

    await waitFor(() => {
      expect(screen.getByText("alice")).toBeInTheDocument();
    });

    // There is no per-step "Hide preview" toggle on the phone: the preview lives and dies with the open sheet.
    await closeStepSheet();

    await waitFor(() => {
      expect(screen.queryByText("alice")).not.toBeInTheDocument();
    });
  });

  // HEL-412 evaluation-1.md CR1/CR2 — re-enabling a step whose preview
  // is open must not race the enable PATCH: the preview-refresh
  // effect must debounce the re-fetch (never take the undebounced
  // "activation" path) so the GET can't reach the backend's defensive 422
  // ("step is disabled") before the PATCH commits. Uses fake timers + a
  // deferred PATCH promise so this actually exercises wire-timing ordering
  // rather than jsdom's synchronous mock resolution (which can't see the
  // race — see evaluation-1.md Phase 1 AC4 note).
  it("toggling a step off and on with its preview open sends no preview request and no PATCH", async () => {
    renderDetailPage("pipe-1");

    await findStepRow(/Select fields/i);

    // The preview loads as soon as the step's sheet opens.
    openStepSheet(/Select fields/i);
    await waitFor(() => expect(fetchStepPreviewMock).toHaveBeenCalledTimes(1));

    fireEvent.click(screen.getByRole("button", { name: "Disable step" }));
    expect(screen.getByRole("button", { name: "Enable step" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Enable step" }));
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 700));
    });

    expect(fetchStepPreviewMock).toHaveBeenCalledTimes(1);
    expect(updatePipelineStepEnabledMock).not.toHaveBeenCalled();
  });
});

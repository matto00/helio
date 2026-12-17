// HEL-1345 D5/D11 — step-create placement in the editor. A create applies the server-reported
// delta (`reparentedStepIds`) to local state instead of resyncing wholesale, so local-only drafts,
// open cards and render keys survive; a gap insert anchors on a persisted step id (`parentStepId`),
// never on an index. Every create here is held on a deferred promise so response ORDER is explicit.
import {
  act,
  configure,
  fireEvent,
  getConfig,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { Provider } from "react-redux";
import { configureStore } from "@reduxjs/toolkit";
import { ThemeProvider } from "../../../theme/ThemeProvider";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { sourceSamplesReducer } from "../../sources/state/sourceSamplesSlice";
import { authReducer } from "../../auth/state/authSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { layoutHistoryReducer } from "../../layout/state/layoutHistorySlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { pipelinesReducer } from "../state/pipelinesSlice";
import { outputsReducer } from "../state/outputsSlice";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { PipelineDetailPage } from "./PipelineDetailPage";
import {
  analyzePipeline,
  createPipelineStep,
  duplicatePipelineStep,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  updatePipelineStep,
} from "../services/pipelineService";
import { defaultConfigFor } from "../state/stepNarrowing";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import type { PipelineAnalyzeResponse, PipelineStep, PipelineSummary } from "../types/pipelineStep";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { findStepRow, openStepSheet, stepSheet, stubDialogMethods } from "./pipelineMobileTestKit";
import {
  createdResp,
  labelsInOrder,
  ensureSheetClosed,
  appendBottom,
  chooseSelectOption,
} from "../test/PipelineDetailPageCreatePlacementHelpers";
import type { Deferred } from "../test/PipelineDetailPageCreatePlacementHelpers";

jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSourceSample: jest.fn().mockResolvedValue({
    rows: [],
    capturedAt: "2026-10-16T12:00:00Z",
    sourceRowCount: 0,
    truncated: false,
    live: false,
  }),
}));

jest.mock("../services/pipelineService", () => ({
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  updatePipelineStep: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  createPipelineStep: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
  analyzePipeline: jest.fn(),
  fetchStepPreview: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  listPipelinePermissions: jest.fn(),
}));

// HEL-1353: the page mounts `fetchOutputs` (outputsSlice -> outputService.listOutputs ->
// `GET /api/pipelines/:id/outputs`), which this file never mocked, so every test opened a real
// jsdom XMLHttpRequest socket (ECONNREFUSED, logged as `AggregateError`). Stub only that call.
jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  listOutputs: async () => [],
}));

const createPipelineStepMock = jest.mocked(createPipelineStep);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const duplicatePipelineStepMock = jest.mocked(duplicatePipelineStep);

const catalog: PipelineStepCatalog = {
  groups: [
    { id: "filter-shape", label: "Filter & shape" },
    { id: "ai", label: "AI" },
  ],
  steps: [
    ["rename", "Rename column", "filter-shape"],
    ["filter", "Filter rows", "filter-shape"],
    ["cast", "Cast type", "filter-shape"],
    ["limit", "Limit rows", "filter-shape"],
    ["sort", "Sort rows", "filter-shape"],
    ["generatetext", "Generate text", "ai"],
  ].map(([kind, label, group]) => ({
    kind,
    label,
    description: label,
    group,
    authorable: true,
  })) as PipelineStepCatalog["steps"],
};

const pipeline: PipelineSummary = {
  id: "pipe-1",
  name: "Test Pipeline",
  roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
};

const notesSchema = [{ name: "notes", type: "string" }];

/** A persisted step with real tree fields. A root-level step carries `rootId`; others a parent. */
function ps(
  id: string,
  type: "rename" | "filter" | "limit" | "cast" | "sort" | "generatetext",
  opts: { parent?: string; position?: number; rootId?: string } = {},
): PipelineStep {
  const config =
    type === "generatetext"
      ? { inputField: "notes", instruction: "Summarize", outputField: "summary" }
      : defaultConfigFor(type);
  return {
    id,
    pipelineId: "pipe-1",
    position: opts.position ?? 0,
    type,
    config,
    parentStepId: opts.parent ?? null,
    rootId: opts.parent ? null : (opts.rootId ?? "root-1"),
    createdAt: "",
    updatedAt: "",
    enabled: true,
  } as unknown as PipelineStep;
}

function makeStore() {
  return configureStore({
    reducer: {
      auth: authReducer,
      dashboards: dashboardsReducer,
      layoutHistory: layoutHistoryReducer,
      panels: panelsReducer,
      sources: sourcesReducer,
      sourceSamples: sourceSamplesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
      toasts: toastsReducer,
    } as never,
    preloadedState: {
      sources: { items: [], status: "succeeded" as const, error: null },
      pipelines: {
        items: [],
        status: "idle" as const,
        error: null,
        createStatus: "idle" as const,
        createError: null,
        runId: null,
        runStatus: null,
        runError: null,
        runIsDry: null,
        runHistory: {},
        currentPipeline: pipeline,
        currentPipelineStatus: "succeeded" as const,
        currentPipelineError: null,
        steps: {},
        stepsStatus: {},
        stepsError: {},
        updateStatus: "idle" as const,
        updateError: null,
        runResult: null,
        runSourceTruncated: false,
        runSourceAvailableRowCount: null,
        runTruncationNotice: null,
        analyzeResult: {},
        analyzeStatus: {},
        analyzeError: {},
        schedule: {},
        scheduleStatus: {},
        scheduleError: {},
        scheduleSaveStatus: "idle" as const,
        scheduleSaveError: null,
        definitionChangedOutside: { pipelineId: null, seq: 0 },
      },
    } as never,
  });
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={["/pipelines/pipe-1"]}>
      <ThemeProvider>
        <Provider store={makeStore()}>
          <OverlayProvider>
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
}

/** Queue the NEXT createPipelineStep call on a held promise. */
function deferredCreate(): Deferred {
  let resolve: (s: PipelineStep) => void = () => {};
  let reject: (e: Error) => void = () => {};
  createPipelineStepMock.mockReturnValueOnce(
    new Promise<PipelineStep>((res, rej) => {
      resolve = res;
      reject = rej;
    }),
  );
  return {
    resolve: (s) => act(async () => resolve(s)),
    reject: (e) => act(async () => reject(e)),
  };
}

/** Opens the first Generate-text draft's sheet and completes its config so its create fires. */
async function completeFirstDraft(expectedCalls: number) {
  await ensureSheetClosed();
  fireEvent.click(
    (await screen.findAllByRole("button", { name: /Generate text.*draft, not yet saved/i }))[0],
  );
  chooseSelectOption(/input field to generate from/i, "notes");
  const sheet = stepSheet();
  fireEvent.change(within(sheet).getByRole("textbox", { name: /instruction for the model/i }), {
    target: { value: "Summarize" },
  });
  fireEvent.change(within(sheet).getByRole("textbox", { name: /destination field/i }), {
    target: { value: "summary" },
  });
  await waitFor(() => expect(createPipelineStepMock).toHaveBeenCalledTimes(expectedCalls));
}

/** No Generate-text row is still a local draft. */
const noDraftRows = () => expect(screen.queryAllByText(/draft.*not yet saved/i)).toHaveLength(0);

const A = () => ps("A", "rename");
const B = () => ps("B", "filter", { parent: "A" });
const C = () => ps("C", "limit", { parent: "B" });

// Every case renders the full PipelineDetailPage (real store, router, theme, overlay) and does
// 8-15 sequential findBy/waitFor round trips, so it is CPU-bound, not waiting. HEL-1353 probe
// (`openspec/changes/archive/2026-10-07-createplacement-test-load-timeout/probe-evidence.md`):
// ~0.3-1.3s per case unloaded; with the CPU shared ~7 ways (3 burners + 3 workers + the jest
// parent) a case runs up to ~19s, every phase scaling with contention (no fixed floor, no
// unresolved promise), so jest's 5s default fails at random under load. 40s is >= 2x the worst
// loaded observation. Every case in THIS file exceeds half the 5s default loaded (min 2.8s), so it
// is applied file-wide here via `jest.setTimeout` (scoped to this test file only, never
// `jest.config.cjs`) rather than as a third argument on each case, which Prettier would otherwise
// re-indent into a ~550-line diff.
const LOADED_CASE_TIMEOUT_MS = 40000;
jest.setTimeout(LOADED_CASE_TIMEOUT_MS);
// The same work also outlasts testing-library's 1000 ms `findBy*`/`waitFor` default ("Unable to
// find role=option ..." once the 5s case timeout is lifted; a single phase reached ~2.7s loaded in
// the probe). Applied only to this file (restored in afterAll), below the case timeout so a real
// hang still reports the unmet assertion rather than a bare jest timeout.
const LOADED_ASYNC_UTIL_TIMEOUT_MS = 20000;

// The page logic under test is layout-independent; this file runs it through the phone layout (HEL-1582): a row's
// "Step actions" menu in its sheet is where insert / branch live, and a created step opens in that sheet. jsdom has
// no `matchMedia`, so stub the phone shell.
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage - step-create placement and the response delta (HEL-1345)", () => {
  const originalAsyncUtilTimeout = getConfig().asyncUtilTimeout;
  beforeAll(() => {
    configure({ asyncUtilTimeout: LOADED_ASYNC_UTIL_TIMEOUT_MS });
    stubDialogMethods();
  });

  afterAll(() => {
    configure({ asyncUtilTimeout: originalAsyncUtilTimeout });
  });

  beforeEach(() => {
    jest.mocked(fetchRunHistory).mockResolvedValue([]);
    jest.mocked(getPipelineById).mockResolvedValue(pipeline);
    jest.mocked(getPipelineSchedule).mockRejectedValue({
      isAxiosError: true,
      response: { status: 404, data: undefined },
    });
    jest.mocked(getPipelineStepCatalog).mockResolvedValue(catalog);
    analyzePipelineMock.mockResolvedValue({
      id: "pipe-1",
      name: "Test Pipeline",
      sourceSchemas: [{ rootId: "root-1", sourceSchema: notesSchema }],
      steps: [],
      costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
      callerRole: "owner",
      warnings: [],
    } as PipelineAnalyzeResponse);
    getPipelineStepsMock.mockResolvedValue([A(), B(), C()]);
    updatePipelineStepMock.mockResolvedValue(ps("N", "generatetext"));
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // (i) HEL-1340 handoff: "a trunk-append AI draft vanishes until reload". Probe-confirmed root
  // cause (probe-evidence.md): the backend head-spliced every rootId create, so the appended step
  // came back as a SECOND root-level step of the root and the river rendered neither it nor a lane
  // for it, until a reload re-read the tree. With the backend placement fixed the response is a
  // trunk continuation; this guards the editor side of that contract.
  it("a trunk-append AI draft stays on screen after its create and after a later full sync", async () => {
    const create = deferredCreate();
    renderPage();
    await findStepRow(/Limit rows/i);
    await appendBottom(/Generate text/i);
    await completeFirstDraft(1);
    // The append is a root-level request: rootId, no position, no parent.
    expect(createPipelineStepMock).toHaveBeenLastCalledWith(
      "pipe-1",
      "generatetext",
      expect.anything(),
      undefined,
      undefined,
      undefined,
      "root-1",
    );

    await create.resolve(createdResp(ps("N", "generatetext", { parent: "C" }), []));
    await waitFor(noDraftRows);
    expect(labelsInOrder()).toEqual([
      "Rename column",
      "Filter rows",
      "Limit rows",
      "Generate text",
    ]);

    // A later full sync (a duplicate elsewhere) keeps it, in the same place.
    duplicatePipelineStepMock.mockResolvedValue(ps("A2", "rename", { parent: "A", position: 1 }));
    getPipelineStepsMock.mockResolvedValue([
      A(),
      ps("A2", "rename", { parent: "A", position: 1 }),
      B(),
      C(),
      ps("N", "generatetext", { parent: "C" }),
    ]);
    await ensureSheetClosed();
    openStepSheet(/Rename column/i);
    fireEvent.click(within(stepSheet()).getByRole("button", { name: "Duplicate step" }));
    await waitFor(() => expect(getPipelineStepsMock).toHaveBeenCalledTimes(2));
    await act(async () => {});
    expect(screen.getAllByRole("button", { name: /Step \d+: Generate text/i })).toHaveLength(1);
  });
});

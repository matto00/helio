// HEL-1483 -- an in-app switch between pipelines (`/pipelines/A` -> `/pipelines/B`, no reload) must
// leave the editor showing exactly B's persisted steps. The router reuses the same component
// instance for a `:id` change, so every per-pipeline piece of page state has to be reset by the
// exported `PipelineDetailPage` itself (it renders exactly what AppRoutes renders for the route).
import { useEffect } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";
import { Provider } from "react-redux";
import { ThemeProvider } from "../../../theme/ThemeProvider";
import { fetchPipelineById } from "../state/pipelinesSlice";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { PipelineDetailPage } from "./PipelineDetailPage";
import {
  analyzePipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  updatePipelineStep,
} from "../services/pipelineService";
import { httpClient } from "../../../services/httpClient";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { stubDialogMethods } from "./pipelineMobileTestKit";
import { makeStore, stepButtons } from "../test/PipelineDetailPageSwitchHelpers";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  analyzePipeline: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  listPipelinePermissions: jest.fn(),
  runPipeline: jest.fn(),
  addPipelineRoot: jest.fn(),
  removePipelineRoot: jest.fn(),
  updatePipelineStep: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  createPipelineStep: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
}));
jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  listOutputs: jest.fn().mockResolvedValue([]),
}));

// Capture the page's real handleAddRoot / handleRemoveRoot (handed to the step actions and the spine by the phone
// layout, as by the desktop one) while still rendering the real thing, so a test can start a root add/remove on A and
// let it outlive A's page.
const mockHeader: {
  props: { onAddRoot: (sourceId: string) => void; onRemoveRoot: (rootId: string) => void } | null;
} = { props: null };
jest.mock("./spine/useSpineStepActions", () => {
  const actual = jest.requireActual("./spine/useSpineStepActions");
  return {
    useSpineStepActions: (args: { onAddRoot: (sourceId: string) => void }) => {
      mockHeader.props = {
        onRemoveRoot: () => {},
        ...mockHeader.props,
        onAddRoot: args.onAddRoot,
      };
      return actual.useSpineStepActions(args);
    },
  };
});
jest.mock("./spine/PipelineSpine", () => {
  const actual = jest.requireActual("./spine/PipelineSpine");
  return {
    PipelineSpine: (props: { onRemoveRoot: (rootId: string) => void }) => {
      mockHeader.props = {
        onAddRoot: () => {},
        ...mockHeader.props,
        onRemoveRoot: props.onRemoveRoot,
      };
      return actual.PipelineSpine(props);
    },
  };
});

function pipelineOf(id: string): PipelineSummary {
  return {
    id,
    name: `Pipeline ${id}`,
    roots: [{ id: `root-${id}`, dataSourceId: "src-1", dataSourceName: "Test Source" }],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
  };
}

function limitStep(pid: string, stepId: string, count: number, parent?: string): PipelineStep {
  return {
    id: stepId,
    pipelineId: pid,
    position: 0,
    type: "limit",
    config: { count },
    createdAt: "",
    updatedAt: "",
    ...(parent ? { parentStepId: parent } : { rootId: `root-${pid}` }),
  } as PipelineStep;
}

// A: three steps. B: one step.
const A_STEPS = [
  limitStep("A", "a1", 11),
  limitStep("A", "a2", 12, "a1"),
  limitStep("A", "a3", 13, "a2"),
];
const B_STEPS = [limitStep("B", "b1", 21)];

function analyzeOf(id: string, steps: PipelineStep[]) {
  return {
    id,
    name: `Pipeline ${id}`,
    sourceSchemas: [{ rootId: `root-${id}`, sourceSchema: [] }],
    steps: steps.map((s) => ({ stepId: s.id, inputSchema: [], outputSchema: [] })),
    costVerdict: { autoRunnable: true, stepCount: steps.length, reasons: [], canRun: true },
    callerRole: "owner",
    warnings: [],
  };
}

let navigateTo: (path: string) => void = () => {};
function Nav() {
  const navigate = useNavigate();
  useEffect(() => {
    navigateTo = (path) => navigate(path);
  }, [navigate]);
  return null;
}

function renderAt(path: string) {
  const store = makeStore();
  render(
    <MemoryRouter initialEntries={[path]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <Nav />
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
              <Route path="/other" element={<div>Elsewhere</div>} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
  return store;
}

let aSteps: PipelineStep[];
beforeEach(() => {
  aSteps = A_STEPS;
  stubDialogMethods();
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  jest.mocked(getPipelineById).mockImplementation((id: string) => Promise.resolve(pipelineOf(id)));
  jest
    .mocked(getPipelineSteps)
    .mockImplementation((id: string) => Promise.resolve(id === "A" ? aSteps : B_STEPS));
  jest
    .mocked(analyzePipeline)
    .mockImplementation((id: string) =>
      Promise.resolve(analyzeOf(id, id === "A" ? aSteps : B_STEPS) as never),
    );
  jest.mocked(getPipelineSchedule).mockRejectedValue({
    isAxiosError: true,
    response: { status: 404, data: undefined },
  });
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  jest.mocked(updatePipelineStep).mockResolvedValue(undefined as never);
  jest.mocked(httpClient.get).mockResolvedValue({ data: { rows: [], rowCount: 0 } });
});
afterEach(() => {
  jest.clearAllMocks();
});

// The page logic under test is layout-independent; this file runs it through the phone layout (HEL-1582). jsdom has
// no `matchMedia`, so stub the phone shell.
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage -- in-app pipeline switch (HEL-1483)", () => {
  // Pins the per-mount `ownPipeline` keep on its own (no root continuation involved): a foreign
  // fetchPipelineById(A) landing on the store while B is loaded and mid-edit must not swap B's editor
  // for the page skeleton, show A, or drop B's unsaved edit.
  it("keeps B's editor and pending edit when a foreign fetchPipelineById(A) resolves on the store", async () => {
    const store = renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    fireEvent.click(stepButtons()[0]);
    fireEvent.change(await screen.findByRole("spinbutton", { name: /row limit/i }), {
      target: { value: "66" },
    });
    // Hold B's convergence refetch so the singleton stays on A for the assertions below.
    jest
      .mocked(getPipelineById)
      .mockImplementation((id: string) =>
        id === "B" ? new Promise<PipelineSummary>(() => {}) : Promise.resolve(pipelineOf(id)),
      );
    // With B's draft open: another request for A lands on the shared store.
    await act(async () => {
      await store.dispatch(fetchPipelineById("A") as never);
    });
    expect(store.getState().pipelines.currentPipeline?.id).toBe("A");
    expect(screen.queryByLabelText("Loading pipeline")).toBeNull();
    expect(screen.queryByText("Pipeline A")).toBeNull();
    expect(screen.getByText("Pipeline B")).toBeInTheDocument();
    expect(screen.queryByLabelText("Loading pipeline")).toBeNull();
    expect(screen.getByRole("spinbutton", { name: /row limit/i })).toHaveValue(66);
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(updatePipelineStep).not.toHaveBeenCalled();
  });
});

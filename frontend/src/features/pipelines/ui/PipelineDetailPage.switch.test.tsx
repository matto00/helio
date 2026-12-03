// HEL-1483 -- an in-app switch between pipelines (`/pipelines/A` -> `/pipelines/B`, no reload) must
// leave the editor showing exactly B's persisted steps. The router reuses the same component
// instance for a `:id` change, so every per-pipeline piece of page state has to be reset by the
// exported `PipelineDetailPage` itself (it renders exactly what AppRoutes renders for the route).
import { useEffect } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";
import { Provider } from "react-redux";
import { ThemeProvider } from "../../../theme/ThemeProvider";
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
  deletePipelineStep,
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

async function openAThenSwitchToB() {
  const store = renderAt("/pipelines/A");
  await waitFor(() => expect(stepButtons()).toHaveLength(3));
  act(() => navigateTo("/pipelines/B"));
  return store;
}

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
  it("shows exactly B's persisted steps after A -> B, never A's", async () => {
    await openAThenSwitchToB();
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    // No stale A card survives (A's third step would still be rendered here on base).
    expect(screen.queryByText("Pipeline A")).toBeNull();
  });

  it("A -> B -> A shows A's CURRENT server steps, not a pre-edit cached seed (D2a)", async () => {
    await openAThenSwitchToB();
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    // The server's A changed while we were away: one step fewer.
    aSteps = A_STEPS.slice(0, 2);
    act(() => navigateTo("/pipelines/A"));
    await waitFor(() => expect(screen.getByText("Pipeline A")).toBeInTheDocument());
    await waitFor(() => expect(stepButtons()).toHaveLength(2));
  });

  it("does not issue a request carrying one of A's step ids once B is showing (an edit on B is B's own draft)", async () => {
    await openAThenSwitchToB();
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    fireEvent.click(stepButtons()[0]);
    const input = await screen.findByRole("spinbutton", { name: /row limit/i });
    fireEvent.change(input, { target: { value: "99" } });
    await act(async () => {
      await new Promise((r) => setTimeout(r, 700));
    });
    expect(input).toHaveValue(99);
    expect(updatePipelineStep).not.toHaveBeenCalled();
    expect(
      jest.mocked(deletePipelineStep).mock.calls.every(([stepId]) => !stepId.startsWith("a")),
    ).toBe(true);
  });

  it("every analyze request after the switch is for B (AC4)", async () => {
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    const before = jest.mocked(analyzePipeline).mock.calls.length;
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    fireEvent.click(stepButtons()[0]);
    fireEvent.change(await screen.findByRole("spinbutton", { name: /row limit/i }), {
      target: { value: "98" },
    });
    // HEL-1631: the edit is a draft entry and dispatches no analyze, so the only analyze after the switch is B's open.
    await waitFor(() => expect(analyzePipeline).toHaveBeenCalledTimes(before + 1), {
      timeout: 4000,
    });
    await act(async () => {
      await new Promise((r) => setTimeout(r, 700));
    });
    const after = jest.mocked(analyzePipeline).mock.calls.slice(before);
    expect(after).toHaveLength(1);
    expect(after.map((c) => c[0])).toEqual(["B"]);
  });

  it("shows the steps loading skeleton, not 'No steps yet', while B's steps fetch is pending (D2a)", async () => {
    let resolveB: (s: PipelineStep[]) => void = () => {};
    jest.mocked(getPipelineSteps).mockImplementation((id: string) =>
      id === "A"
        ? Promise.resolve(A_STEPS)
        : new Promise<PipelineStep[]>((r) => {
            resolveB = r;
          }),
    );
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    expect(screen.queryByText("No steps yet")).toBeNull();
    expect(screen.queryByRole("button", { name: "+ Add step" })).toBeNull();
    expect(screen.queryByText("0 steps")).toBeNull();
    await act(async () => {
      resolveB(B_STEPS);
    });
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
  });

  it("a genuinely empty pipeline shows 'No steps yet' once its fetch has fulfilled", async () => {
    jest.mocked(getPipelineSteps).mockImplementation(() => Promise.resolve([]));
    renderAt("/pipelines/B");
    expect(await screen.findByText("No steps yet")).toBeInTheDocument();
  });

  it("a rejected steps fetch does not leave the skeleton forever (HEL-1501: shows the steps error with Retry, not the empty editor)", async () => {
    jest.mocked(getPipelineSteps).mockRejectedValue(new Error("boom"));
    renderAt("/pipelines/B");
    expect(await screen.findByText("Couldn't load this pipeline's steps.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Retry" })).toBeInTheDocument();
    expect(screen.queryByText("No steps yet")).toBeNull();
  });

  // HEL-1631: leaving A with an unsaved draft drops it (the page is keyed by the route id, so B is a fresh mount with its own
  // empty draft) and sends nothing against A or B. (HEL-1582 pinned the opposite for the old transport: the editor flushed a
  // pending debounced PATCH to A's own step when it unmounted.)
  it("drops A's unsaved draft when the page switches to B and sends nothing for either pipeline", async () => {
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    fireEvent.click(stepButtons()[0]);
    const input = await screen.findByRole("spinbutton", { name: /row limit/i });
    fireEvent.change(input, { target: { value: "77" } });
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    act(() => navigateTo("/pipelines/B"));
    await act(async () => {
      await new Promise((r) => setTimeout(r, 700));
    });
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
    expect(updatePipelineStep).not.toHaveBeenCalled();
  });

  it("does not let a late fetchPipelineById(A) overwrite B's page", async () => {
    let resolveA: (p: PipelineSummary) => void = () => {};
    jest.mocked(getPipelineById).mockImplementation((id: string) =>
      id === "A"
        ? new Promise<PipelineSummary>((r) => {
            resolveA = r;
          })
        : Promise.resolve(pipelineOf(id)),
    );
    const store = renderAt("/pipelines/A");
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    await act(async () => {
      resolveA(pipelineOf("A"));
    });
    expect(store.getState().pipelines.currentPipeline?.id).toBe("B");
    expect(screen.getByText("Pipeline B")).toBeInTheDocument();
    expect(store.getState().pipelines.currentPipelineStatus).toBe("succeeded");
    // The page's own (latest) request was for B; A's held request is not re-issued after the switch.
    expect(getPipelineById).toHaveBeenLastCalledWith("B");
  });

  it("A failing to load does not block B's load nor show A's error on B's page (D5a)", async () => {
    jest
      .mocked(getPipelineById)
      .mockImplementation((id: string) =>
        id === "A"
          ? Promise.reject({ isAxiosError: true, response: { status: 404, data: undefined } })
          : Promise.resolve(pipelineOf(id)),
      );
    renderAt("/pipelines/A");
    await screen.findByText("Couldn't load this pipeline");
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    expect(screen.queryByText("Couldn't load this pipeline")).toBeNull();
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
  });
});

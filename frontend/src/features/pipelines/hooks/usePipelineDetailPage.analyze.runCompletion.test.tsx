// usePipelineDetailPage.analyze.runCompletion.test.tsx -- HEL-1478 characterization (T4); split out of
// usePipelineDetailPage.analyze.test.tsx (HEL-1966), which keeps T2 and T3.
//
// Committed green on the pre-change base so the render-time-ref fixes (design D1) and the sub-hook
// extractions (D2/D3) can be proven not to have changed observable behaviour:
//  - T4: a finished run (HTTP path and SSE `onTerminal` path) refreshes every loaded Output's preview.
// Cases already pinned elsewhere are cited, not duplicated: F-105 open-with-persisted-steps lives in
// `ui/PipelineDetailPage.test.tsx`, the stuck-guard watchdog in `ui/PipelineDetailPage.analyzeSuppression.test.tsx`.

import { act, renderHook } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { Provider } from "react-redux";
import { configureStore } from "@reduxjs/toolkit";
import type { ReactNode } from "react";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { authReducer } from "../../auth/state/authSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { layoutHistoryReducer } from "../../layout/state/layoutHistorySlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { pipelinesReducer } from "../state/pipelinesSlice";
import { outputsReducer } from "../state/outputsSlice";
import { usePipelineDetailPage } from "./usePipelineDetailPage";
import {
  analyzePipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  runPipeline,
} from "../services/pipelineService";
import { listOutputs, previewOutputs } from "../services/outputService";
import type { Output } from "../types/output";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";

jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  analyzePipeline: jest.fn(),
  createPipelineStep: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  runPipeline: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
}));
jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  listOutputs: jest.fn(),
  previewOutputs: jest.fn(),
}));

const analyzeMock = jest.mocked(analyzePipeline);
const runMock = jest.mocked(runPipeline);

const pipeline: PipelineSummary = {
  id: "pipe-1",
  name: "Test Pipeline",
  roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
  // HEL-1661: the caller owns the pipeline (so the run handlers act) while analyze still reports a viewer role below.
  ownerId: "u-1",
};

function wireStep(id: string, extra: Partial<PipelineStep>): PipelineStep {
  return {
    id,
    pipelineId: "pipe-1",
    position: 0,
    type: "rename",
    config: { renames: {} },
    createdAt: "",
    updatedAt: "",
    ...extra,
  } as PipelineStep;
}
const persisted = () => [
  wireStep("s1", { rootId: "root-1" }),
  wireStep("s2", { parentStepId: "s1", position: 0 }),
];

function output(id: string): Output {
  return {
    id,
    pipelineId: "pipe-1",
    nodeStepId: "s2",
    ownerId: "u1",
    name: id,
    kind: "table",
    config: {},
    schema: [],
    createdAt: "",
    updatedAt: "",
  };
}

const analyzeResponse = {
  id: "pipe-1",
  name: "Test Pipeline",
  sourceSchemas: [{ rootId: "root-1", sourceSchema: [{ name: "a", type: "string" }] }],
  steps: [],
  costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
  // A viewer samples nothing, so this characterization of analyze/render counts stays free of sample-capture renders.
  callerRole: "viewer",
  warnings: [],
};

const baseState = {
  ...pipelinesReducer(undefined, { type: "@@init" }),
  currentPipeline: pipeline,
  currentPipelineStatus: "succeeded" as const,
};

function makeStore(opts: { preloadSteps?: boolean } = {}) {
  return configureStore({
    reducer: {
      auth: authReducer,
      dashboards: dashboardsReducer,
      layoutHistory: layoutHistoryReducer,
      panels: panelsReducer,
      sources: sourcesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
      toasts: toastsReducer,
    } as never,
    preloadedState: {
      auth: {
        currentUser: {
          id: "u-1",
          email: "o@test.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "",
          tier: "free" as const,
        },
        status: "authenticated" as const,
        submitStatus: "idle" as const,
        mfaChallenge: null,
      },
      sources: { items: [], status: "succeeded" as const, error: null },
      pipelines: { ...baseState, steps: opts.preloadSteps ? { "pipe-1": persisted() } : {} },
    } as never,
  });
}

function renderPage(opts: { preloadSteps?: boolean } = {}) {
  const store = makeStore(opts);
  const wrapper = ({ children }: { children: ReactNode }) => (
    <MemoryRouter initialEntries={["/pipelines/pipe-1"]}>
      <Provider store={store}>
        <Routes>
          <Route path="/pipelines/:id" element={<>{children}</>} />
        </Routes>
      </Provider>
    </MemoryRouter>
  );
  const renders = { count: 0 };
  const hook = renderHook(
    () => {
      renders.count += 1;
      return usePipelineDetailPage();
    },
    { wrapper },
  );
  return { ...hook, store, renders };
}

describe("usePipelineDetailPage analyze dispatch / render count / run-completion previews (HEL-1478)", () => {
  beforeEach(() => {
    jest.useFakeTimers();
    jest.mocked(getPipelineById).mockResolvedValue(pipeline);
    jest.mocked(fetchRunHistory).mockResolvedValue([]);
    jest
      .mocked(getPipelineSchedule)
      .mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
    jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
    jest.mocked(getPipelineSteps).mockResolvedValue(persisted());
    analyzeMock.mockResolvedValue(analyzeResponse as never);
    jest.mocked(listOutputs).mockResolvedValue([output("o1"), output("o2")]);
    jest.mocked(previewOutputs).mockResolvedValue({ outputs: [] } as never);
  });
  afterEach(() => {
    jest.useRealTimers();
    jest.clearAllMocks();
  });

  // T4 (SSE path): a run whose terminal arrives only on the stream (its POST never settles: a settled POST
  // closes the stream, HEL-1643 D5); `onTerminal` previews every loaded Output (read through `allOutputsRef`).
  it("T4 run completion (SSE onTerminal): a terminal event previews every loaded Output", async () => {
    runMock.mockReturnValue(new Promise(() => undefined));
    const originalFetch = global.fetch;
    const encoder = new TextEncoder();
    let enqueue: (c: Uint8Array) => void = () => undefined;
    const stream = new ReadableStream<Uint8Array>({
      start(ctrl) {
        enqueue = (c) => ctrl.enqueue(c);
      },
    });
    global.fetch = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: { get: () => "text/event-stream" },
      body: stream,
    } as unknown as Response);
    try {
      jest.useRealTimers();
      const { result } = renderPage({ preloadSteps: true });
      await act(async () => {
        await new Promise((r) => setTimeout(r, 50));
      });
      expect(result.current.allOutputs).toHaveLength(2);
      await act(async () => {
        void result.current.handleRunPipeline();
        await new Promise((r) => setTimeout(r, 50));
      });
      jest.mocked(previewOutputs).mockClear();
      await act(async () => {
        enqueue(
          encoder.encode(`event: run-status\ndata: ${JSON.stringify({ status: "succeeded" })}\n\n`),
        );
        await new Promise((r) => setTimeout(r, 100));
      });
      const previewed = jest.mocked(previewOutputs).mock.calls.map((c) => c[1]);
      expect(previewed.sort()).toEqual(expect.arrayContaining(["o1", "o2"]));
    } finally {
      global.fetch = originalFetch;
    }
  });
});

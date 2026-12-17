import { fireEvent, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { render } from "@testing-library/react";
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
import { PipelineDetailPage } from "../ui/PipelineDetailPage";
import { settled } from "../ui/pipelineDetailPageTestUtils";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import type {
  PipelineAnalyzeResponse,
  PipelineRunRecord,
  PipelineStep,
  PipelineSummary,
} from "../types/pipelineStep";
import type { PipelineSchedule } from "../types/pipelineSchedule";
import type { PipelineShapeCatalogEntry } from "../types/pipelineShape";

// Source fixture shape — uses the same discriminated-union as production code.
import type { DataSource } from "../../sources/types/dataSource";

/** Minimal AxiosError-shaped rejection, matching `pipelinesSlice.ts`'s
 *  `isAxiosError` guard (design D4/D5). */
export function axiosError(status: number, message?: string) {
  return {
    isAxiosError: true,
    response: { status, data: message !== undefined ? { message } : undefined },
  };
}

// HEL-1136: the step palette (StepPalette) fetches the catalog on open — every test that opens
// an add-step control needs this resolved. Fixture covers every kind any test in this file
// selects via the palette (label text asserted with `findByRole("option", { name: /.../ })`).
export const stepCatalogFixture: PipelineStepCatalog = {
  groups: [
    { id: "filter-shape", label: "Filter & shape" },
    { id: "aggregate", label: "Aggregate" },
    { id: "compute-cast", label: "Compute & cast" },
    { id: "content-files", label: "Content & files" },
    { id: "ai", label: "AI" },
  ],
  steps: [
    {
      kind: "select",
      label: "Select fields",
      description: "Keep only the selected columns.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "rename",
      label: "Rename column",
      description: "Rename one or more columns.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "filter",
      label: "Filter rows",
      description: "Keep only matching rows.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "limit",
      label: "Limit rows",
      description: "Keep only the first N rows.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "sort",
      label: "Sort rows",
      description: "Sort rows by one or more columns.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "cast",
      label: "Cast type",
      description: "Convert a column to a different type.",
      group: "compute-cast",
      authorable: true,
    },
    {
      kind: "compute",
      label: "Compute column",
      description: "Add a computed column.",
      group: "compute-cast",
      authorable: true,
    },
    {
      kind: "aggregate",
      label: "Group & aggregate",
      description: "Group and aggregate rows.",
      group: "aggregate",
      authorable: true,
    },
    {
      kind: "convertformat",
      label: "Convert format",
      description: "Convert a field's format.",
      group: "content-files",
      authorable: true,
    },
    {
      kind: "analyzewithai",
      label: "Analyze with AI",
      description: "Extract fields with AI.",
      group: "ai",
      authorable: true,
    },
    {
      kind: "generatetext",
      label: "Generate text",
      description: "Generate text with AI.",
      group: "ai",
      authorable: true,
    },
  ],
};

export const emptyAnalyzeResponse: PipelineAnalyzeResponse = {
  id: "pipe-1",
  name: "Test Pipeline",
  sourceSchemas: [{ rootId: "root-1", sourceSchema: [] }],
  steps: [],
  costVerdict: { autoRunnable: true, stepCount: 0, reasons: [], canRun: true },
  callerRole: "owner",
  warnings: [],
};

export const defaultPipeline: PipelineSummary = {
  id: "pipe-1",
  name: "Test Pipeline",
  roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
};
export type SourceItem = DataSource;

export type PipelinesPreloadedState = {
  runId?: string | null;
  runStatus?: "queued" | "running" | "succeeded" | "failed" | null;
  runError?: string | null;
  runIsDry?: boolean | null;
  runHistory?: Record<string, PipelineRunRecord[]>;
  runResult?: Record<string, unknown>[] | null;
  runRowCount?: number | null;
  runSourceTruncated?: boolean;
  runSourceAvailableRowCount?: number | null;
  runTruncationNotice?: string | null;
  currentPipeline?: PipelineSummary | null;
  currentPipelineStatus?: "idle" | "loading" | "succeeded" | "failed";
  currentPipelineError?: string | null;
  updateStatus?: "idle" | "loading" | "succeeded" | "failed";
  updateError?: string | null;
  schedule?: Record<string, PipelineSchedule | null>;
};

export function makeStore(
  sourcesItems: SourceItem[] = [],
  pipelinesState: PipelinesPreloadedState = {},
  // HEL-719: the relocated (owner-only) Share button needs a signed-in
  // `auth.currentUser` whose id matches `currentPipeline.ownerId` — every
  // other test in this file leaves this unset (isOwner stays false, matching
  // `authSlice`'s `currentUser: null` initial state) and is unaffected.
  authCurrentUserId?: string,
) {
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
      ...(authCurrentUserId !== undefined
        ? {
            auth: {
              currentUser: {
                id: authCurrentUserId,
                email: "owner@test.com",
                displayName: null,
                avatarUrl: null,
                createdAt: "",
                tier: "free" as const,
              },
              status: "authenticated" as const,
              submitStatus: "idle" as const,
              mfaChallenge: null,
            },
          }
        : {}),
      sources: {
        items: sourcesItems,
        status: "succeeded" as const,
        error: null,
      },
      pipelines: {
        items: [],
        status: "idle" as const,
        error: null,
        createStatus: "idle" as const,
        createError: null,
        runId: pipelinesState.runId ?? null,
        runStatus: pipelinesState.runStatus ?? null,
        runError: pipelinesState.runError ?? null,
        runIsDry: pipelinesState.runIsDry ?? null,
        runHistory: pipelinesState.runHistory ?? {},
        runHistoryStatus: {},
        runHistoryRequestId: {},
        runHistoryOpenId: {},
        runHistoryLoadedOpenId: {},
        currentPipeline:
          "currentPipeline" in pipelinesState ? pipelinesState.currentPipeline : defaultPipeline,
        currentPipelineStatus: pipelinesState.currentPipelineStatus ?? "succeeded",
        currentPipelineError: pipelinesState.currentPipelineError ?? null,
        steps: {},
        stepsStatus: {},
        stepsError: {},
        updateStatus: pipelinesState.updateStatus ?? "idle",
        updateError: pipelinesState.updateError ?? null,
        runResult: pipelinesState.runResult ?? null,
        runRowCount: pipelinesState.runRowCount ?? null,
        runSourceTruncated: pipelinesState.runSourceTruncated ?? false,
        runSourceAvailableRowCount: pipelinesState.runSourceAvailableRowCount ?? null,
        runTruncationNotice: pipelinesState.runTruncationNotice ?? null,
        analyzeResult: {},
        analyzeStatus: {},
        analyzeError: {},
        schedule: pipelinesState.schedule ?? {},
        scheduleStatus: {},
        scheduleError: {},
        scheduleSaveStatus: "idle" as const,
        scheduleSaveError: null,
        definitionChangedOutside: { pipelineId: null, seq: 0 },
      },
    } as never,
  });
}

export function renderDetailPage(id = "pipe-1", store = makeStore()) {
  return render(
    <MemoryRouter initialEntries={[`/pipelines/${id}`]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
              <Route path="/pipelines" element={<div>Pipelines List</div>} />
              <Route path="/sources" element={<div>Sources Page</div>} />
              <Route path="/sources/:id" element={<div>Source Detail Page</div>} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
}

/** `renderDetailPage`, then lets the mount's own steps fetch settle. */
export const renderDetailPageSettled = (id = "pipe-1", store = makeStore()) =>
  settled(renderDetailPage(id, store));

/** The page's single actions menu, in the header. Holds "Rename"/"Edit source"/"Add source"/"Add Outputs from a
 *  shape"/"Edit schedule"/"Set schedule"/"Pause schedule" and (owner) "Share"; run history is the Runs tab. */
export async function openPipelineActionsMenu() {
  fireEvent.click(await screen.findByRole("button", { name: "Pipeline actions" }));
}

/** Opens the phone's Runs tab, which shows the run history inline (the desktop opens a modal) — used throughout
 *  this file's run-history scenarios. */
export function openRunHistory() {
  fireEvent.click(screen.getByRole("tab", { name: "Runs" }));
}

// ── Step preview tests ────────────────────────────────────────────────────────

export const persistedPreviewStep: PipelineStep = {
  id: "step-preview-1",
  pipelineId: "pipe-1",
  position: 0,
  type: "select",
  config: { fields: ["name", "score"] },
  createdAt: "",
  updatedAt: "",
};

// ── HEL-402: "Add Outputs from a shape" affordance + instantiation flow ───────────

export const singleRowCatalogEntry: PipelineShapeCatalogEntry = {
  id: "single-row",
  label: "Single row",
  description: "Reduces a source to exactly one row.",
  paramsSchema: [
    {
      name: "mode",
      label: "Mode",
      dataType: "string",
      required: true,
      description: 'Either "aggregate" or "filter".',
    },
  ],
  outputContract: { rowCount: { kind: "exactly-one" }, description: "" },
};

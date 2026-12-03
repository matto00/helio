// PipelineDetailPage.runHistory.test.tsx — HEL-1354.
//
// The pipeline detail page no longer fetches run history on every open. These tests pin the
// on-demand contract end to end through the real page, hook, slice and modal, mocking only the
// service (`fetchRunHistory`) and awaiting it — never seeding a succeeded status into the store.
// Every revisit scenario shares ONE store across unmount/remount (the app's real session shape), so
// a previous visit's list is genuinely in Redux when the next visit opens.

import { StrictMode } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { Link, MemoryRouter, Route, Routes } from "react-router-dom";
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
import type { PipelineRunRecord } from "../types/pipelineStep";

export function run(id: string, rowCount: number, notice?: string): PipelineRunRecord {
  return {
    id,
    pipelineId: "pipe-x",
    status: "succeeded",
    startedAt: "2026-05-01T09:59:00Z",
    completedAt: "2026-05-01T10:00:00Z",
    rowCount,
    errorLog: null,
    triggerSource: "manual",
    assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    ...(notice
      ? {
          truncation: {
            truncated: true,
            primaryAvailableRowCount: 3303,
            reads: [{ dataSourceName: "Orders", rowsRead: 1000, availableRowCount: 3303 }],
            notice,
          },
        }
      : {}),
  };
}

export function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

export function makeStore() {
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
  });
}

export function renderPage(store: ReturnType<typeof makeStore>, id: string, strict = false) {
  const tree = (
    <MemoryRouter initialEntries={[`/pipelines/${id}`]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <nav>
              <Link to="/pipelines/pipe-a">go A</Link>
              <Link to="/pipelines/pipe-b">go B</Link>
            </nav>
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>
  );
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree);
}

export function openRunHistory() {
  fireEvent.click(screen.getByRole("button", { name: "Pipeline actions" }));
  fireEvent.click(screen.getByRole("menuitem", { name: "Run history" }));
}

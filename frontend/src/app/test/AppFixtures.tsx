import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { StrictMode } from "react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";
import * as alertsService from "../../features/alerts/services/alertsService";
import { alertInboxReducer } from "../../features/alerts/state/alertInboxSlice";
import { assistantConversationsReducer } from "../../features/assistant/state/assistantConversationsSlice";
import { assistantModelsReducer } from "../../features/assistant/state/assistantModelsSlice";
import { proposalOutcomesReducer } from "../../features/assistant/state/proposalOutcomesSlice";
import { connectorsReducer } from "../../features/connectors/state/connectorsSlice";
import { authReducer } from "../../features/auth/state/authSlice";
import { dashboardFoldersReducer } from "../../features/dashboards/state/dashboardFoldersSlice";
import { resourceFoldersReducer } from "../../features/folders/state/resourceFoldersSlice";
import { dashboardsReducer } from "../../features/dashboards/state/dashboardsSlice";
import {
  dashboardTabsReducer,
  initialDashboardTabsState,
} from "../../features/dashboards/tabs/dashboardTabsSlice";
import { layoutHistoryReducer } from "../../features/layout/state/layoutHistorySlice";
import { onboardingReducer } from "../../features/onboarding/state/onboardingSlice";
import { panelsReducer } from "../../features/panels/state/panelsSlice";
import { outputsReducer } from "../../features/pipelines/state/outputsSlice";
import { pipelinesReducer } from "../../features/pipelines/state/pipelinesSlice";
import { scheduledItemsReducer } from "../../features/pipelines/state/scheduledItemsSlice";
import { columnReadsReducer } from "../../features/sources/state/columnReadsSlice";
import { datasetRowsReducer } from "../../features/sources/state/datasetRowsSlice";
import { sourcesReducer } from "../../features/sources/state/sourcesSlice";
import { toastsReducer } from "../../features/toasts/state/toastsSlice";
import { OverlayProvider } from "../../shared/chrome/OverlayProvider";
import { ThemeProvider } from "../../theme/ThemeProvider";
import { App } from "../App";

export const defaultDashboardAppearance = {
  background: "transparent",
  gridBackground: "transparent",
};

export const defaultDashboardLayout = {
  lg: [],
  md: [],
  sm: [],
  xs: [],
};

export const defaultPanelAppearance = {
  background: "transparent",
  color: "inherit",
  transparency: 0,
};

export interface RenderAppOptions {
  initialPath?: string;
  authenticated?: boolean;
  /** HEL-516 — lets a test preload `sources.addModalOpen`, `panels.panelCreationModalOpen` /
   *  `panels.items`, and `dashboards.selectedDashboardId` / `dashboards.items` to exercise the
   *  new shell mounts without threading every field through every existing caller. */
  sources?: Partial<ReturnType<typeof sourcesReducer>>;
  panels?: Partial<ReturnType<typeof panelsReducer>>;
  dashboards?: Partial<ReturnType<typeof dashboardsReducer>>;
  /** HEL-1620 — start with the session unresolved (`idle`), as a real page load does. */
  idleAuth?: boolean;
  /** HEL-1620 — wrap in `React.StrictMode`, as `main.tsx` does (dev double-invokes mount effects). */
  strictMode?: boolean;
}

export function renderApp(options: RenderAppOptions = {}) {
  const { initialPath = "/dashboards", authenticated = true } = options;

  const preloadedState = {
    auth: options.idleAuth
      ? {
          currentUser: null,
          status: "idle" as const,
          submitStatus: "idle" as const,
          mfaChallenge: null,
        }
      : authenticated
        ? {
            currentUser: {
              id: "test-user",
              email: "test@example.com",
              displayName: null,
              avatarUrl: null,
              createdAt: "2026-01-01T00:00:00Z",
              tier: "owner" as const,
              // HEL-2216 set-up: the shell's default user has the Sheets flag on (the round-trip specs are about Sheets).
              features: { googleSheets: true },
            },
            status: "authenticated" as const,
            submitStatus: "idle" as const,
            mfaChallenge: null,
          }
        : {
            currentUser: null,
            status: "unauthenticated" as const,
            submitStatus: "idle" as const,
            mfaChallenge: null,
          },
    // Always fully materialized (default slice state merged with the caller's overrides) rather
    // than conditionally spread: a conditional spread's inferred type includes the "key absent"
    // branch, which `configureStore`'s `preloadedState` can't reconcile against a reducer whose
    // own return type is never `undefined` (evaluation-1.md CR4 — this used to be papered over
    // with an unjustified `as never`). Providing the reducer's own default state when the caller
    // passed no override is behaviorally identical to omitting the key entirely.
    sources: { ...sourcesReducer(undefined, { type: "@@init" }), ...options.sources },
    panels: { ...panelsReducer(undefined, { type: "@@init" }), ...options.panels },
    dashboards: { ...dashboardsReducer(undefined, { type: "@@init" }), ...options.dashboards },
    // HEL-1575: no tab listeners run in this store, so the tab set starts hydrated (inert).
    dashboardTabs: { ...initialDashboardTabsState, hydrated: true },
  };

  // HEL-517: the shell reads the alert count when it opens; these tests do not exercise it.
  jest
    .spyOn(alertsService, "fetchAlertStatus")
    .mockRejectedValue(new Error("fetchAlertStatus: unmocked request stubbed (HEL-1600)"));

  const store = configureStore({
    reducer: {
      alertInbox: alertInboxReducer,
      assistantConversations: assistantConversationsReducer,
      assistantModels: assistantModelsReducer,
      proposalOutcomes: proposalOutcomesReducer,
      auth: authReducer,
      connectors: connectorsReducer,
      dashboardFolders: dashboardFoldersReducer,
      resourceFolders: resourceFoldersReducer,
      dashboards: dashboardsReducer,
      datasetRows: datasetRowsReducer,
      columnReads: columnReadsReducer,
      dashboardTabs: dashboardTabsReducer,
      layoutHistory: layoutHistoryReducer,
      onboarding: onboardingReducer,
      panels: panelsReducer,
      sources: sourcesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
      scheduledItems: scheduledItemsReducer,
      toasts: toastsReducer,
    },
    preloadedState,
  });

  const tree = (
    <MemoryRouter initialEntries={[initialPath]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <App />
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>
  );
  return { store, ...render(options.strictMode ? <StrictMode>{tree}</StrictMode> : tree) };
}

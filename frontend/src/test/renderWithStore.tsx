import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import type { PropsWithChildren, ReactElement } from "react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { defaultDashboardLayout } from "../features/dashboards/state/dashboardLayout";
import { assistantConversationsReducer } from "../features/assistant/state/assistantConversationsSlice";
import { assistantModelsReducer } from "../features/assistant/state/assistantModelsSlice";
import { proposalOutcomesReducer } from "../features/assistant/state/proposalOutcomesSlice";
import { auditEventsReducer } from "../features/audit/state/auditEventsSlice";
import { authReducer } from "../features/auth/state/authSlice";
import { connectorsReducer } from "../features/connectors/state/connectorsSlice";
import { dashboardFoldersReducer } from "../features/dashboards/state/dashboardFoldersSlice";
import { resourceFoldersReducer } from "../features/folders/state/resourceFoldersSlice";
import { dashboardsReducer } from "../features/dashboards/state/dashboardsSlice";
import {
  dashboardTabsReducer,
  initialDashboardTabsState,
} from "../features/dashboards/tabs/dashboardTabsSlice";
import { layoutHistoryReducer } from "../features/layout/state/layoutHistorySlice";
import { onboardingReducer } from "../features/onboarding/state/onboardingSlice";
import { panelsReducer } from "../features/panels/state/panelsSlice";
import { outputsReducer } from "../features/pipelines/state/outputsSlice";
import { pipelinesReducer } from "../features/pipelines/state/pipelinesSlice";
import { shareTokensReducer } from "../features/dashboards/state/shareTokensSlice";
import { scheduledItemsReducer } from "../features/pipelines/state/scheduledItemsSlice";
import { settingsReducer } from "../features/settings/state/settingsSlice";
import { sourcesReducer } from "../features/sources/state/sourcesSlice";
import { sourceSamplesReducer } from "../features/sources/state/sourceSamplesSlice";
import { datasetRowsReducer } from "../features/sources/state/datasetRowsSlice";
import { declaredOwnedDashboardIds } from "./seedOwnedDashboard";
import { addDashboardTabsListeners } from "../features/dashboards/tabs/dashboardTabsListeners";
import { addToastListeners } from "../features/toasts/state/toastListeners";
import { toastsReducer } from "../features/toasts/state/toastsSlice";
import { listenerMiddleware, startAppListening } from "../store/listenerMiddleware";
import { OverlayProvider } from "../shared/chrome/OverlayProvider";
import { ThemeProvider } from "../theme/ThemeProvider";
import { ShareDialogProvider } from "../features/dashboards/state/shareDialogContext";
import { defaultDashboardAppearance, defaultPanelAppearance } from "../theme/appearance";
import type { User } from "../features/auth/types/user";
import type {
  AssistantConversationDetail,
  AssistantConversationSummary,
  AssistantModelsResponse,
} from "../features/assistant/types";
import type {
  DashboardAccessRole,
  DashboardAppearance,
  DashboardLayout,
} from "../features/dashboards/types/dashboard";
import type { PipelineSummary } from "../features/pipelines/types/pipelineStep";
import type {
  PanelAppearance,
  PanelKind,
  PanelPaginationState,
  SelectionDescriptor,
} from "../features/panels/types/panel";
import type { DataSource, SourceReferenceSummary } from "../features/sources/types/dataSource";
import type { ResourceMeta } from "../types/models";
const defaultMeta: ResourceMeta = {
  createdBy: "system",
  createdAt: "2026-03-14T00:00:00Z",
  lastUpdated: "2026-03-14T00:00:00Z",
};

interface TestState {
  auth?: {
    status?: "idle" | "loading" | "authenticated" | "unauthenticated";
    currentUser?: User | null;
  };
  dashboards?: {
    items: Array<{
      id: string;
      name: string;
      meta?: ResourceMeta;
      appearance?: DashboardAppearance;
      layout?: DashboardLayout;
      ownerId?: string;
      accessRole?: DashboardAccessRole;
      layoutVersion?: number;
    }>;
    selectedDashboardId?: string | null;
    status?: "idle" | "loading" | "succeeded" | "failed";
    error?: string | null;
  };
  panels?: {
    items: Array<{
      id: string;
      dashboardId: string;
      title: string;
      type?: PanelKind;
      meta?: ResourceMeta;
      appearance?: PanelAppearance;
    }>;
    loadedDashboardId?: string | null;
    status?: "idle" | "loading" | "succeeded" | "failed";
    error?: string | null;
    /** HEL-548 D1 — see `panelsSlice.ts`'s `PanelsState.staleDashboardId`. */
    staleDashboardId?: string | null;
    /** HEL-548 D5a — see `panelsSlice.ts`'s `PanelsState.panelCreationModalOpen`. */
    panelCreationModalOpen?: boolean;
    /** HEL-588 — see `panelsSlice.ts`'s `PanelsState.crossFilter`. Defaults to
     *  `null` (no active cross-filter), matching the slice's own initial state. */
    crossFilter?: SelectionDescriptor | null;
    /** evaluation-1.md CR1 — lets a test seed `paginationState[panelId]`
     *  (what a real `fetchPanelPage(page: 0)` dispatch produces) so a
     *  `PanelCard`/`PanelCardBody` test can exercise `TableRenderer`'s real
     *  `paginationRows`-preferred branch, not only the `rawRows` fallback
     *  branch that only exists in production before the first page-0 fetch
     *  resolves. Defaults to `{}` (no seeded pagination state), matching the
     *  slice's own initial state. */
    paginationState?: Record<string, PanelPaginationState>;
    /** HEL-1575 task 4.5(6) -- see `panelsSlice.ts`'s `PanelsState.restoringDashboardId`. */
    restoringDashboardId?: string | null;
  };
  sources?: {
    items?: DataSource[];
    status?: "idle" | "loading" | "succeeded" | "failed";
    error?: string | null;
    /** HEL-554: preloads `AddSourceModal`'s open flag — needed to prove the
     *  unmount-cleanup guard (`SourcesPage.tsx`) red against the
     *  pre-cleanup build: a freshly-mounted `SourcesPage` with this `true`
     *  must NOT show the modal once the cleanup exists. */
    addModalOpen?: boolean;
    /** HEL-1258: preloads the server reference summary behind "Used by" and the delete warnings. */
    references?: Record<string, SourceReferenceSummary>;
    referencesStatus?: "idle" | "loading" | "succeeded" | "failed";
  };
  pipelines?: {
    items?: PipelineSummary[];
    status?: "idle" | "loading" | "succeeded" | "failed";
    error?: string | null;
  };
  /** HEL-554: onboarding checklist state consumed by `useOnboardingHost`/
   * `OnboardingChecklist`. `dismissed` defaults to `null` (not yet
   * hydrated) — a test that needs `autoActivate` to evaluate must opt in
   * with `dismissed: false` explicitly (mirrors the real pre-hydration
   * guard, design.md D2/D7). */
  onboarding?: {
    active?: boolean;
    dismissed?: boolean | null;
  };
  /** HEL-664: conversation list + selection state consumed by `ChatPage.tsx`/
   * `ActiveConversationPanel.tsx`. */
  assistantConversations?: {
    items?: AssistantConversationSummary[];
    status?: "idle" | "loading" | "succeeded" | "failed";
    error?: string | null;
    selectedConversationId?: string | null;
    startingNewConversation?: boolean;
    activeConversation?: {
      data?: AssistantConversationDetail | null;
      status?: "idle" | "loading" | "succeeded" | "failed";
      error?: string | null;
    };
    /** HEL-667 design.md D1/D5. */
    lastTurnOutcome?: {
      hopBudgetExhausted: boolean;
      searchedWithNoResults: boolean;
      stopReason?: "final" | "failure_budget" | "hop_ceiling" | "input_budget";
      stopMessage?: string;
    } | null;
    /** HEL-1755: the model picked before a conversation exists / the last model-change failure. */
    pendingModel?: string | null;
    modelError?: string | null;
    /** HEL-2038 D6: the per-conversation converse phase. */
    converseInFlight?: Record<string, "sending" | "recovering">;
  };
  /** HEL-1755: the composer picker's model list (`GET /api/assistant-models`). */
  assistantModels?: {
    status?: "idle" | "loading" | "succeeded" | "failed";
    data?: AssistantModelsResponse | null;
  };
}

export interface RenderWithStoreOptions {
  /** HEL-535 — off by default (unchanged behaviour for every existing
   *  caller). When true, wires `listenerMiddleware` in and registers
   *  `toastListeners.ts`'s tables, mirroring the real app store (`store.ts`)
   *  — needed only by tests that must observe a thunk-fulfilled/-rejected
   *  listener's own toast (e.g. `AddSourceModal`'s D6 one-toast-per-create
   *  guarantee, where the toast comes from the listener, not the component).
   *  Registered once per call — see the guard below. */
  withToastListeners?: boolean;
  /** HEL-1575 -- off by default. Registers the dashboard-tab and warm-cache listeners on the module
   *  listener middleware (once per test FILE, like the toast listeners) and starts the tab set UNHYDRATED
   *  so `hydrateTabs` runs for real. Without it the test store starts hydrated and inert. */
  withTabListeners?: boolean;
}

// HEL-535 — registers `toastListeners.ts` on the module-level
// `listenerMiddleware` singleton at most once per test FILE (Jest gives each
// test file its own fresh module registry, so this resets across files).
// Without this guard, a test file with multiple `withToastListeners: true`
// calls would re-register every entry each time, firing each effect N times.
let toastListenersRegistered = false;
function ensureToastListenersRegistered() {
  if (toastListenersRegistered) return;
  addToastListeners(startAppListening);
  toastListenersRegistered = true;
}

let tabListenersRegistered = false;
function ensureTabListenersRegistered() {
  if (tabListenersRegistered) return;
  addDashboardTabsListeners(startAppListening);
  tabListenersRegistered = true;
}

export function renderWithStore(
  ui: ReactElement,
  explicitState?: TestState,
  /** HEL-560: initial `MemoryRouter` location — defaults to "/" (prior
   *  behavior, unchanged for every existing caller). Needed by pages that
   *  read a route param via `useParams` (e.g. `MetricDetailPage`'s `:id`),
   *  which require a matched `<Route>` to resolve. */
  initialPath: string = "/",
  options?: RenderWithStoreOptions,
) {
  // HEL-1780: dashboards a test file declared as owned (`ownDashboardsInThisFile`) are seeded when its own state omits them.
  const ownedIds = declaredOwnedDashboardIds();
  const preloadedState: TestState | undefined =
    ownedIds.length === 0
      ? explicitState
      : {
          ...explicitState,
          dashboards: {
            ...explicitState?.dashboards,
            items: [
              ...(explicitState?.dashboards?.items ?? []),
              ...ownedIds
                .filter((id) => !explicitState?.dashboards?.items.some((d) => d.id === id))
                .map((id) => ({ id, name: id, accessRole: "owner" as const })),
            ],
          },
        };
  const reducer = {
    assistantConversations: assistantConversationsReducer,
    assistantModels: assistantModelsReducer,
    proposalOutcomes: proposalOutcomesReducer,
    auditEvents: auditEventsReducer,
    auth: authReducer,
    connectors: connectorsReducer,
    dashboardFolders: dashboardFoldersReducer,
    resourceFolders: resourceFoldersReducer,
    dashboards: dashboardsReducer,
    dashboardTabs: dashboardTabsReducer,
    layoutHistory: layoutHistoryReducer,
    onboarding: onboardingReducer,
    panels: panelsReducer,
    pipelines: pipelinesReducer,
    // HEL-1575: present so a full `AppShell` can render in this harness (the real store has them).
    outputs: outputsReducer,
    shareTokens: shareTokensReducer,
    scheduledItems: scheduledItemsReducer,
    settings: settingsReducer,
    sources: sourcesReducer,
    datasetRows: datasetRowsReducer,
    sourceSamples: sourceSamplesReducer,
    toasts: toastsReducer,
  };

  // HEL-1575: the test store has no tab listeners, so nothing would ever hydrate the tab set; it starts
  // hydrated (inert) so `App.tsx`'s panel effect behaves exactly as it did before tabs existed.
  const tabsState = { ...initialDashboardTabsState, hydrated: !options?.withTabListeners };
  const normalizedState = preloadedState
    ? {
        dashboardTabs: tabsState,
        ...(preloadedState.auth !== undefined && {
          auth: {
            status: preloadedState.auth.status ?? "idle",
            currentUser: preloadedState.auth.currentUser ?? null,
          },
        }),
        dashboards: {
          items:
            preloadedState.dashboards?.items.map((dashboard) => ({
              ...dashboard,
              meta: dashboard.meta ?? defaultMeta,
              appearance: dashboard.appearance ?? defaultDashboardAppearance,
              layout: dashboard.layout ?? defaultDashboardLayout,
            })) ?? [],
          selectedDashboardId: preloadedState.dashboards?.selectedDashboardId ?? null,
          status: preloadedState.dashboards?.status ?? "idle",
          error: preloadedState.dashboards?.error ?? null,
        },
        panels: {
          items:
            preloadedState.panels?.items.map((panel) => ({
              refreshInterval: null,
              ...panel,
              type: panel.type ?? "output",
              meta: panel.meta ?? defaultMeta,
              appearance: panel.appearance ?? defaultPanelAppearance,
            })) ?? [],
          loadedDashboardId: preloadedState.panels?.loadedDashboardId ?? null,
          status: preloadedState.panels?.status ?? "idle",
          error: preloadedState.panels?.error ?? null,
          pendingPanelUpdates: {},
          paginationState: preloadedState.panels?.paginationState ?? {},
          restoringDashboardId: preloadedState.panels?.restoringDashboardId ?? null,
          // HEL-1027 skeptic-final-1.md CR2 — `fetchPanelPage.pending` writes
          // `latestFetchRequestId[panelId]` unconditionally; every test using this shared harness
          // needs the field present (as an empty map, same convention as `panelsSlice.ts`'s own
          // `initialState`) or a real `fetchPanelPage` dispatch throws at runtime.
          latestFetchRequestId: {},
          interactionState: {},
          crossFilter: preloadedState.panels?.crossFilter ?? null,
          lastSavedAt: null,
          staleDashboardId: preloadedState.panels?.staleDashboardId ?? null,
          panelCreationModalOpen: preloadedState.panels?.panelCreationModalOpen ?? false,
        },
        sources: {
          items: preloadedState.sources?.items ?? [],
          status: preloadedState.sources?.status ?? "idle",
          error: preloadedState.sources?.error ?? null,
          addModalOpen: preloadedState.sources?.addModalOpen ?? false,
          references: preloadedState.sources?.references ?? {},
          referencesStatus: preloadedState.sources?.referencesStatus ?? "idle",
        },
        pipelines: {
          items: preloadedState.pipelines?.items ?? [],
          status: preloadedState.pipelines?.status ?? "idle",
          error: preloadedState.pipelines?.error ?? null,
          definitionChangedOutside: { pipelineId: null, seq: 0 },
        },
        onboarding: {
          active: preloadedState.onboarding?.active ?? false,
          dismissed: preloadedState.onboarding?.dismissed ?? null,
        },
        assistantConversations: {
          items: preloadedState.assistantConversations?.items ?? [],
          status: preloadedState.assistantConversations?.status ?? "idle",
          error: preloadedState.assistantConversations?.error ?? null,
          selectedConversationId:
            preloadedState.assistantConversations?.selectedConversationId ?? null,
          startingNewConversation:
            preloadedState.assistantConversations?.startingNewConversation ?? false,
          activeConversation: {
            data: preloadedState.assistantConversations?.activeConversation?.data ?? null,
            status: preloadedState.assistantConversations?.activeConversation?.status ?? "idle",
            error: preloadedState.assistantConversations?.activeConversation?.error ?? null,
          },
          lastTurnOutcome: preloadedState.assistantConversations?.lastTurnOutcome ?? null,
          pendingModel: preloadedState.assistantConversations?.pendingModel ?? null,
          modelError: preloadedState.assistantConversations?.modelError ?? null,
          converseInFlight: preloadedState.assistantConversations?.converseInFlight ?? {},
        },
        assistantModels: {
          status: preloadedState.assistantModels?.status ?? "idle",
          data: preloadedState.assistantModels?.data ?? null,
        },
      }
    : undefined;

  if (options?.withToastListeners) {
    ensureToastListenersRegistered();
  }
  if (options?.withTabListeners) {
    ensureTabListenersRegistered();
  }

  const store = configureStore({
    reducer: reducer as never,
    preloadedState: (normalizedState ?? { dashboardTabs: tabsState }) as never,
    middleware: (getDefaultMiddleware) =>
      options?.withToastListeners || options?.withTabListeners
        ? getDefaultMiddleware().prepend(listenerMiddleware.middleware)
        : getDefaultMiddleware(),
  });

  function Wrapper({ children }: PropsWithChildren) {
    return (
      <MemoryRouter initialEntries={[initialPath]}>
        <ThemeProvider>
          <Provider store={store}>
            <OverlayProvider>
              <ShareDialogProvider>{children}</ShareDialogProvider>
            </OverlayProvider>
          </Provider>
        </ThemeProvider>
      </MemoryRouter>
    );
  }

  return {
    store,
    ...render(ui, { wrapper: Wrapper }),
  };
}

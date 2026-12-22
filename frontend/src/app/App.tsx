import type { CSSProperties } from "react";
import { useEffect, useRef, useState } from "react";
import { Outlet, useLocation } from "react-router-dom";

import "./App.css";
import { CreatePipelineModal } from "../features/pipelines/ui/CreatePipelineModal";
import { AddSourceModal } from "../features/sources/ui/AddSourceModal";
import { useOAuthReturn } from "../features/sources/googleSheets/useOAuthReturn";
import { selectAddSourceOpen } from "../features/sources/state/addSourceReopen";
import { OutputPicker } from "../features/panels/ui/OutputPicker";
import { QuickLauncherOverlay } from "../features/assistant/ui/QuickLauncherOverlay";
import { RefinementDialog } from "../features/dashboards/ui/RefinementDialog";
import { PanelAskProvider } from "../features/ask/PanelAskContext";
import { usePanelAskState } from "../features/ask/usePanelAskState";
import { AskDrawer } from "../features/ask/ui/AskDrawer";
import { DashboardShareDialog } from "../features/dashboards/ui/DashboardShareDialog";
import {
  ShareDialogProvider,
  useShareDialog,
} from "../features/dashboards/state/shareDialogContext";
import { BuiltInCommandActions } from "../features/commandPalette/BuiltInCommandActions";
import { CreateCommandActions } from "../features/commandPalette/CreateCommandActions";
import { CommandPaletteProvider } from "../features/commandPalette/CommandPaletteProvider";
import { GlobalCommandShortcuts } from "../features/commandPalette/GlobalCommandShortcuts";
import { CommandPalette } from "../features/commandPalette/ui/CommandPalette";
import { RecentVisitsRouteObserver } from "../features/commandPalette/RecentVisitsRouteObserver";
import { HelpOverlayHost } from "../shared/chrome/HelpOverlay";
import { setCreatePipelineModalOpen } from "../features/pipelines/state/pipelinesSlice";
import { setPanelCreationModalOpen } from "../features/panels/state/panelsSlice";
import { setAddSourceModalOpen } from "../features/sources/state/sourcesSlice";
import { useAppDispatch, useAppSelector } from "../hooks/reduxHooks";
import { isDashboardViewPath, pickerIdForPathname } from "../shared/chrome/sections";
import { DashboardAdaptedContext } from "../theme/dashboardAdaptedContext";
import { useDashboardCanvasStyle } from "../features/dashboards/hooks/useDashboardCanvasStyle";
import type { DashboardAppearance } from "../features/dashboards/types/dashboard";
import { DashboardAppearancePreviewContext } from "../features/dashboards/hooks/dashboardAppearancePreviewContext";
import { useTheme } from "../theme/ThemeProvider";
import { SaveStateContext } from "../context/SaveStateContext";
import { useAppShellLifecycle } from "./useAppShellLifecycle";
import { ToastViewport } from "../shared/ui/Toast";
import { ErrorBoundary } from "../shared/chrome/ErrorBoundary";
import { AppRoutes } from "./AppRoutes";
import { CommandBar } from "./CommandBar";
import { EmailVerificationBanner } from "../features/auth/emailVerification/EmailVerificationBanner";
import { DashboardTabBar } from "../features/dashboards/tabs/ui/DashboardTabBar";
import { DASHBOARD_TABPANEL_ID, dashboardTabDomId } from "../features/dashboards/tabs/ui/tabDomIds";
import { usesDashboardMetaRow, usesDashboardTabBar } from "./dashboardChrome";
import { DashboardMetaRow } from "./dashboardMeta/DashboardMetaRow";
import { AppRail } from "./shell/AppRail";
import { ContextList } from "./shell/ContextList";
import { ContextListBody, contextListSectionFor } from "./shell/ContextListBody";
import { useContextListLayout } from "./shell/useContextListLayout";
import { useIsPhoneShell } from "./shell/useIsPhoneShell";
import { MobileShell } from "./MobileShell";
import { rehydrateAuth } from "../features/auth/state/authSlice";

/** The authenticated app shell - rendered only when the user is signed in.
 * Owns only what's genuinely cross-cutting between `CommandBar`/`AppRail`/`ContextList`/
 * `MobileShell` and can't be owned by one of them (design.md "App.tsx split
 * boundary"): shared open/collapsed state, the appearance-preview draft,
 * `document.title`, the beforeunload guard, and the shell-level modals. */
export function AppShell() {
  const dispatch = useAppDispatch();
  const pendingPanelUpdates = useAppSelector((state) => state.panels.pendingPanelUpdates);
  const { theme } = useTheme();
  // HEL-1574: the context list's width and collapsed state live in the user's server-side preferences (already in
  // the auth slice before this shell first renders, so there is no default flash), replacing the retired
  // `localStorage["helio.sidebarCollapsed"]` flag, which `useContextListLayout` migrates once.
  const contextListLayout = useContextListLayout();
  const isPhoneShell = useIsPhoneShell();
  const [isMobileNavSheetOpen, setIsMobileNavSheetOpen] = useState(false);
  const [isRefinementOpen, setIsRefinementOpen] = useState(false);
  const [isQuickLauncherOpen, setIsQuickLauncherOpen] = useState(false);
  // HEL-1746/HEL-2031: the one ask drawer, for the panel it was opened from, and where focus returns when its opener was
  // a menu item that has unmounted. Opened through `PanelAskProvider` (the panel menu and the detail modal).
  const { ask, openPanelAsk, closeAsk } = usePanelAskState();
  const location = useLocation();
  const onDashboardView = isDashboardViewPath(location.pathname);
  const { items, selectedDashboardId } = useAppSelector((state) => state.dashboards);
  const selectedDashboard = items.find((dashboard) => dashboard.id === selectedDashboardId) ?? null;
  const selectedDashboardName = selectedDashboard?.name ?? "No dashboard selected";
  // F-096: an unsaved pick in `DashboardAppearanceEditor`'s popover — live-previewed here (shell
  // background) and in `PanelList` (grid background) before Save actually persists it.
  const [draftAppearance, setDraftAppearance] = useState<DashboardAppearance | null>(null);
  const pipelines = useAppSelector((state) => state.pipelines);
  // HEL-516 design.md D1/D3 — shell-mounted so "Add source"/"Add panel" work from any route, not
  // just `/sources`/`/`, mirroring the F-045 `CreatePipelineModal` precedent above.
  const addSourceModalOpen = useAppSelector((state) =>
    selectAddSourceOpen(state, location.pathname),
  );
  useOAuthReturn();
  const panels = useAppSelector((state) => state.panels);

  const { currentDashboardPanelsReady, pickerSelection, saveStateContextValue } =
    useAppShellLifecycle({
      dispatch,
      panels,
      selectedDashboardId,
      onDashboardView,
      location,
      selectedDashboardName,
      pendingPanelUpdates,
    });

  const effectiveDashboardAppearance =
    (onDashboardView && draftAppearance) || selectedDashboard?.appearance;

  const listSection = contextListSectionFor(pickerIdForPathname(location.pathname));
  const showRail = !isPhoneShell;
  const showList = showRail && listSection !== null && !contextListLayout.collapsed;
  // HEL-1575 D8: the tab bar is the first row of the content column, on the rail shell's dashboard view only
  // (the phone keeps its own switcher). The command bar's dashboard-name breadcrumb yields to the active tab.
  const showTabBar = usesDashboardTabBar(location.pathname, isPhoneShell);
  const activeTabId = useAppSelector((state) => state.dashboardTabs.activeId);
  const shellClassName = [
    "app-shell",
    showList ? null : "app-shell--no-list",
    showTabBar ? "app-shell--tabs" : null,
  ]
    .filter(Boolean)
    .join(" ");

  // HEL-2029: the one place a dashboard's appearance (colour, gradient, texture) becomes shell custom properties and
  // data attributes (`useDashboardCanvasStyle`); the rules that read them are in `App.dashboardCanvas.css`.
  const dashboardCanvas = useDashboardCanvasStyle(
    theme,
    onDashboardView ? effectiveDashboardAppearance : undefined,
  );
  const shellStyle = {
    ...dashboardCanvas.style,
    "--context-list-width": `${contextListLayout.width}px`,
  } as CSSProperties;

  return (
    <DashboardAdaptedContext.Provider value={dashboardCanvas.adaptedKey}>
      <ShareDialogProvider>
        <PanelAskProvider openPanelAsk={openPanelAsk}>
          <SaveStateContext.Provider value={saveStateContextValue}>
            {/* HEL-1575: mounted around the whole shell (it was only around the palette cluster) so the tab bar's
          "+" and "Search, jump, or ask" box can open the palette. */}
            <CommandPaletteProvider>
              {/* F-089: first focusable element on every load, targeting the real
          <main> landmark below (F-088) so keyboard/screen-reader users can
          bypass the 11 chrome tab-stops that otherwise precede page content. */}
              <a href="#app-main-content" className="app-skip-link">
                Skip to content
              </a>
              <div className={shellClassName} style={shellStyle} {...dashboardCanvas.attributes}>
                {showRail && (
                  <AppRail
                    sectionHasList={listSection !== null}
                    listCollapsed={contextListLayout.collapsed}
                    onExpandList={() => contextListLayout.setCollapsed(false)}
                  />
                )}
                {showList && listSection !== null && (
                  <ContextList
                    layout={contextListLayout}
                    heading={listSection.heading}
                    noun={listSection.noun}
                  >
                    <ContextListBody pickerId={pickerIdForPathname(location.pathname)} />
                  </ContextList>
                )}
                {showTabBar && <DashboardTabBar />}
                {usesDashboardMetaRow(location.pathname, isPhoneShell) ? (
                  <DashboardMetaRow
                    onOpenRefinement={() => setIsRefinementOpen(true)}
                    setDraftAppearance={setDraftAppearance}
                  />
                ) : (
                  <CommandBar
                    isMobileNavSheetOpen={isMobileNavSheetOpen}
                    // HEL-773 design.md D2 — the trigger now toggles: tapping it again
                    // while the sheet is open closes it, preserving the behavior
                    // today's full-viewport backdrop already provided.
                    onOpenMobileNavSheet={() => setIsMobileNavSheetOpen((wasOpen) => !wasOpen)}
                    onOpenRefinement={() => setIsRefinementOpen(true)}
                    onOpenQuickLauncher={() => setIsQuickLauncherOpen(true)}
                    setDraftAppearance={setDraftAppearance}
                  />
                )}

                {/* -- BODY (content; the rail and context list are grid siblings above) -- */}
                <div className="app-body">
                  {/* HEL-1715: a flow row above the page (never an overlay); renders nothing for a verified user. */}
                  <EmailVerificationBanner />
                  {/* F-088: the routed page content is the real <main> landmark now —
              <header>/<aside> are chrome, siblings of it, not its ancestors. */}
                  <main className="app-content" id="app-main-content">
                    {/* F-019: a real (visually-hidden) per-route <h1> — most pages
                render no heading at all today. Paired with the document.title
                effect above so both the visible tab and an accessibility tree
                agree on "where am I", off the same label. */}
                    <h1 className="app-content__sr-heading">
                      {onDashboardView
                        ? selectedDashboardName === "No dashboard selected"
                          ? pickerSelection.heading
                          : `${pickerSelection.heading}: ${selectedDashboardName}`
                        : pickerSelection.activeItemName !== null
                          ? `${pickerSelection.heading}: ${pickerSelection.activeItemName}`
                          : pickerSelection.heading}
                    </h1>
                    <ErrorBoundary resetKey={`${location.pathname}:${selectedDashboardId ?? ""}`}>
                      {/* The dashboard content is the active tab's panel (`display: contents`: no layout box). The
                  wrapper is always rendered so toggling the tab bar never remounts the page. */}
                      <div
                        className="app-tabpanel"
                        {...(showTabBar && activeTabId !== null
                          ? {
                              role: "tabpanel",
                              id: DASHBOARD_TABPANEL_ID,
                              "aria-labelledby": dashboardTabDomId(activeTabId),
                            }
                          : {})}
                      >
                        <DashboardAppearancePreviewContext.Provider value={draftAppearance}>
                          <Outlet />
                        </DashboardAppearancePreviewContext.Provider>
                      </div>
                    </ErrorBoundary>
                  </main>
                </div>

                <MobileShell
                  isMobileNavSheetOpen={isMobileNavSheetOpen}
                  onClose={() => setIsMobileNavSheetOpen(false)}
                />
              </div>
              {/* F-045: mounted at the shell level (like RefinementDialog/
          QuickLauncherOverlay below) so the sidebar's pipelines "+" works from
          any route, not just the pipelines list — previously it only set
          `createModalOpen` in Redux with nothing mounted to read it outside
          `/pipelines`, so the modal silently opened later, on whatever route
          the user next visited `/pipelines` from. Skipped only on the exact
          list route, which already mounts its own instance (unchanged, not
          our file) — mounting both there would double the dialog. */}
              {location.pathname !== "/pipelines" && pipelines.createModalOpen && (
                <CreatePipelineModal onClose={() => dispatch(setCreatePipelineModalOpen(false))} />
              )}
              {/* HEL-516 design.md D1/D3 — mounted at the shell exactly like `CreatePipelineModal`
          above, skipped ONLY on the exact route `/sources` (which mounts its own instance —
          `/sources/:id` is a sibling route, NOT a child, so it DOES get this mount). Without
          this, "Add source" from the palette would silently no-op on every other route. */}
              {location.pathname !== "/sources" && addSourceModalOpen && (
                <AddSourceModal onClose={() => dispatch(setAddSourceModalOpen(false))} />
              )}
              {/* HEL-516 design.md D1/D3/D3b — mounted at the shell, skipped ONLY on the exact route
          `/` (which mounts its own instance via `PanelList`). Gated on `selectedDashboardId`
          because `OutputPicker`'s `dashboardId` prop is required (mirrors
          `RefinementDialog`'s gate just below), and additionally withheld until
          `currentDashboardPanelsReady` so `currentDashboardPanels` is never stale/wrong (D3b) —
          never pass `[]`. */}
              {!onDashboardView &&
                panels.panelCreationModalOpen &&
                selectedDashboardId !== null &&
                currentDashboardPanelsReady && (
                  <OutputPicker
                    dashboardId={selectedDashboardId}
                    currentDashboardPanels={panels.items}
                    onClose={() => dispatch(setPanelCreationModalOpen(false))}
                  />
                )}
              {/* HEL-411 design.md D6 — gated on selectedDashboardId !== null: RefinementDialog's
          dashboardId prop is required (the dialog always targets the currently-open dashboard,
          never a user-typed id), so it's simply not mounted when nothing is selected. HEL-2032: the
          ask's presentation (the shared BottomSheet), kept mounted while closed so the thread survives. */}
              {selectedDashboardId !== null && (
                <RefinementDialog
                  open={isRefinementOpen}
                  onClose={() => setIsRefinementOpen(false)}
                  dashboardId={selectedDashboardId}
                />
              )}
              {/* HEL-2031 -- "Ask about this panel", mounted beside the refinement dialog; only for the selected dashboard. */}
              {selectedDashboardId !== null &&
                ask.dashboardId === selectedDashboardId &&
                ask.panelId !== null && (
                  <AskDrawer
                    open={ask.open}
                    onClose={closeAsk}
                    dashboardId={ask.dashboardId}
                    panelId={ask.panelId}
                    restoreFocusSelector={ask.restoreFocusSelector}
                  />
                )}
              {/* HEL-665 design.md D7 — unconditional (unlike RefinementDialog above): the
          quick-launcher has no per-route/per-dashboard dependency, matching its trigger button's
          own unconditional visibility. */}
              <QuickLauncherOverlay
                open={isQuickLauncherOpen}
                onClose={() => setIsQuickLauncherOpen(false)}
              />
              {/* HEL-496 — command palette shell + registry. Provider is scoped to this cluster (nothing
          else in AppShell consumes the registry directly); GlobalCommandShortcuts owns Cmd/Ctrl+K
          (palette) and Cmd/Ctrl+J (quick-launcher, moved off K per the
          `palette-takes-k-launcher-moves` resolution), BuiltInCommandActions seeds navigation/
          theme/"Open assistant" actions. */}
              {/* HEL-519 design.md D2 — records arrivals at `/sources/:id`/`/pipelines/:id`.
          Unconditional, matching `QuickLauncherOverlay`'s own always-mounted precedent above;
          it observes the route itself, not any palette/picker interaction, so it fires
          identically for a pasted URL, a bookmark, or browser back/forward. */}
              <RecentVisitsRouteObserver />
              <HelpOverlayHost>
                <GlobalCommandShortcuts onOpenQuickLauncher={() => setIsQuickLauncherOpen(true)} />
                <BuiltInCommandActions onOpenQuickLauncher={() => setIsQuickLauncherOpen(true)} />
                <CreateCommandActions />
                <CommandPalette />
              </HelpOverlayHost>
              {/* HEL-590 (evaluation-1.md CR4) — mounted at shell level, a sibling of AppRail/MobileShell
          above, not nested inside the context list (which is not rendered at phone widths
          or while collapsed, and would hide this dialog's entire subtree, including the native <dialog>'s
          own top-layer promotion, along with it). */}
              <ShareDialogHost />
            </CommandPaletteProvider>
          </SaveStateContext.Provider>
        </PanelAskProvider>
      </ShareDialogProvider>
    </DashboardAdaptedContext.Provider>
  );
}

// HEL-590 (evaluation-2.md non-blocking suggestion) -- matches the public share-link viewer route
// mounted in `AppRoutes.tsx` (`/dashboards/:dashboardId/panels`). Kept as a single shared regex so
// the two call sites (here and the skip check below) can never drift apart.
const PUBLIC_DASHBOARD_VIEWER_PATH = /^\/dashboards\/[^/]+\/panels$/;

export function App() {
  const dispatch = useAppDispatch();
  const authStatus = useAppSelector((state) => state.auth.status);
  const location = useLocation();

  // F-207: gated on "idle" (mirroring `fetchPipelines`'s gate elsewhere in
  // this file) so React StrictMode's dev-only double-invoke of this effect
  // doesn't fire a second, redundant `GET /api/auth/me` — the first dispatch
  // already flips `status` off "idle" before the second invocation runs.
  // HEL-590: also skipped on the public share-link viewer route -- every anonymous visitor there
  // otherwise triggers a `GET /api/auth/me` that always 401s. Harmless (identical for every
  // visitor, so not an existence/state oracle) but unnecessary; a signed-in user who navigates
  // there directly still has `authStatus` already resolved from elsewhere in the app, so this
  // never leaves a genuinely authenticated session unresolved.
  // HEL-1620: that status gate does NOT stop StrictMode's double-invoke -- both runs close over the same
  // "idle" `authStatus` -- so every dev-build page load sent two identical GET /api/auth/me. A ref survives
  // the simulated remount (the pattern OAuthCallbackPage's `calledRef` uses), so it dedupes only that.
  const rehydrateDispatchedRef = useRef(false);
  useEffect(() => {
    if (
      authStatus === "idle" &&
      !rehydrateDispatchedRef.current &&
      !PUBLIC_DASHBOARD_VIEWER_PATH.test(location.pathname)
    ) {
      rehydrateDispatchedRef.current = true;
      void dispatch(rehydrateAuth());
    }
  }, [dispatch, authStatus, location.pathname]);

  return (
    <>
      <ToastViewport />
      <AppRoutes />
    </>
  );
}

/** HEL-590 (evaluation-1.md CR4) — reads the shell-level `ShareDialogContext` and renders
 *  `DashboardShareDialog` here, at `AppShell`'s own top level (see the mount site above). Split
 *  into its own component (rather than inlined in `AppShell`) purely so `useShareDialog()` doesn't
 *  add a re-render dependency to the much larger `AppShell` component for every open/close. */
function ShareDialogHost() {
  const { target, close } = useShareDialog();
  // HEL-590 (evaluation-2.md CR-E): stays MOUNTED across close, transitioning `open: true -> false`
  // instead of unmounting -- `Modal`'s focus-restore effect only runs on that `[open]` transition
  // (see `Modal.tsx`), so unmounting (the previous `if (target === null) return null` shape)
  // skipped it entirely and left focus on `<body>`. `lastTarget` retains the most recent non-null
  // target so `DashboardShareDialog` always has real `dashboardId`/`dashboardName` props to render
  // (harmless once `open={false}`, since Modal's own `dialog.close()` hides it either way).
  const [lastTarget, setLastTarget] = useState<{
    dashboardId: string;
    dashboardName: string;
  } | null>(null);
  // React's documented "adjusting state during render" pattern (not an effect, so this commits in
  // the SAME render as `target` becoming non-null -- no one-render flash of stale/absent props).
  if (target !== null && target !== lastTarget) {
    setLastTarget(target);
  }
  if (lastTarget === null) return null;
  return (
    <DashboardShareDialog
      dashboardId={lastTarget.dashboardId}
      dashboardName={lastTarget.dashboardName}
      open={target !== null}
      onClose={close}
    />
  );
}

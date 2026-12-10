// Read-only single-column panel stack rendered below the grid's `sm`
// container-width boundary (768px, `panelGridConfig.breakpoints.sm`).
//
// Structurally incapable of persisting layout (hazard §4.1 of
// notes/mobile-pwa-handoff.md, the binding spec): this file never imports
// `useLayoutSave` and holds no dispatch path to `updateDashboardLayout` or
// `setLayoutPending`. Do not add either import here — see `PanelGrid.tsx`'s
// class doc for why that guarantee matters.
//
// HEL-304: panel title/appearance edits made in `PanelDetailModal` here DO
// persist — they stage into `pendingPanelUpdates` and are flushed by
// `usePanelUpdatesFlush`, which `PanelGrid` mounts at every width. That flush
// path issues only panel-batch writes, never a dashboard-layout PATCH.
//
// Panels are ordered by the resolved `xs` layout (`y` then `x`,
// `orderPanelsForMobileStack`). Heights come from `mobilePanelHeights`
// (per-kind policy) — never the desktop `h × rowHeight` formula (W4.2/W4.3).

import {
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type MouseEvent,
} from "react";

import { resolveDashboardLayout } from "../../../dashboards/state/dashboardLayout";
import { useTheme } from "../../../../theme/ThemeProvider";
import { useIsPhoneShell } from "../../../../app/shell/useIsPhoneShell";
import { usePullToRefresh } from "../../../../shared/motion/usePullToRefresh";
import { entranceClassProps, useKeyedEntrance } from "../../../../shared/motion/useKeyedEntrance";
import { getOutputId, isOutputRemoved } from "../../state/panelNarrowing";
import { useInsightChrome } from "../../insight/insightChromeStore";
import { usePanelData } from "../../hooks/usePanelData";
import { usePanelReadScope } from "../../state/panelReadScope";
import { refreshPanelStatusNow } from "../../state/panelStatusStore";
import { useOutputRetention } from "../../hooks/useOutputRetention";
import type { DashboardLayout } from "../../../dashboards/types/dashboard";
import type { Panel } from "../../types/panel";
import { getPanelCardStyle } from "../PanelCard";
import { PanelCardBody } from "../PanelCardBody";
import { PanelProvenance } from "../../provenance/PanelProvenance";
import { PanelDetailModal } from "../detailModal/PanelDetailModal";
import { RemovedPanelStackItem } from "../removed/RemovedPanelStackItem";
import { PullRefreshIndicator } from "./PullRefreshIndicator";
import {
  PullRefreshContext,
  PullRefreshRegistry,
  usePullRefreshRegistration,
} from "./pullRefreshRegistry";
import { computeMobilePanelHeight, resolveStackContentWidth } from "./mobilePanelHeights";
import { orderPanelsForMobileStack } from "./panelGridConfig";
import { getOutputMetaCached } from "../../state/outputMetaCache";
import { computeStoryGroups, storyStackEntries, type StoryStackEntry } from "./story/storyGroups";
import { useStoryRoles } from "./story/StoryLayout";
import { StoryStackCard } from "./story/StoryStackCard";
import { isStoryPanelsEnabled, readStoryArrangement } from "./story/storyPrefs";
import "./PanelGrid.css";
import "./MobilePanelStack.css";

// HEL-579 design.md Decision 1: `PanelCardBody` no longer calls `usePanelData`
// itself -- its nearest common ancestor must, exactly once per panel, and
// pass the result down as individual props. `MobilePanelStack` is a SECOND
// top-level caller of `PanelCardBody` alongside `PanelCard` (the desktop
// grid never renders through this component and vice versa), and its own
// render function maps over an array, where a hook cannot legally be called
// per-iteration -- so each stack item needs its own component boundary to
// own that one `usePanelData(panel)` call, mirroring what `PanelCard` does
// for the desktop grid. This stack is read-only (no header actions), so no
// Refresh control renders here -- only the data-fetch wiring is threaded
// through.
function MobileStackPanelBody({ panel, compact }: { panel: Panel; compact?: boolean }) {
  const outputId = getOutputId(panel);
  // HEL-1392 design.md D1/D2 -- see `PanelCard`, the desktop twin of this.
  useOutputRetention(outputId);
  const mountOwnership = useRef(false);
  const panelData = usePanelData(panel, [], null, { mountOwnership });
  // HEL-1656: only output-bound panels join the pull-to-refresh fan-out; every other kind has nothing to re-request.
  // HEL-1744: an insight panel's refresh re-reads its stored insight (published by its body), not its rows.
  const insightChrome = useInsightChrome(outputId);
  // HEL-1786 D3: in `panel` scope (a dashboard the caller does not own) a pull or the "Refresh dashboard" button also reads
  // the dashboard panel-status at once (one in-flight read however many panels ask), so the freshness line and the badge
  // update with the rows instead of waiting for the next poll. It is a per-panel route read, never an Output or pipeline route.
  const scope = usePanelReadScope(panel);
  const statusDashboardId = scope.kind === "panel" ? scope.dashboardId : null;
  const rowsRefresh = insightChrome ? insightChrome.refetch : panelData.queueRefresh;
  const pullRefresh = useCallback(() => {
    if (statusDashboardId !== null) refreshPanelStatusNow(statusDashboardId);
    rowsRefresh();
  }, [statusDashboardId, rowsRefresh]);
  usePullRefreshRegistration(
    panel.id,
    outputId !== null,
    pullRefresh,
    panelData.isRefreshing === true,
  );
  // evaluation-1.md CR1/CR2 (cycle 2) — this component does NOT need its own
  // `useOutputMeta` fetch for cross-filtering: an earlier version of this
  // ticket added one here specifically to resolve the Output for
  // `useCrossFilteredPanelData`, which created a SECOND, independent fetch
  // of the same Output racing against `OutputPanelContent`'s own pre-existing
  // one (nested inside `PanelContent` below) — probe-confirmed live as a
  // transient window, right after a desktop-grid/mobile-stack breakpoint
  // remount, where the dashboard's cross-filter was active but this
  // component's OWN fetch hadn't yet resolved, so a Table-kind sibling
  // panel's rows rendered briefly UNFILTERED. The cross-filter is now
  // applied entirely inside `OutputPanelContent`, using the Output it
  // already resolves for kind-dispatch — this component passes `rawRows`/
  // `headers` straight through, unfiltered, exactly as it did before this
  // ticket.
  return (
    <PanelCardBody
      panel={panel}
      frozen={false}
      compact={compact}
      outputId={outputId}
      data={panelData.data}
      rawRows={panelData.rawRows}
      headers={panelData.headers}
      isLoading={panelData.isLoading}
      error={panelData.error}
      errorKind={panelData.errorKind}
      noData={panelData.noData}
      neverMaterialized={panelData.neverMaterialized}
      rowsTruncated={panelData.rowsTruncated}
      refresh={panelData.refresh}
      mountOwnership={mountOwnership}
    />
  );
}

interface MobilePanelStackProps {
  panels: Panel[];
  layout: DashboardLayout;
  /** Measured grid-container width — the same value that gates this
   *  component's mount — reused so every stack item shares one width read
   *  instead of each re-measuring independently. */
  containerWidth: number;
  /** HEL-1584 D4: stagger the panels in on this mount (a cold network load). Panels added later pop in once either way. */
  playEntrance?: boolean;
}

/** POC: the Output kind already in the shared meta cache (story member ordering only; never fetches). */
function cachedOutputKind(panel: Panel): string | undefined {
  const outputId = getOutputId(panel);
  return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
}

/** POC (story panels): the stack's panel order with each story (adjacent same-title panels in the xs layout the stack
 *  orders by) merged into one entry. Flag off: one entry per panel, exactly the stack as before. A removed Output panel
 *  never joins a story (it keeps its own hook-free item). */
function useStackEntries(
  orderedPanels: Panel[],
  xsLayout: DashboardLayout["xs"],
): StoryStackEntry[] {
  const enabled = isStoryPanelsEnabled();
  return useMemo(() => {
    const groups = enabled
      ? computeStoryGroups(
          orderedPanels.filter((panel) => !isOutputRemoved(panel)),
          xsLayout,
          cachedOutputKind,
        )
      : [];
    return storyStackEntries(orderedPanels, groups);
  }, [enabled, orderedPanels, xsLayout]);
}

/** POC: one story in the phone stack. Each member mounts the stack's own per-panel body (its data, pull-to-refresh
 *  registration), keeps its provenance trigger, and a tap on it opens THAT member's detail view, as a single card does.
 *  The arrangement is the viewer's stored desktop choice, read only (no menu on the phone). */
function MobileStoryItem({
  entry,
  theme,
  className,
  style,
  onMemberActivate,
}: {
  entry: Extract<StoryStackEntry, { kind: "story" }>;
  theme: "dark" | "light";
  className: string;
  style: CSSProperties | undefined;
  onMemberActivate: (panelId: string, e: MouseEvent<HTMLElement>) => void;
}) {
  const { group, members } = entry;
  const roles = useStoryRoles(members);
  const arrangement = readStoryArrangement(members[0].dashboardId, group.normalizedTitle);
  return (
    <StoryStackCard
      group={group}
      members={members}
      roles={roles}
      arrangement={arrangement}
      theme={theme}
      className={className}
      style={style}
      renderBody={(panel) => <MobileStackPanelBody panel={panel} compact />}
      renderMemberActions={(panel) =>
        getOutputId(panel) !== null ? <PanelProvenance panel={panel} /> : null
      }
      onMemberActivate={onMemberActivate}
    />
  );
}

export function MobilePanelStack({
  panels,
  layout,
  containerWidth,
  playEntrance = false,
}: MobilePanelStackProps) {
  const { theme } = useTheme();
  const [detailPanelId, setDetailPanelId] = useState<string | null>(null);
  // HEL-1584 D8: the tapped card's rectangle, which the detail modal grows out of under Full.
  const [detailOrigin, setDetailOrigin] = useState<DOMRectReadOnly | null>(null);

  const resolvedLayout = useMemo(() => resolveDashboardLayout(panels, layout), [layout, panels]);
  const orderedPanels = useMemo(
    () => orderPanelsForMobileStack(panels, resolvedLayout.xs),
    [panels, resolvedLayout],
  );
  const contentWidth = useMemo(() => resolveStackContentWidth(containerWidth), [containerWidth]);
  // HEL-1584 D4: the stack is a flow list with no inline transform of its own, so the entrance classes go straight on each
  // item (the grid's wrapper attributes are for react-grid-layout only). Reading order is the stack order.
  const entries = useStackEntries(orderedPanels, resolvedLayout.xs);
  const orderedIds = useMemo(() => entries.map((entry) => entry.key), [entries]);
  const { entranceOf } = useKeyedEntrance(orderedIds, { playInitial: playEntrance, later: "pop" });

  const heightByPanelId = useMemo(() => {
    const layoutById = new Map(resolvedLayout.xs.map((item) => [item.panelId, item]));
    const map = new Map<string, ReturnType<typeof computeMobilePanelHeight>>();
    for (const panel of orderedPanels) {
      const h = layoutById.get(panel.id)?.h ?? 0;
      map.set(panel.id, computeMobilePanelHeight(panel.type, h, contentWidth));
    }
    return map;
  }, [orderedPanels, resolvedLayout, contentWidth]);

  // Mirrors DesktopPanelGrid's `handleCardClick`: tapping a nested
  // interactive element (the table's "Load more" button, an image link,
  // etc.) must not also open the detail modal.
  const handleItemClick = useCallback((panelId: string, e: MouseEvent<HTMLElement>) => {
    if ((e.target as Element).closest("button, input, a")) return;
    setDetailOrigin(e.currentTarget.getBoundingClientRect());
    setDetailPanelId(panelId);
  }, []);

  const detailPanel = detailPanelId !== null ? panels.find((p) => p.id === detailPanelId) : null;

  // HEL-1656 pull-to-refresh: the registry fans one pull out to each output-bound panel's own refresh and reports when
  // they have all settled.
  // HEL-1681: with a `PhoneDashboardRefreshProvider` above (PanelList mounts one) the registry is the dashboard's, shared
  // with the refreshed line's button, and is disposed by the provider. With none above (unit tests, any other mount) the
  // stack creates and disposes its own, exactly as before.
  const sharedRegistry = useContext(PullRefreshContext);
  const [ownRegistry] = useState(() => new PullRefreshRegistry());
  const registry = sharedRegistry ?? ownRegistry;
  const [busy, setBusy] = useState(registry.busy);
  // The pull indicator belongs to pull-started rounds; a button round shows its busy cue on the button only (D4).
  const [pullRound, setPullRound] = useState(registry.source === "pull");
  const [announcement, setAnnouncement] = useState("");
  const [wrapperEl, setWrapperEl] = useState<HTMLDivElement | null>(null);
  const [stackEl, setStackEl] = useState<HTMLDivElement | null>(null);
  useEffect(() => {
    const unsubscribe = registry.subscribe((next) => {
      if (next) setPullRound(registry.source === "pull");
      setBusy(next);
      setAnnouncement(next ? "Refreshing" : "Refreshed");
    });
    return () => {
      unsubscribe();
      if (registry === ownRegistry) ownRegistry.dispose();
    };
  }, [registry, ownRegistry]);
  const handleRefresh = useCallback(() => registry.start("pull"), [registry]);
  const isPhoneShell = useIsPhoneShell();
  const pull = usePullToRefresh({
    root: stackEl,
    target: stackEl,
    wrapper: wrapperEl,
    onRefresh: handleRefresh,
    enabled: isPhoneShell,
    busy,
  });
  return (
    <PullRefreshContext.Provider value={registry}>
      <div className="mobile-panel-pull" ref={setWrapperEl}>
        <div className="mobile-panel-stack" ref={setStackEl}>
          {pull.active || (busy && pullRound) ? (
            <PullRefreshIndicator
              phase={pull.phase}
              busy={busy && pullRound}
              follows={pull.follows}
            />
          ) : null}
          {entries.map((entry) => {
            if (entry.kind === "story") {
              const storyEntrance = entranceClassProps(entranceOf(entry.key), { emphasized: true });
              return (
                <MobileStoryItem
                  key={entry.key}
                  entry={entry}
                  theme={theme}
                  className={`mobile-panel-stack__item${storyEntrance.className ? ` ${storyEntrance.className}` : ""}`}
                  style={storyEntrance.style}
                  onMemberActivate={handleItemClick}
                />
              );
            }
            const { panel } = entry;
            if (panel.type === "divider") {
              // W4.3: "no card chrome at all" — bare hairline, no header, no tap
              // target (a divider has no meaningful "details" to view).
              //
              // A stored `vertical` orientation is meaningless in a
              // single-column stack: `DividerPanel` sets an *inline*
              // `style={{ height: "100%" }}` for vertical dividers, which
              // resolves to 0px against the stack's auto-height flex item and
              // cannot be won back by any CSS override. Force horizontal here
              // instead of passing the panel's stored orientation straight
              // through — the intrinsic hairline W4.3 calls for.
              const stackPanel =
                panel.config.orientation === "vertical"
                  ? { ...panel, config: { ...panel.config, orientation: "horizontal" } }
                  : panel;
              const dividerEntrance = entranceClassProps(entranceOf(panel.id), {
                emphasized: true,
              });
              return (
                <div
                  key={panel.id}
                  className={`mobile-panel-stack__item mobile-panel-stack__item--divider${dividerEntrance.className ? ` ${dividerEntrance.className}` : ""}`}
                  style={dividerEntrance.style}
                >
                  <MobileStackPanelBody panel={stackPanel} />
                </div>
              );
            }

            const heightPolicy = heightByPanelId.get(panel.id);
            const entrance = entranceClassProps(entranceOf(panel.id), { emphasized: true });
            const style: CSSProperties = {
              ...getPanelCardStyle(panel.appearance, theme),
              ...entrance.style,
              ...(heightPolicy?.height != null
                ? ({ "--mobile-panel-height": `${heightPolicy.height}px` } as CSSProperties)
                : {}),
            };

            // HEL-1863: chosen here, above `MobileStackPanelBody` (which owns `usePanelData`): a removed Output panel
            // mounts a hook-free item that requests nothing and never opens the detail modal.
            if (isOutputRemoved(panel)) {
              return (
                <RemovedPanelStackItem
                  key={panel.id}
                  panel={panel}
                  className={`panel-grid-card mobile-panel-stack__item mobile-panel-stack__item--${panel.type}${entrance.className ? ` ${entrance.className}` : ""}`}
                  style={style}
                />
              );
            }

            return (
              <article
                key={panel.id}
                className={`panel-grid-card mobile-panel-stack__item mobile-panel-stack__item--${panel.type}${entrance.className ? ` ${entrance.className}` : ""}`}
                style={style}
                onClick={(e) => handleItemClick(panel.id, e)}
              >
                <div className="mobile-panel-stack__header mobile-panel-stack__header--with-actions">
                  <h3 className="panel-grid-card__title">{panel.title}</h3>
                  {/* HEL-1207 A1: the stack has no footer, so provenance sits beside the title. */}
                  <PanelProvenance panel={panel} />
                </div>
                <MobileStackPanelBody panel={panel} compact />
              </article>
            );
          })}
          {detailPanel ? (
            // HEL-307: key by panel id so a direct switch between panels remounts
            // the modal subtree, re-seeding every `useState(initial*)` form field
            // from the target panel (see DesktopPanelGrid for the full rationale).
            <PanelDetailModal
              key={detailPanel.id}
              panel={detailPanel}
              onClose={() => setDetailPanelId(null)}
              expandFrom={detailOrigin}
            />
          ) : null}
        </div>
        <div className="sr-only mobile-panel-pull__status" role="status" aria-live="polite">
          {announcement}
        </div>
      </div>
    </PullRefreshContext.Provider>
  );
}

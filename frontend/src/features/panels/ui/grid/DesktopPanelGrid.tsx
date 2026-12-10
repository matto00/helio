// The React Grid Layout grid — drag/resize/edit, layout persistence, and the
// ≥768px (`panelGridConfig.breakpoints.sm`) presentation.
//
// HEL-301 / HEL-304: extracted from `PanelGrid.tsx`, which measures the
// container, branches between this component and `MobilePanelStack`, and owns
// the width-independent panel-update flush (`usePanelUpdatesFlush`). Layout
// persistence lives in `useLayoutSave` (the layout half of the former
// `usePanelGridSave`) and is called *only* here — `MobilePanelStack` never
// imports it — so there is no code path capable of dispatching
// `updateDashboardLayout` / `setLayoutPending` below the `sm` boundary
// (hazard §4.1 of notes/mobile-pwa-handoff.md). `useLayoutSave` registers its
// `persistLayout` into the parent flush slot on mount and clears it on
// unmount, so crossing below the boundary leaves no layout-write path. Do not
// add a call to `useLayoutSave` (or anything that dispatches
// `updateDashboardLayout` / `setLayoutPending`) outside this file without
// re-reading that hazard section first.
//
// HEL-306: because this component fully unmounts when the width drops below the
// `sm` boundary (or on a dashboard switch — `PanelList.tsx` keys `<PanelGrid>`
// by `selectedDashboardId`, a true remount), `useLayoutSave` also flushes any
// staged-but-unpersisted layout change in its unmount cleanup, so a
// desktop-staged drag/resize is not dropped by the shell swap. This stays
// inside the desktop-only hook and runs on desktop-staged data only, so the
// HEL-301 structural guarantee is unchanged.

import "react-grid-layout/css/styles.css";
import "react-resizable/css/styles.css";

import { useCallback, useEffect, useMemo, type CSSProperties } from "react";
import { Responsive } from "react-grid-layout";

import { createScaledStrategy, getBreakpointFromWidth, noCompactor } from "react-grid-layout/core";

const noCompactorPreventCollision = { ...noCompactor, preventCollision: true };

import { resolveDashboardLayout } from "../../../dashboards/state/dashboardLayout";
import { useTheme } from "../../../../theme/ThemeProvider";
import type { DashboardLayout } from "../../../dashboards/types/dashboard";
import type { Panel } from "../../types/panel";
import { gridPanels } from "../../state/gridPanels";
import { useAppDispatch, useAppSelector } from "../../../../hooks/reduxHooks";
import {
  selectIsEditingLayout,
  setDesktopGridDashboardId,
  setEditingLayoutDashboardId,
} from "../../../layout/state/layoutHistorySlice";
import { useCanEditPanels } from "../../../dashboards/state/dashboardAccessContext";
import { useLayoutSave } from "../../hooks/useLayoutSave";
import type { LayoutFlush } from "../../hooks/usePanelUpdatesFlush";
import { PanelDetailModal } from "../detailModal/PanelDetailModal";
import { PanelCard } from "../PanelCard";
import { RemovedPanelCard } from "../removed/RemovedPanelCard";
import { isOutputRemoved } from "../../state/panelNarrowing";
import { useDensity } from "../../../../theme/ThemeProvider";
import { useKeyedEntrance } from "../../../../shared/motion/useKeyedEntrance";
import {
  createLayouts,
  gridMetrics,
  panelGridConfig,
  panelMinRows,
  rglBreakpoints,
} from "./panelGridConfig";
import "./PanelGrid.css";
import { useCommitFlag } from "./useCommitFlag";
import { useGridLayoutInteraction } from "./useGridLayoutInteraction";
import { usePanelDetailState } from "./usePanelDetailState";
import { usePanelTitleEditing } from "./usePanelTitleEditing";
import { useProcessedWidth } from "./useProcessedWidth";
import { StoryPanelCard } from "./story/StoryPanelCard";
import { useStoryLayout } from "./story/useStoryLayout";

// POC story panels: RGL's layout echo of the derived (composite) layout must never reach the save path.
const ignoreLayoutChange = () => {};

interface DesktopPanelGridProps {
  dashboardId: string;
  layout: DashboardLayout;
  /** HEL-1457: the store's `layoutVersion` paired with `layout`; see `useLayoutSave`. */
  layoutVersion?: number;
  panels: Panel[];
  zoomLevel: number;
  /** Grid container width, measured by the parent `PanelGrid`. */
  width: number;
  /** Registers this grid's layout-flush into the parent's width-independent
   *  flush slot (`usePanelUpdatesFlush`). Cleared automatically on unmount. */
  registerLayoutFlush: (fn: LayoutFlush) => void;
  /** HEL-1584 D4: stagger the panels in on this mount (a cold network load). Panels added later pop in once either way. */
  playEntrance?: boolean;
}

export function DesktopPanelGrid({
  dashboardId,
  layout,
  layoutVersion,
  panels,
  zoomLevel,
  width,
  registerLayoutFlush,
  playEntrance = false,
}: DesktopPanelGridProps) {
  // HEL-651: gate the auto-close effect (in `usePanelDetailState`) on the panels-list load state,
  // not just `panels` itself — `fetchPanels.rejected` empties `items` on a
  // *transient refetch failure*, indistinguishable from a real deletion by
  // list contents alone. See design.md's Decision (design-gate round 2).
  const panelsStatus = useAppSelector((state) => state.panels.status);
  const { theme } = useTheme();
  // HEL-1576: panels move and resize only while layout edit mode is on (the meta row's Edit layout toggle).
  // HEL-1773: and only for a caller who may edit the dashboard (a viewer's grid never moves, whatever the store says).
  const canEditPanels = useCanEditPanels();
  const isEditingLayoutState = useAppSelector(selectIsEditingLayout(dashboardId));
  const isEditingLayout = canEditPanels && isEditingLayoutState;
  // Tells the meta row a movable grid is on screen (below the `sm` boundary the read-only stack renders
  // instead, so Edit layout and Tidy layout are not offered there).
  const dispatch = useAppDispatch();
  useEffect(() => {
    dispatch(setDesktopGridDashboardId(dashboardId));
    return () => {
      dispatch(setDesktopGridDashboardId(null));
      // Leaving the movable grid (a dashboard switch, or the width dropping below `sm`) ends edit mode.
      dispatch(setEditingLayoutDashboardId(null));
    };
  }, [dispatch, dashboardId]);
  // HEL-1418: hook DECLARATION ORDER is load-bearing (effects run, and clean up, in declaration
  // order): title editing, detail state, the commit flag (its cleanup stays before
  // `useLayoutSave`'s unmount flush), `useLayoutSave`, then the hooks that consume its outputs as
  // plain arguments.
  const title = usePanelTitleEditing();
  const detail = usePanelDetailState(panels, panelsStatus, title.beginTitleEdit);
  // positionStrategy with createScaledStrategy(zoomLevel) corrects drag and resize coordinate
  // offsets that arise when a CSS scale() transform is applied to the grid's ancestor element.
  // react-grid-layout@2.2.2 exposes positionStrategy as the modern replacement for the legacy
  // transformScale prop; createScaledStrategy() is the built-in factory for scale-aware
  // coordinate remapping.
  //
  // Important: createScaledStrategy returns the dragged item's *viewport-absolute*
  // position as the drag baseline (clientRect.left / scale), but RGL's pointer-move
  // handler adds the cursor delta directly to that baseline as if it were
  // *parent-relative*. The default code path correctly subtracts the parent rect.
  // Using the scaled strategy at zoom=1 therefore introduces a constant jump of
  // parentRect.left/top on drag start. Fall back to the default strategy whenever
  // there is no actual scale to correct for.
  const scaledPositionStrategy = useMemo(
    () => (zoomLevel === 1 ? undefined : createScaledStrategy(zoomLevel)),
    [zoomLevel],
  );
  // HEL-2028 D4: a stored group's members are not grid items, so layout resolution, save and repair see `gridList`.
  const gridList = useMemo(() => gridPanels(panels), [panels]);
  const resolvedLayout = useMemo(
    () => resolveDashboardLayout(gridList, layout),
    [layout, gridList],
  );
  const layouts = useMemo(() => {
    const byId = new Map(panels.map((panel) => [panel.id, panel]));
    return createLayouts(resolvedLayout, (panelId, h) => panelMinRows(byId.get(panelId), h));
  }, [resolvedLayout, panels]);
  // HEL-1576: at the 12px gutter a minimum-height (4-row) card is 244px, 18px shorter than at the old 18px
  // gutter, and the chart canvas floors (HEL-1398/1444) are measured on that card. Cards at the minimum
  // height get a tighter vertical rhythm (see `PanelGrid.css`, `data-short-card`) so the floors still hold.
  const shortCardIds = useMemo(() => {
    const bp = getBreakpointFromWidth(rglBreakpoints, width) as keyof DashboardLayout;
    return new Set(
      resolvedLayout[bp]
        .filter((item) => item.h <= panelGridConfig.itemHeights.min)
        .map((item) => item.panelId),
    );
  }, [resolvedLayout, width]);

  // HEL-1584 D4: panel ids in reading order (y, then x) at the active breakpoint. The keyed entrance staggers the first
  // population in that order and pops any panel added later. It yields attributes for the item wrapper below, never a
  // className: react-grid-layout forwards a child's className onto the positioned item, and an animated transform there
  // would override the item's inline translate.
  const entranceOrder = useMemo(() => {
    const bp = getBreakpointFromWidth(rglBreakpoints, width) as keyof DashboardLayout;
    const placed = [...resolvedLayout[bp]].sort((a, b) => a.y - b.y || a.x - b.x);
    const ids = placed.map((item) => item.panelId);
    const known = new Set(ids);
    return [...ids, ...panels.filter((panel) => !known.has(panel.id)).map((panel) => panel.id)];
  }, [resolvedLayout, width, panels]);
  const { entranceOf } = useKeyedEntrance(entranceOrder, {
    playInitial: playEntrance,
    later: "pop",
  });

  const { commitOnNextLayoutChangeRef, resizedIdRef, clearCommitFlag, armCommitFlag } =
    useCommitFlag();
  const { latestLayoutRef, markLayoutChanged, commitInteractionLayout } = useLayoutSave({
    dashboardId,
    layout,
    layoutVersion,
    panels: gridList,
    panelsLoaded: panelsStatus === "succeeded",
    registerLayoutFlush,
  });
  const interaction = useGridLayoutInteraction({
    dashboardId,
    layout,
    resolvedLayout,
    panels: gridList,
    width,
    latestLayoutRef,
    markLayoutChanged,
    commitInteractionLayout,
    commitOnNextLayoutChangeRef,
    resizedIdRef,
    clearCommitFlag,
    armCommitFlag,
  });
  // POC story panels (view mode only): same-titled adjacent panels render as one composite grid item.
  const story = useStoryLayout(panels, resolvedLayout, layouts, width, isEditingLayout);
  const { gridStyle, handleWidthChange } = useProcessedWidth(width);
  const metrics = gridMetrics(useDensity());
  // POC story panels, edit mode: a story is one block; what RGL reports is expanded back to the members' own integer
  // items here, so the save path, undo history and repair only ever see real panels.
  const { expandLayout } = story;
  const { handleLayoutChange } = interaction;
  const handleStoryEditLayoutChange = useCallback<typeof handleLayoutChange>(
    (current, all) =>
      handleLayoutChange(current === undefined ? current : expandLayout(current), all),
    [expandLayout, handleLayoutChange],
  );

  return (
    <>
      <Responsive
        className={isEditingLayout ? "panel-grid panel-grid--editing" : "panel-grid"}
        width={width}
        style={gridStyle}
        onWidthChange={handleWidthChange}
        layouts={story.layouts}
        breakpoints={rglBreakpoints}
        cols={panelGridConfig.cols}
        rowHeight={metrics.rowHeight}
        margin={metrics.margin}
        containerPadding={panelGridConfig.containerPadding}
        dragConfig={{ enabled: isEditingLayout, handle: ".panel-grid-card__handle" }}
        resizeConfig={{ enabled: isEditingLayout }}
        compactor={noCompactorPreventCollision}
        positionStrategy={scaledPositionStrategy}
        onDragStart={interaction.handleDragStart}
        onResizeStart={interaction.handleResizeStart}
        onDragStop={interaction.handleDragStop}
        onResizeStop={interaction.handleResizeStop}
        onLayoutChange={
          !story.active
            ? interaction.handleLayoutChange
            : story.editing
              ? handleStoryEditLayoutChange
              : ignoreLayoutChange
        }
      >
        {story.stories.map(({ group, members }) => (
          <div key={group.key}>
            <StoryPanelCard
              group={group}
              members={members}
              dashboardId={dashboardId}
              theme={theme}
              rowHeight={metrics.rowHeight}
              marginY={metrics.margin[1]}
              onHeight={story.reportHeight}
              editing={story.editing}
              onEditMember={detail.handleDetail}
            />
          </div>
        ))}
        {panels.map((panel) => {
          // A stored group with a live member is drawn by its story card above; one left with none is an ordinary card
          // (its renderer says it is empty), so it never vanishes from the grid.
          if (story.memberIds.has(panel.id)) return null;
          const isEditingTitle = title.editingTitleId === panel.id;
          const isConfirmingDelete = detail.confirmDeletePanelId === panel.id;
          const entrance = entranceOf(panel.id);
          return (
            <div
              key={panel.id}
              data-short-card={shortCardIds.has(panel.id) ? "" : undefined}
              data-entrance={entrance.phase ?? undefined}
              style={
                entrance.phase === "enter"
                  ? ({ "--motion-index": entrance.index } as CSSProperties)
                  : undefined
              }
            >
              {/* HEL-1863: chosen HERE, above every data hook (`PanelCard` owns them): a removed Output panel
                  mounts a hook-free card that requests nothing and never opens the detail view. */}
              {isOutputRemoved(panel) ? (
                <RemovedPanelCard
                  panel={panel}
                  theme={theme}
                  dashboardId={dashboardId}
                  isEditingTitle={isEditingTitle}
                  editingTitle={isEditingTitle ? title.editingTitle : ""}
                  editingTitleError={isEditingTitle ? title.editingTitleError : null}
                  isConfirmingDelete={isConfirmingDelete}
                  onMouseDown={detail.handleMouseDown}
                  onStartEdit={detail.handleStartEdit}
                  onTitleChange={title.handleTitleChange}
                  onTitleKeyDown={title.handleTitleKeyDown}
                  onTitleBlur={title.handleTitleBlur}
                  onRequestDelete={detail.handleRequestDelete}
                  onCancelDelete={detail.handleCancelDelete}
                />
              ) : (
                <PanelCard
                  panel={panel}
                  theme={theme}
                  isDragging={interaction.isDragging}
                  dashboardId={dashboardId}
                  isEditingTitle={isEditingTitle}
                  editingTitle={isEditingTitle ? title.editingTitle : ""}
                  editingTitleError={isEditingTitle ? title.editingTitleError : null}
                  isConfirmingDelete={isConfirmingDelete}
                  onMouseDown={detail.handleMouseDown}
                  onCardClick={detail.handleCardClick}
                  onStartEdit={detail.handleStartEdit}
                  onTitleChange={title.handleTitleChange}
                  onTitleKeyDown={title.handleTitleKeyDown}
                  onTitleBlur={title.handleTitleBlur}
                  onRequestDelete={detail.handleRequestDelete}
                  onCancelDelete={detail.handleCancelDelete}
                  onDetail={detail.handleDetail}
                />
              )}
            </div>
          );
        })}
      </Responsive>
      {detail.detailPanel ? (
        <PanelDetailModal
          // HEL-307: key by panel id so a direct switch between panels remounts
          // the modal subtree, re-seeding every `useState(initial*)` form field
          // from the target panel. Without it React reuses the instance and Save
          // could write the previous panel's staged values onto this one.
          key={detail.detailPanelId}
          panel={detail.detailPanel}
          onClose={detail.closeDetail}
          initialMode={detail.detailPanelMode}
          expandFrom={detail.detailOrigin}
        />
      ) : null}
    </>
  );
}

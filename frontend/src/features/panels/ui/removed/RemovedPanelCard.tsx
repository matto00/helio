import React, { useCallback, useMemo, useState } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { buildPanelSurface, resolvePanelTextColor } from "../../../../theme/appearance";
import { useDashboardRole } from "../../../dashboards/state/dashboardAccessContext";
import { deletePanel } from "../../state/panelsSlice";
import { OutputPicker } from "../OutputPicker";
import { PanelCardHeader } from "../PanelCardHeader";
import type { PanelCardProps } from "../PanelCard";
import { RemovedPanelState } from "./RemovedPanelState";
import "../PanelContent.css";
import "./RemovedPanelCard.css";

// HEL-1863: the desktop card of an Output panel marked `outputAccess: "removed"`. Chosen by `DesktopPanelGrid` INSTEAD of
// `PanelCard`, which owns the data hooks (usePanelData, useOutputRetention, usePanelStatus, ...) and so cannot host this
// branch. Nothing here reads the removed Output: no data hook, no `onCardClick`/`onDetail` (the detail view never opens),
// no fullscreen. Keeps the drag handle (`onMouseDown`) and the header; the owner's "Bind to another Output" mounts the
// swap picker directly, which lists the caller's OWN Outputs.
type RemovedPanelCardProps = Pick<
  PanelCardProps,
  | "panel"
  | "theme"
  | "dashboardId"
  | "isEditingTitle"
  | "editingTitle"
  | "editingTitleError"
  | "isConfirmingDelete"
  | "onMouseDown"
  | "onStartEdit"
  | "onTitleChange"
  | "onTitleKeyDown"
  | "onTitleBlur"
  | "onRequestDelete"
  | "onCancelDelete"
>;

const noop = () => undefined;

export const RemovedPanelCard = React.memo(function RemovedPanelCard({
  panel,
  theme,
  dashboardId,
  isEditingTitle,
  editingTitle,
  editingTitleError,
  isConfirmingDelete,
  onMouseDown,
  onStartEdit,
  onTitleChange,
  onTitleKeyDown,
  onTitleBlur,
  onRequestDelete,
  onCancelDelete,
}: RemovedPanelCardProps) {
  const dispatch = useAppDispatch();
  const role = useDashboardRole();
  const [pickerOpen, setPickerOpen] = useState(false);
  const style = useMemo(
    () =>
      ({
        "--panel-surface-override":
          panel.appearance.background === "transparent"
            ? undefined
            : buildPanelSurface(theme, panel.appearance.background, panel.appearance.transparency),
        "--panel-text-override": resolvePanelTextColor(
          theme,
          panel.appearance.background,
          panel.appearance.transparency,
          panel.appearance.color,
        ),
      }) as React.CSSProperties,
    [panel.appearance, theme],
  );
  const handleConfirmDelete = useCallback(() => {
    void dispatch(deletePanel({ panelId: panel.id, dashboardId }));
    onCancelDelete();
  }, [dispatch, panel.id, dashboardId, onCancelDelete]);
  const handleBind = useCallback(() => setPickerOpen(true), []);

  return (
    <article
      className="panel-grid-card panel-grid-card--removed"
      data-panel-id={panel.id}
      style={style}
      onMouseDown={onMouseDown}
    >
      <PanelCardHeader
        panel={panel}
        removed
        onBind={role === "owner" ? handleBind : undefined}
        isEditingTitle={isEditingTitle}
        editingTitle={editingTitle}
        editingTitleError={editingTitleError}
        isConfirmingDelete={isConfirmingDelete}
        outputId={null}
        refresh={noop}
        isRefreshing={false}
        isPending={() => false}
        chartInspectConfig={null}
        onCancelDelete={onCancelDelete}
        handleConfirmDelete={handleConfirmDelete}
        handleOpenFullscreen={noop}
        handleRename={() => onStartEdit(panel.id, panel.title)}
        handleDetail={noop}
        handleDuplicate={noop}
        handleOpenInspectFromMenu={noop}
        handleRequestDelete={() => onRequestDelete(panel.id)}
        handleTitleInputChange={(e) => onTitleChange(e.target.value)}
        handleTitleKeyDown={(e) => onTitleKeyDown(e, panel.id)}
        handleTitleBlur={() => onTitleBlur(panel.id)}
      />
      {/* The same flex:1 centring body the live in-card states use. */}
      <div className="panel-content panel-content--state">
        <RemovedPanelState />
      </div>
      {pickerOpen ? (
        <OutputPicker
          dashboardId={dashboardId}
          currentDashboardPanels={[]}
          mode="swap"
          swapPanelId={panel.id}
          onClose={() => setPickerOpen(false)}
        />
      ) : null}
    </article>
  );
});

import { useState, type CSSProperties } from "react";

import "./RemovedPanelStackItem.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import {
  useCanEditPanels,
  useDashboardRole,
} from "../../../dashboards/state/dashboardAccessContext";
import { ConfirmInline } from "../../../../shared/ui/ConfirmInline";
import { deletePanel } from "../../state/panelsSlice";
import { panelDisplayTitle } from "../../panelDisplayTitle";
import type { Panel } from "../../types/panel";
import { OutputPicker } from "../OutputPicker";
import { RemovedPanelState } from "./RemovedPanelState";

// HEL-1863: the phone-stack item of an Output panel marked `outputAccess: "removed"`: the title row, the state, and the
// actions the role has (owner: delete and bind to another Output; editor: delete; viewer: none). Renamed on desktop only,
// as on every other phone card. Hook-free of data: the live `MobileStackPanelBody` (usePanelData) is never mounted.
interface RemovedPanelStackItemProps {
  panel: Panel;
  className: string;
  style: CSSProperties;
}

export function RemovedPanelStackItem({ panel, className, style }: RemovedPanelStackItemProps) {
  const dispatch = useAppDispatch();
  const canEdit = useCanEditPanels();
  const isOwner = useDashboardRole() === "owner";
  const [confirming, setConfirming] = useState(false);
  const [pickerOpen, setPickerOpen] = useState(false);

  return (
    <article className={className} style={style} data-panel-id={panel.id}>
      <div className="mobile-panel-stack__header">
        <h3 className="panel-grid-card__title">{panelDisplayTitle(panel.title)}</h3>
      </div>
      <RemovedPanelState />
      {canEdit ? (
        <div className="mobile-panel-stack__removed-actions">
          {confirming ? (
            <ConfirmInline
              confirmAriaLabel={`Delete ${panelDisplayTitle(panel.title)}`}
              onConfirm={() =>
                void dispatch(deletePanel({ panelId: panel.id, dashboardId: panel.dashboardId }))
              }
              onCancel={() => setConfirming(false)}
            />
          ) : (
            <button
              type="button"
              className="mobile-panel-stack__removed-btn"
              onClick={() => setConfirming(true)}
            >
              Delete panel
            </button>
          )}
          {isOwner ? (
            <button
              type="button"
              className="mobile-panel-stack__removed-btn"
              onClick={() => setPickerOpen(true)}
            >
              Bind to another Output
            </button>
          ) : null}
        </div>
      ) : null}
      {pickerOpen ? (
        <OutputPicker
          dashboardId={panel.dashboardId}
          currentDashboardPanels={[]}
          mode="swap"
          swapPanelId={panel.id}
          onClose={() => setPickerOpen(false)}
        />
      ) : null}
    </article>
  );
}

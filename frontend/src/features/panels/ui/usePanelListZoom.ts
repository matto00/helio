import type { CSSProperties } from "react";
import { useCallback, useState } from "react";

import { updateUserPreferences } from "../../auth/state/authSlice";
import { useIsPhoneShell } from "../../../app/shell/useIsPhoneShell";
import type { useAppDispatch } from "../../../hooks/reduxHooks";
import type { RootState } from "../../../store/store";

/** The zoom state of `PanelList` (the saved level, the local override and the change/reset handlers), moved
 *  verbatim out of the component body and called at the same point, so the hook-call order is unchanged. */
export function usePanelListZoom({
  selectedDashboardId,
  currentUser,
  dispatch,
}: {
  selectedDashboardId: string | null;
  currentUser: RootState["auth"]["currentUser"];
  dispatch: ReturnType<typeof useAppDispatch>;
}) {
  // HEL-1583 D2 — zoom is desktop chrome: the phone shell renders no widget, ignores a saved level (effective 1.0,
  // the saved value is neither written nor cleared) and ignores the ctrl/meta-wheel gesture.
  const isPhoneShell = useIsPhoneShell();

  const savedZoomLevel =
    !isPhoneShell && selectedDashboardId && currentUser?.preferences?.zoomLevels
      ? (currentUser.preferences.zoomLevels[selectedDashboardId] ?? 1.0)
      : 1.0;

  const [localZoomOverride, setLocalZoomOverride] = useState<{
    dashboardId: string | null;
    value: number;
  } | null>(null);

  const zoomLevel = isPhoneShell
    ? 1.0
    : localZoomOverride?.dashboardId === selectedDashboardId
      ? localZoomOverride.value
      : savedZoomLevel;

  // Styles the single, always-mounted `.panel-list__zoom-container` below
  // (see its render-site comment — skeptic-final-1.md CR1) so a saved zoom
  // level other than 1 does not displace the swap between its skeleton and
  // resolved-grid children — D10/D11/D12.
  const zoomContainerStyle = {
    "--zoom-level": zoomLevel,
    transform: `scale(${zoomLevel})`,
    transformOrigin: "top left",
    height: `${100 / zoomLevel}%`,
    width: `${100 / zoomLevel}%`,
  } as CSSProperties;

  const handleZoomChange = useCallback(
    (delta: number) => {
      if (!selectedDashboardId || isPhoneShell) {
        return;
      }
      const newZoom = Math.min(2.0, Math.max(0.5, zoomLevel + delta));
      setLocalZoomOverride({ dashboardId: selectedDashboardId, value: newZoom });
      dispatch(
        updateUserPreferences({
          fields: ["zoomLevel"],
          user: { zoomLevel: newZoom, dashboardId: selectedDashboardId },
        }),
      );
    },
    [selectedDashboardId, zoomLevel, dispatch, isPhoneShell],
  );

  function handleZoomReset() {
    if (!selectedDashboardId) {
      return;
    }
    setLocalZoomOverride({ dashboardId: selectedDashboardId, value: 1.0 });
    dispatch(
      updateUserPreferences({
        fields: ["zoomLevel"],
        user: { zoomLevel: 1.0, dashboardId: selectedDashboardId },
      }),
    );
  }

  return { isPhoneShell, zoomLevel, zoomContainerStyle, handleZoomChange, handleZoomReset };
}

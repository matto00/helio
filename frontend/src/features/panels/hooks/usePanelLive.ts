import { useCallback, useSyncExternalStore } from "react";

import { getKnownOutputLive, subscribeOutputLive } from "../state/outputLive";
import { getOutputId } from "../state/panelNarrowing";
import { usePanelReadScope } from "../state/panelReadScope";
import type { Panel } from "../types/panel";
import { usePanelStatus } from "./usePanelStatus";

/** Whether the panel's pipeline is refreshed every minute or faster. The dashboard's owner reads it from the Output metadata
 *  the panel body already reads (this hook makes no request of its own); anyone else from the dashboard panel-status poll. */
export function usePanelLive(panel: Panel): boolean {
  const scope = usePanelReadScope(panel);
  const outputId = getOutputId(panel);
  const ownerOutputId = scope.kind === "output" ? outputId : null;
  const getSnapshot = useCallback(
    () => (ownerOutputId === null ? false : getKnownOutputLive(ownerOutputId)),
    [ownerOutputId],
  );
  const ownerLive = useSyncExternalStore(subscribeOutputLive, getSnapshot);
  const status = usePanelStatus(
    scope.kind === "panel" && outputId !== null ? scope.dashboardId : null,
    panel.id,
  );
  return ownerOutputId === null ? status?.live === true : ownerLive;
}

import { StatusChip } from "../../../shared/ui/StatusChip";
import { usePanelLive } from "../hooks/usePanelLive";
import type { Panel } from "../types/panel";
import "./PanelLiveBadge.css";

/** "Live" beside a panel's title. On a compact panel only the dot shows; the word stays for screen readers. */
export function PanelLiveBadge({ panel }: { panel: Panel }) {
  if (!usePanelLive(panel)) return null;
  return (
    <StatusChip
      intent="success"
      dot
      className="panel-live-badge"
      title="Live: refreshed every minute or faster"
    >
      <span className="panel-live-badge__text">Live</span>
    </StatusChip>
  );
}

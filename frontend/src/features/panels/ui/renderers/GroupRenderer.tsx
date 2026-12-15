// HEL-2028: a stored group's body wherever `PanelContent` reaches it (the detail and fullscreen views). The dashboard
// grid draws a group as a composite card (`StoryPanelCard`); this is the plain read of the same config: which panels it
// holds, in order, with their roles.

import { useMemo } from "react";

import { Layers } from "lucide-react";

import { EmptyState } from "../../../../shared/ui/EmptyState";
import { ICON_SIZE } from "../../../../shared/ui/iconSize";
import { useAppSelector } from "../../../../hooks/reduxHooks";
import { panelDisplayTitle } from "../../panelDisplayTitle";
import type { GroupPanel } from "../../types/panel";
import "../GroupPanels.css";

export function GroupRenderer({ panel }: { panel: GroupPanel }) {
  const items = useAppSelector((state) => state.panels.items);
  const titles = useMemo(
    () => new Map(items.map((p) => [p.id, panelDisplayTitle(p.title)])),
    [items],
  );
  const live = panel.config.members.filter((m) => titles.has(m.panelId));
  if (live.length === 0) {
    return (
      <EmptyState
        icon={<Layers size={ICON_SIZE.lg} />}
        title="This group is empty"
        description="Its panels were deleted. Add panels in the group settings, or delete the group."
      />
    );
  }
  return (
    <ul className="group-renderer" aria-label={`${panelDisplayTitle(panel.title)} members`}>
      {panel.config.members.map((m) => (
        <li key={m.panelId}>
          {titles.get(m.panelId) ?? "Missing panel"}
          {m.role ? ` (${m.role})` : ""}
        </li>
      ))}
    </ul>
  );
}

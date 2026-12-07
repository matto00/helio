import { CircleSlash, Lock } from "lucide-react";

import { useDashboardRole } from "../../../dashboards/state/dashboardAccessContext";
import { EmptyState } from "../../../../shared/ui/EmptyState";
import { ICON_SIZE } from "../../../../shared/ui/iconSize";

// HEL-1863: the in-place state of an Output panel the panel-list read marked `outputAccess: "removed"`. Hook-free apart
// from the dashboard-role context read: it requests no data and mounts none of the data hooks the live card owns.

const FIRST_SENTENCE = "The person who added this panel no longer has access to its data.";

/** The signed-in copy by the viewer's role on the dashboard (design D4): the owner may delete or rebind, an editor may
 *  delete, a viewer is told only what happened. */
export function removedPanelDescription(role: "owner" | "editor" | "viewer"): string {
  if (role === "owner") return `${FIRST_SENTENCE} Delete the panel or bind it to another Output.`;
  if (role === "editor") return `${FIRST_SENTENCE} Delete the panel.`;
  return FIRST_SENTENCE;
}

export function RemovedPanelState() {
  const role = useDashboardRole();
  return (
    <EmptyState
      variant="sidebar"
      icon={<Lock aria-hidden size={ICON_SIZE.md} />}
      title="Access removed"
      description={removedPanelDescription(role)}
    />
  );
}

/** The share-link and public viewer's state: nothing about access or people, so a neutral glyph, never the lock. */
export function UnavailablePanelState() {
  return (
    <EmptyState
      variant="sidebar"
      icon={<CircleSlash aria-hidden size={ICON_SIZE.md} data-testid="unavailable-icon" />}
      title="Unavailable"
      description=""
    />
  );
}

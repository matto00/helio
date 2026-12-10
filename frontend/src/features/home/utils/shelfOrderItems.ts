import type { DashboardLayout, DashboardLayoutItem } from "../../dashboards/types/dashboard";

// Not in `LayoutThumbnail.tsx` so pure utils never import a component.
function firstBreakpoint(layout: DashboardLayout): DashboardLayoutItem[] {
  return [layout.lg, layout.md, layout.sm, layout.xs].find((items) => items.length > 0) ?? [];
}

/** The layout's items in reading order: top row first, left to right. */
export function thumbnailItemsInOrder(layout: DashboardLayout): DashboardLayoutItem[] {
  return [...firstBreakpoint(layout)].sort((a, b) => a.y - b.y || a.x - b.x);
}

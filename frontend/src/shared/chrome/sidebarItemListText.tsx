import type { ReactNode } from "react";

import type { SidebarItem } from "./sidebarItemListTypes";

// F-187: `heading` is a display string ("Data Types", "Data Pipelines") and can contain spaces —
// used raw, the filter input's `id` wasn't a valid HTML id token.
export function slugifyHeading(heading: string): string {
  return heading.toLowerCase().replace(/[^a-z0-9]+/g, "-");
}

/** Renders a row's name (+ optional badge) and, when set, the provenance
 * subtitle stacked beneath. Shared by the button and NavLink row variants so
 * the two stay identical. When `subtitle` is unset no subtitle element is
 * emitted, keeping other sections' markup unchanged. */
export function renderItemText(item: SidebarItem, renderBadge?: (item: SidebarItem) => ReactNode) {
  return (
    <span className="dashboard-list__text">
      <span className="dashboard-list__name-group">
        <span className="dashboard-list__name" title={item.name}>
          {item.name}
        </span>
        {renderBadge?.(item)}
      </span>
      {item.subtitle !== undefined ? (
        <span className="dashboard-list__subtitle">{item.subtitle}</span>
      ) : null}
    </span>
  );
}

import {
  AlignLeft,
  ChartColumn,
  ClipboardList,
  FileText,
  Image as ImageIcon,
  Minus,
  type LucideIcon,
} from "lucide-react";

import type { DashboardLayout } from "../../dashboards/types/dashboard";
import { isStoryPanelsEnabled } from "../../panels/ui/grid/story/storyPrefs";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import type { ShelfDashboardContent } from "../hooks/useShelfContent";
import { buildIconBlocks } from "../utils/iconBlocks";
import { LayoutThumbnail, thumbnailItems } from "./LayoutThumbnail";

// The panel types' own icons (OutputPicker's content-kind list). Output panels: the panel list does not say which kind
// of Output, so one chart glyph stands for them.
const TYPE_ICONS: Record<string, LucideIcon> = {
  text: FileText,
  markdown: AlignLeft,
  image: ImageIcon,
  divider: Minus,
  form: ClipboardList,
  output: ChartColumn,
};

/** The `icons` card preview: flat soft blocks in the dashboard's layout, one block per story, about the first screen,
 *  an icon only on the blocks large enough to carry one. No data. Without the panel list it is `LayoutThumbnail`. */
export function IconThumbnail({
  layout,
  content,
}: {
  layout: DashboardLayout;
  content: ShelfDashboardContent | "failed" | undefined;
}) {
  const items = thumbnailItems(layout);
  if (content === undefined || content === "failed" || items.length === 0) {
    return <LayoutThumbnail layout={layout} />;
  }
  const { blocks, columns, rows, cut } = buildIconBlocks(
    items,
    content.panels,
    isStoryPanelsEnabled(),
  );
  return (
    <div
      className={`home-thumb home-thumb--icons${cut ? " home-thumb--cut" : ""}`}
      aria-hidden="true"
    >
      {blocks.map((block) => {
        const Icon = block.showIcon ? TYPE_ICONS[block.type] : undefined;
        return (
          <span
            key={block.key}
            className="home-iblock"
            style={{
              left: `${(block.x / columns) * 100}%`,
              top: `${(block.y / rows) * 100}%`,
              width: `${(block.w / columns) * 100}%`,
              height: `${(block.h / rows) * 100}%`,
            }}
          >
            <span className="home-iblock__fill">
              {Icon === undefined ? null : (
                <Icon className="home-thumb__icon" size={ICON_SIZE.md} />
              )}
            </span>
          </span>
        );
      })}
    </div>
  );
}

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
import { OUTPUT_KIND_GLYPHS } from "../utils/outputKindGlyphs";
import { LayoutThumbnail, thumbnailItems } from "./LayoutThumbnail";

// The panel types' own icons (OutputPicker's content-kind list). An Output panel with a known kind (the panel list's
// `outputKind`) draws that kind's glyph instead (OUTPUT_KIND_GLYPHS); the chart glyph here stands for one with no kind
// (removed, unbound, or a kind this build does not know).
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
        // An Output block with a known kind draws that kind's glyph; one without keeps the type glyph (the chart).
        const kind = block.type === "output" ? block.outputKind : undefined;
        const glyph = kind ?? block.type;
        const Icon = block.showIcon
          ? kind === undefined
            ? TYPE_ICONS[block.type]
            : OUTPUT_KIND_GLYPHS[kind]
          : undefined;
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
                <Icon className="home-thumb__icon" size={ICON_SIZE.md} data-glyph={glyph} />
              )}
            </span>
          </span>
        );
      })}
    </div>
  );
}

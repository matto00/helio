import {
  AlignLeft,
  ClipboardList,
  FileText,
  Image as ImageIcon,
  Minus,
  ScrollText,
  Sparkles,
  SquareDashed,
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
// `outputKind`) draws that kind's glyph instead (OUTPUT_KIND_GLYPHS); the neutral dashed square here stands for one with
// no kind (removed, unbound, or a kind this build does not know), so it never looks like a live chart (HEL-2082).
export const TYPE_ICONS: Record<string, LucideIcon> = {
  text: FileText,
  markdown: AlignLeft,
  image: ImageIcon,
  divider: Minus,
  form: ClipboardList,
  output: SquareDashed,
};

/** HEL-2080: glyphs whose ink (stroke included) spans 1..23 of lucide's 24-unit grid on one axis (the rest span 2..22 or less),
 *  so they need a larger block fill on that axis before they are drawn (HomePage.glance.css). Measured from lucide-react
 *  1.86.0 (design.md D5). Sizing metadata only: it never picks which glyph a panel gets. Hard-coded rather than derived
 *  from the icon paths (arcs need real bbox math); `IconThumbnail.test.tsx` makes a glyph added without a decision here
 *  fail, but it cannot see lucide moving a glyph's ink: on a lucide bump re-run the measurement recorded in
 *  openspec/changes/archive/2026-12-11-fit-home-preview-glyphs/evidence/ink-bands-lucide-1.86.0.txt (its method is in that file's header). */
export const WIDE_X_GLYPHS: ReadonlySet<LucideIcon> = new Set([ScrollText, Sparkles]);
export const WIDE_Y_GLYPHS: ReadonlySet<LucideIcon> = new Set([Sparkles, FileText, ClipboardList]);

function inkClasses(Icon: LucideIcon): string {
  return `home-thumb__icon${WIDE_X_GLYPHS.has(Icon) ? " home-thumb__icon--wide-x" : ""}${
    WIDE_Y_GLYPHS.has(Icon) ? " home-thumb__icon--wide-y" : ""
  }`;
}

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
        // An Output block with a known kind draws that kind's glyph; one without keeps the type glyph (the neutral square).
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
                <Icon className={inkClasses(Icon)} size={ICON_SIZE.md} data-glyph={glyph} />
              )}
            </span>
          </span>
        );
      })}
    </div>
  );
}

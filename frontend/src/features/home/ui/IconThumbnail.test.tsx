import { render } from "@testing-library/react";
import {
  AlignLeft,
  ChartColumn,
  ChartGantt,
  ClipboardList,
  FileText,
  Hash,
  Image as ImageIcon,
  LayoutGrid,
  Minus,
  ScrollText,
  Sparkles,
  SquareDashed,
  Table,
  type LucideIcon,
} from "lucide-react";

import type { DashboardLayout } from "../../dashboards/types/dashboard";
import type { Panel } from "../../panels/types/panel";
import { OUTPUT_KINDS } from "../../pipelines/types/output";
import type { ShelfDashboardContent } from "../hooks/useShelfContent";
import { OUTPUT_KIND_GLYPHS } from "../utils/outputKindGlyphs";
import { IconThumbnail, TYPE_ICONS, WIDE_X_GLYPHS, WIDE_Y_GLYPHS } from "./IconThumbnail";

const item = (panelId: string, x: number, y: number) => ({ panelId, x, y, w: 6, h: 3 });
const layoutOf = (ids: string[]): DashboardLayout => ({
  lg: ids.map((id, i) => item(id, (i % 2) * 6, Math.floor(i / 2) * 3)),
  md: [],
  sm: [],
  xs: [],
});
const outputPanel = (id: string, outputKind?: string) =>
  ({ id, title: `Out ${id}`, type: "output", config: {}, outputKind }) as unknown as Panel;
const contentOf = (panels: Panel[]): ShelfDashboardContent => ({ panels, outputs: {} });

function glyphs(container: HTMLElement): string[] {
  return Array.from(container.querySelectorAll("[data-glyph]")).map(
    (el) => el.getAttribute("data-glyph") ?? "",
  );
}

describe("IconThumbnail Output kind glyphs", () => {
  it("draws a distinct glyph for a table Output and a metric Output", () => {
    const panels = [outputPanel("a", "table"), outputPanel("b", "metric")];
    const { container } = render(
      <IconThumbnail layout={layoutOf(["a", "b"])} content={contentOf(panels)} />,
    );
    expect(glyphs(container)).toEqual(["table", "metric"]);
    const svgs = Array.from(container.querySelectorAll("svg"));
    expect(svgs[0].innerHTML).not.toEqual(svgs[1].innerHTML);
  });

  it("draws one distinct glyph per Output kind", () => {
    const seen = new Set<string>();
    for (const kind of OUTPUT_KINDS) {
      const { container, unmount } = render(
        <IconThumbnail layout={layoutOf(["a"])} content={contentOf([outputPanel("a", kind)])} />,
      );
      expect(glyphs(container)).toEqual([kind]);
      seen.add(container.querySelector("svg")?.innerHTML ?? "");
      unmount();
    }
    expect(seen.size).toBe(OUTPUT_KINDS.length);
  });

  it("draws the neutral glyph, not a chart, for an Output panel with no known kind (HEL-2082)", () => {
    const markupOf = (Icon: LucideIcon): string => {
      const { container, unmount } = render(<Icon />);
      const markup = container.querySelector("svg")?.innerHTML ?? "";
      unmount();
      return markup;
    };
    const neutral = markupOf(SquareDashed);
    const { container } = render(
      <IconThumbnail
        layout={layoutOf(["a", "b", "c"])}
        content={contentOf([
          outputPanel("a"),
          outputPanel("b", "not-a-kind"),
          outputPanel("c", "chart"),
        ])}
      />,
    );
    expect(glyphs(container)).toEqual(["output", "output", "chart"]);
    const svgs = Array.from(container.querySelectorAll("svg"));
    expect(svgs[0].innerHTML).toEqual(neutral);
    expect(svgs[1].innerHTML).toEqual(neutral);
    expect(svgs[2].innerHTML).toEqual(markupOf(ChartColumn));
    const others = [...Object.values(OUTPUT_KIND_GLYPHS), ...Object.values(TYPE_ICONS)]
      .filter((Icon) => Icon !== TYPE_ICONS.output)
      .map(markupOf);
    expect(others).not.toContain(neutral);
  });

  it("keeps the panel-type glyph on non-Output panels", () => {
    const text = { id: "t", title: "T", type: "text", config: {} } as unknown as Panel;
    const { container } = render(
      <IconThumbnail layout={layoutOf(["t"])} content={contentOf([text])} />,
    );
    expect(glyphs(container)).toEqual(["text"]);
  });
});

describe("IconThumbnail per-axis wide-ink glyph classes (HEL-2080)", () => {
  // Ink (stroke included) per axis in lucide-react 1.86.0 (openspec/changes/archive/2026-12-11-fit-home-preview-glyphs/evidence/ink-bands-lucide-1.86.0.txt):
  // 1..23 of the 24-unit grid is wide on that axis, 2..22 or less is narrow.
  const WIDE_X = [ScrollText, Sparkles];
  const WIDE_Y = [Sparkles, FileText, ClipboardList];
  const NARROW = [
    Table,
    Hash,
    ChartColumn,
    LayoutGrid,
    ChartGantt,
    ImageIcon,
    AlignLeft,
    Minus,
    SquareDashed,
  ];

  it("classifies every glyph the preview can draw, and the sets are exactly the wide axes", () => {
    const drawn = new Set<LucideIcon>([
      ...Object.values(TYPE_ICONS),
      ...Object.values(OUTPUT_KIND_GLYPHS),
    ]);
    for (const icon of drawn) {
      expect(WIDE_X.includes(icon) || WIDE_Y.includes(icon) || NARROW.includes(icon)).toBe(true);
    }
    expect([...WIDE_X_GLYPHS].sort()).toEqual([...WIDE_X].sort());
    expect([...WIDE_Y_GLYPHS].sort()).toEqual([...WIDE_Y].sort());
  });

  it("tags each glyph with the modifier class of its wide axes only", () => {
    const panelOf = (type: string) =>
      ({ id: "a", title: "T", type, config: {} }) as unknown as Panel;
    const cases: [Panel, boolean, boolean][] = [
      [outputPanel("a", "markdown"), true, false],
      [outputPanel("a", "insight"), true, true],
      [outputPanel("a", "metric"), false, false],
      [outputPanel("a", "table"), false, false],
      [panelOf("text"), false, true],
      [panelOf("form"), false, true],
      [panelOf("markdown"), false, false],
    ];
    for (const [panel, wideX, wideY] of cases) {
      const { container, unmount } = render(
        <IconThumbnail layout={layoutOf(["a"])} content={contentOf([panel])} />,
      );
      const classes = container.querySelector("svg")?.classList;
      expect(classes?.contains("home-thumb__icon--wide-x")).toBe(wideX);
      expect(classes?.contains("home-thumb__icon--wide-y")).toBe(wideY);
      unmount();
    }
  });
});

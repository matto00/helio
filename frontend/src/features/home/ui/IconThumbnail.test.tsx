import { render } from "@testing-library/react";

import type { DashboardLayout } from "../../dashboards/types/dashboard";
import type { Panel } from "../../panels/types/panel";
import { OUTPUT_KINDS } from "../../pipelines/types/output";
import type { ShelfDashboardContent } from "../hooks/useShelfContent";
import { IconThumbnail } from "./IconThumbnail";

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

  it("falls back to the chart glyph for an Output panel with no known kind (removed or unresolved)", () => {
    const { container } = render(
      <IconThumbnail
        layout={layoutOf(["a", "b"])}
        content={contentOf([outputPanel("a"), outputPanel("b", "not-a-kind")])}
      />,
    );
    expect(glyphs(container)).toEqual(["output", "output"]);
  });

  it("keeps the panel-type glyph on non-Output panels", () => {
    const text = { id: "t", title: "T", type: "text", config: {} } as unknown as Panel;
    const { container } = render(
      <IconThumbnail layout={layoutOf(["t"])} content={contentOf([text])} />,
    );
    expect(glyphs(container)).toEqual(["text"]);
  });
});

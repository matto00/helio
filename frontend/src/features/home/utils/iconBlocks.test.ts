import type { Panel } from "../../panels/types/panel";
import { buildIconBlocks, PREVIEW_MAX_ROWS } from "./iconBlocks";

const item = (panelId: string, x: number, y: number, w: number, h: number) => ({
  panelId,
  x,
  y,
  w,
  h,
});
const panel = (id: string, title: string, type = "markdown") =>
  ({ id, title, type, config: {} }) as unknown as Panel;

describe("buildIconBlocks", () => {
  it("merges a titled story into one block over its bounding box", () => {
    const panels = [panel("a", "Story", "image"), panel("b", "Story"), panel("c", "Other")];
    const items = [item("a", 0, 0, 6, 2), item("b", 6, 0, 6, 2), item("c", 0, 2, 12, 2)];
    const out = buildIconBlocks(items, panels, true);
    expect(out.blocks).toHaveLength(2);
    const story = out.blocks.find((b) => b.key.startsWith("story:"));
    expect(story).toMatchObject({ x: 0, y: 0, w: 12, h: 2, type: "image" });
    expect(buildIconBlocks(items, panels, false).blocks).toHaveLength(3);
  });

  it("never merges the members of a stored group into an automatic story (CR 7)", () => {
    const panels = [
      panel("a", "Pair", "image"),
      panel("b", "Pair"),
      {
        id: "g",
        title: "Stored",
        type: "group",
        config: { members: [{ panelId: "a" }, { panelId: "b" }], arrangement: "auto" },
      } as unknown as Panel,
    ];
    const items = [item("g", 0, 0, 12, 4)];
    const out = buildIconBlocks(
      [item("a", 0, 0, 6, 2), item("b", 6, 0, 6, 2), ...items],
      panels,
      true,
    );
    expect(out.blocks.some((b) => b.key.startsWith("story:"))).toBe(false);
  });

  it("gives an icon only to blocks a quarter of the width and two rows tall", () => {
    const panels = [panel("a", "A"), panel("b", "B"), panel("c", "C")];
    const items = [item("a", 0, 0, 12, 1), item("b", 0, 1, 2, 3), item("c", 2, 1, 4, 2)];
    const shown = Object.fromEntries(
      buildIconBlocks(items, panels, false).blocks.map((b) => [b.key, b.showIcon]),
    );
    expect(shown).toEqual({ a: false, b: false, c: true });
  });

  it("keeps only the largest few icons when there are more than six", () => {
    const panels = Array.from({ length: 8 }, (_, i) => panel(`p${i}`, `T${i}`));
    const items = panels.map((p, i) =>
      item(p.id, (i % 4) * 3, Math.floor(i / 4) * 2, 3, 2 + (i % 2)),
    );
    const out = buildIconBlocks(items, panels, false);
    expect(out.blocks.filter((b) => b.showIcon)).toHaveLength(4);
  });

  it("carries an Output panel's kind on its block, and a story takes its lead member's kind", () => {
    const out = (id: string, title: string, outputKind?: string) =>
      ({ id, title, type: "output", config: {}, outputKind }) as unknown as Panel;
    const panels = [
      out("a", "Solo", "metric"),
      out("b", "Pair", "table"),
      out("c", "Pair", "chart"),
      out("d", "None"),
    ];
    const items = [
      item("a", 0, 0, 12, 2),
      item("b", 0, 2, 6, 2),
      item("c", 6, 2, 6, 2),
      item("d", 0, 4, 12, 2),
    ];
    const plain = buildIconBlocks(items, panels, false).blocks;
    expect(plain.find((b) => b.key === "a")).toMatchObject({ outputKind: "metric" });
    expect(plain.find((b) => b.key === "d")?.outputKind).toBeUndefined();
    const story = buildIconBlocks(items, panels, true).blocks.find((b) =>
      b.key.startsWith("story:"),
    );
    expect(story).toMatchObject({ outputKind: "table" });
  });

  it("cuts a tall dashboard at about one screen and flags the fade", () => {
    const panels = [panel("a", "A"), panel("b", "B")];
    const items = [item("a", 0, 0, 12, 10), item("b", 0, 10, 12, 20)];
    const out = buildIconBlocks(items, panels, false);
    expect(out.cut).toBe(true);
    expect(out.rows).toBe(PREVIEW_MAX_ROWS);
    expect(out.blocks.find((b) => b.key === "b")?.h).toBe(PREVIEW_MAX_ROWS - 10);
  });
});

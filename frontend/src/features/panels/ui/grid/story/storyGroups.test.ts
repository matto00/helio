import { calcGridItemPosition } from "react-grid-layout/core";

import type { Panel } from "../../../types/panel";
import {
  areStoryAdjacent,
  reflowColumns,
  gridUnitsForHeight,
  computeStoryGroups,
  normalizeStoryTitle,
  storyContentRank,
  storyStackEntries,
} from "./storyGroups";

function panel(id: string, title: string, type: Panel["type"] = "markdown"): Panel {
  return {
    id,
    dashboardId: "d1",
    title,
    type,
    config: {},
    meta: { createdBy: "u", createdAt: "2026-01-01", lastUpdated: "2026-01-01" },
    appearance: {},
  } as unknown as Panel;
}
const item = (panelId: string, x: number, y: number, w: number, h: number) => ({
  panelId,
  x,
  y,
  w,
  h,
});

describe("normalizeStoryTitle", () => {
  it("trims, case-folds and collapses whitespace", () => {
    expect(normalizeStoryTitle("  Rate   Cut\tAhead ")).toBe("rate cut ahead");
  });
});

describe("areStoryAdjacent", () => {
  it("side by side in a shared row band", () => {
    expect(areStoryAdjacent(item("a", 0, 0, 6, 4), item("b", 6, 2, 6, 4))).toBe(true);
  });
  it("stacked in a shared column band", () => {
    expect(areStoryAdjacent(item("a", 0, 0, 6, 4), item("b", 3, 4, 6, 4))).toBe(true);
  });
  it("only touching at a corner is not adjacent", () => {
    expect(areStoryAdjacent(item("a", 0, 0, 6, 4), item("b", 6, 4, 6, 4))).toBe(false);
  });
  it("a gap between them is not adjacent", () => {
    expect(areStoryAdjacent(item("a", 0, 0, 5, 4), item("b", 6, 0, 6, 4))).toBe(false);
  });
});

describe("computeStoryGroups", () => {
  it("merges an image and a markdown panel sharing a title side by side, image first", () => {
    const panels = [panel("txt", "Rate cut  ahead"), panel("img", "rate cut ahead", "image")];
    const groups = computeStoryGroups(panels, [item("txt", 0, 0, 6, 7), item("img", 6, 0, 6, 7)]);
    expect(groups).toEqual([
      {
        key: "story:txt",
        normalizedTitle: "rate cut ahead",
        title: "Rate cut  ahead",
        memberIds: ["img", "txt"],
        readingOrderIds: ["txt", "img"],
        box: { x: 0, y: 0, w: 12, h: 7 },
      },
    ]);
  });

  it("merges vertically stacked panels", () => {
    const panels = [panel("a", "Story", "image"), panel("b", "Story")];
    const groups = computeStoryGroups(panels, [item("a", 2, 0, 4, 3), item("b", 2, 3, 4, 5)]);
    expect(groups.map((g) => g.box)).toEqual([{ x: 2, y: 0, w: 4, h: 8 }]);
  });

  it("chains transitively for three panels", () => {
    const panels = [panel("a", "S"), panel("b", "S"), panel("c", "S")];
    const groups = computeStoryGroups(panels, [
      item("a", 0, 0, 4, 4),
      item("b", 4, 0, 4, 4),
      item("c", 8, 0, 4, 4),
    ]);
    expect(groups).toHaveLength(1);
    expect(groups[0].memberIds).toEqual(["a", "b", "c"]);
  });

  it("does not merge different titles", () => {
    const panels = [panel("a", "One", "image"), panel("b", "Two")];
    expect(computeStoryGroups(panels, [item("a", 0, 0, 6, 4), item("b", 6, 0, 6, 4)])).toEqual([]);
  });

  it("does not merge same titles that are not adjacent", () => {
    const panels = [panel("a", "Same", "image"), panel("b", "Same")];
    expect(computeStoryGroups(panels, [item("a", 0, 0, 4, 4), item("b", 8, 0, 4, 4)])).toEqual([]);
  });

  it("does not merge when a foreign panel sits inside the bounding box", () => {
    // a and b touch side by side but differ in height; c fills the notch under a, inside the box.
    const panels = [panel("a", "Same", "image"), panel("b", "Same"), panel("c", "Other")];
    const items = [item("a", 0, 0, 6, 3), item("b", 6, 0, 6, 6), item("c", 0, 3, 6, 3)];
    expect(computeStoryGroups(panels, items)).toEqual([]);
  });

  it("still merges when a foreign panel sits outside the bounding box", () => {
    const panels = [panel("a", "Same", "image"), panel("b", "Same"), panel("c", "Other")];
    const items = [item("a", 0, 0, 6, 3), item("b", 6, 0, 6, 3), item("c", 0, 3, 12, 3)];
    expect(computeStoryGroups(panels, items)).toHaveLength(1);
  });

  it("never merges empty or default titles", () => {
    for (const title of ["", "   ", "Untitled Panel"]) {
      const panels = [panel("a", title, "image"), panel("b", title)];
      expect(computeStoryGroups(panels, [item("a", 0, 0, 6, 4), item("b", 6, 0, 6, 4)])).toEqual(
        [],
      );
    }
  });

  it("orders members image, chart/metric, markdown/text, table, other; ties by reading order", () => {
    const panels = [
      panel("form", "S", "form"),
      panel("table", "S", "output"),
      panel("text2", "S", "text"),
      panel("text1", "S"),
      panel("chart", "S", "output"),
      panel("img", "S", "image"),
    ];
    const kinds: Record<string, string> = { table: "table", chart: "chart" };
    const items = [
      item("form", 0, 0, 2, 4),
      item("table", 2, 0, 2, 4),
      item("text2", 4, 0, 2, 4),
      item("text1", 6, 0, 2, 4),
      item("chart", 8, 0, 2, 4),
      item("img", 10, 0, 2, 4),
    ];
    const [group] = computeStoryGroups(panels, items, (p) => kinds[p.id]);
    expect(group.memberIds).toEqual(["img", "chart", "text2", "text1", "table", "form"]);
  });

  it("ranks an output panel whose kind is not known yet last", () => {
    expect(storyContentRank(panel("o", "S", "output"))).toBe(4);
    expect(storyContentRank(panel("o", "S", "output"), "metric")).toBe(1);
  });
});

describe("gridUnitsForHeight", () => {
  // RGL's own pixel math (react-grid-layout/core), not a re-statement of it: rows of 50px with 12px gaps.
  const params = {
    cols: 12,
    margin: [12, 12] as [number, number],
    maxRows: Infinity,
    rowHeight: 50,
    containerWidth: 1200,
    containerPadding: [0, 0] as [number, number],
  };
  const place = (y: number, h: number) => calcGridItemPosition(params, 0, y, 12, h);

  it("sizes an item to its exact content height, with no whole-row rounding", () => {
    // 175px is 1px over 3 rows (174px): whole-row rounding made it 4 rows (236px, 61px of slack).
    const h = gridUnitsForHeight(175, 50, 12);
    expect(h).not.toBe(Math.round(h));
    for (const y of [0, 3, 7.25, 11.6]) expect(place(y, h).height).toBe(175);
  });

  it("leaves exactly one grid gap before an item placed right under it", () => {
    for (const y of [0, 2.5, 9.0161]) {
      const h = gridUnitsForHeight(431.3, 50, 12);
      const story = place(y, h);
      expect(story.height).toBe(432); // rounded UP, never clipped
      expect(place(y + h, 2).top - (story.top + story.height)).toBe(12);
    }
  });
});

describe("reflowColumns", () => {
  const it2 = (i: string, x: number, y: number, w: number, h: number) => ({ i, x, y, w, h });
  const ys = (out: Array<{ i: string; y: number; h: number }>) => out.map((i) => [i.i, i.y, i.h]);

  it("pulls a same-column item up when a story is shorter than its members' box", () => {
    const items = [
      it2("story", 0, 0, 6, 9),
      it2("below", 0, 9, 6, 4),
      it2("under-below", 0, 13, 6, 2),
    ];
    expect(ys(reflowColumns(items, new Map([["story", 5]])))).toEqual([
      ["story", 0, 5],
      ["below", 5, 4],
      ["under-below", 9, 2],
    ]);
  });

  it("does not move an item below in OTHER columns", () => {
    const items = [it2("story", 0, 0, 6, 9), it2("other", 6, 9, 6, 4), it2("beside", 6, 0, 6, 9)];
    expect(ys(reflowColumns(items, new Map([["story", 5]])))).toEqual([
      ["story", 0, 5],
      ["other", 9, 4],
      ["beside", 0, 9],
    ]);
  });

  it("does not pull up an item in other columns even with nothing above it in its own", () => {
    const items = [it2("story", 0, 0, 6, 9), it2("lone", 6, 9, 6, 4)];
    expect(ys(reflowColumns(items, new Map([["story", 5]])))).toEqual([
      ["story", 0, 5],
      ["lone", 9, 4],
    ]);
  });

  it("puts an item under a story and a taller neighbour below the taller one", () => {
    // Story (cols 0-5) shrinks to 3; the regular panel beside it (cols 6-11) is 8 tall; `wide` spans both.
    const items = [it2("story", 0, 0, 6, 9), it2("tall", 6, 0, 6, 8), it2("wide", 0, 9, 12, 3)];
    expect(ys(reflowColumns(items, new Map([["story", 3]])))).toEqual([
      ["story", 0, 3],
      ["tall", 0, 8],
      ["wide", 8, 3],
    ]);
  });

  it("pushes items under a grown story down by its growth, keeping original gaps", () => {
    const items = [it2("story", 0, 0, 12, 7), it2("below", 0, 7, 6, 4), it2("gap", 0, 13, 6, 2)];
    expect(ys(reflowColumns(items, new Map([["story", 10]])))).toEqual([
      ["story", 0, 10],
      ["below", 10, 4],
      ["gap", 16, 2],
    ]);
  });

  it("moves items below by the exact (fractional) height change, one grid gap under the story", () => {
    const story = gridUnitsForHeight(300, 50, 12); // 4.983... units, below the 9-row box
    const items = [it2("story", 0, 0, 12, 9), it2("below", 0, 9, 6, 4)];
    const out = reflowColumns(items, new Map([["story", story]]));
    expect(out[1].y).toBe(story);
    const params = {
      cols: 12,
      margin: [12, 12] as [number, number],
      maxRows: Infinity,
      rowHeight: 50,
      containerWidth: 1200,
      containerPadding: [0, 0] as [number, number],
    };
    const a = calcGridItemPosition(params, 0, out[0].y, 12, out[0].h);
    const b = calcGridItemPosition(params, 0, out[1].y, 6, out[1].h);
    expect(a.height).toBe(300);
    expect(b.top - (a.top + a.height)).toBe(12);
  });

  it("keeps x and w, the caller's order, and does not mutate its input", () => {
    const items = [it2("below", 2, 9, 4, 4), it2("story", 0, 0, 6, 9)];
    const out = reflowColumns(items, new Map([["story", 5]]));
    expect(out.map((i) => [i.i, i.x, i.w, i.y])).toEqual([
      ["below", 2, 4, 5],
      ["story", 0, 6, 0],
    ]);
    expect(items[0].y).toBe(9);
  });

  it("leaves every item in place when no height changes", () => {
    const items = [
      it2("a", 0, 0, 6, 3),
      it2("b", 6, 0, 6, 5),
      it2("c", 0, 3, 6, 2),
      it2("d", 0, 7, 12, 2),
    ];
    expect(reflowColumns(items, new Map())).toEqual(items);
  });
});

describe("storyStackEntries", () => {
  const a = panel("a", "Launch");
  const b = panel("b", "Notes");
  const c = panel("c", "Launch", "image");
  const d = panel("d", "Other");
  const items = [
    item("a", 0, 0, 2, 4),
    item("c", 0, 4, 2, 4),
    item("b", 0, 8, 2, 4),
    item("d", 0, 12, 2, 4),
  ];

  it("puts a story at its first member's place in the stack order, members in composite order", () => {
    const ordered = [a, c, b, d];
    const entries = storyStackEntries(ordered, computeStoryGroups(ordered, items));
    expect(entries.map((e) => e.key)).toEqual(["story:a", "b", "d"]);
    const story = entries[0];
    expect(story.kind === "story" && story.members.map((p) => p.id)).toEqual(["c", "a"]);
  });

  it("is one entry per panel, in order, with no groups", () => {
    const ordered = [a, c, b, d];
    expect(storyStackEntries(ordered, []).map((e) => e.key)).toEqual(["a", "c", "b", "d"]);
  });
});

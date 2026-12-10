// POC story panels, layout edit mode: the pure mapping between the one composite item RGL edits and the members' own
// integer items that are stored.
import type { Panel } from "../../../types/panel";
import { makeOutputPanel } from "../../../../../test/panelFixtures";
import { computeStoryGroups } from "./storyGroups";
import {
  compositeEditItems,
  compositeMinSize,
  expandCompositeItems,
  placeMembers,
  type GridItem,
} from "./storyEditLayout";
import { compactWithStories } from "./storyTidy";
import { compactLayout } from "../../../../dashboards/state/breakpointLayout";

const panel = (id: string, title: string) => makeOutputPanel({ id, dashboardId: "d1", title });
const rgl = (i: string, x: number, y: number, w: number, h: number): GridItem => ({
  i,
  x,
  y,
  w,
  h,
  minW: Math.min(2, w),
  minH: 2,
});
const asStored = (items: GridItem[]) =>
  items.map(({ i, x, y, w, h }) => ({ panelId: i, x, y, w, h }));

// "Rate" is two side-by-side members; "Other" sits below them.
const panels = [panel("a", "Rate"), panel("b", "Rate"), panel("c", "Other")];
const items = [rgl("a", 0, 0, 6, 5), rgl("b", 6, 0, 6, 5), rgl("c", 0, 5, 6, 4)];
const groups = computeStoryGroups(panels, asStored(items));
const memberItems = new Map(items.map((item) => [item.i, item]));
const ints = (list: GridItem[]) =>
  list.every((m) => [m.x, m.y, m.w, m.h].every((v) => Number.isInteger(v)));

describe("story edit layout (POC)", () => {
  it("edits a story as one item at its members' whole-row box", () => {
    const edit = compositeEditItems(items, groups);
    expect(edit.map((item) => item.i).sort()).toEqual(["c", "story:a"]);
    expect(edit.find((item) => item.i === "story:a")).toMatchObject({ x: 0, y: 0, w: 12, h: 5 });
  });

  it("a moved composite becomes every member moved by the same integer delta, and other items pass through", () => {
    const reported = [rgl("c", 0, 5, 6, 4), { i: "story:a", x: 0, y: 9, w: 12, h: 5 }];
    const out = expandCompositeItems(reported, groups, memberItems);
    expect(out.map(({ i, x, y, w, h }) => ({ i, x, y, w, h }))).toEqual([
      { i: "c", x: 0, y: 5, w: 6, h: 4 },
      { i: "a", x: 0, y: 9, w: 6, h: 5 },
      { i: "b", x: 6, y: 9, w: 6, h: 5 },
    ]);
    expect(out.some((item) => item.i.startsWith("story:"))).toBe(false);
  });

  it("a resize scales members proportionally in whole units: side by side 6|6 at width 8 is 4|4, image 3 over text 2 at height 10 is 6 over 4", () => {
    const side = placeMembers([rgl("a", 0, 0, 6, 5), rgl("b", 6, 0, 6, 5)], groups[0].box, {
      x: 2,
      y: 0,
      w: 8,
      h: 5,
    });
    expect(side.map(({ x, w }) => [x, w])).toEqual([
      [2, 4],
      [6, 4],
    ]);
    const stacked = placeMembers(
      [rgl("img", 0, 0, 12, 3), rgl("txt", 0, 3, 12, 2)],
      { x: 0, y: 0, w: 12, h: 5 },
      { x: 0, y: 0, w: 12, h: 10 },
    );
    expect(stacked.map(({ y, h }) => [y, h])).toEqual([
      [0, 6],
      [6, 4],
    ]);
    expect(ints([...side, ...stacked])).toBe(true);
  });

  it("an odd split rounds shared edges once, so members still touch and fill the box", () => {
    const out = placeMembers(
      [rgl("a", 0, 0, 4, 5), rgl("b", 4, 0, 4, 5), rgl("c", 8, 0, 4, 5)],
      { x: 0, y: 0, w: 12, h: 5 },
      { x: 0, y: 0, w: 7, h: 5 },
    );
    expect(out.map(({ x, w }) => [x, w])).toEqual([
      [0, 2],
      [2, 3],
      [5, 2],
    ]);
  });

  it("the composite's minimum keeps every member at or above its own minimum, and a too-small report only moves", () => {
    const min = compositeMinSize([rgl("a", 0, 0, 6, 5), rgl("b", 6, 0, 6, 5)], groups[0].box);
    expect(min).toEqual({ minW: 4, minH: 2 });
    const out = expandCompositeItems(
      [{ i: "story:a", x: 0, y: 3, w: 2, h: 5 }],
      groups,
      memberItems,
    );
    expect(out.map(({ i, x, y, w }) => [i, x, y, w])).toEqual([
      ["a", 0, 3, 6],
      ["b", 6, 3, 6],
    ]);
  });

  it("the composite covers its whole box, gaps included, so preventCollision keeps a foreign panel out of it", () => {
    // An L of three "Rate" members leaves the bottom-right cell of the box empty.
    const lPanels = [panel("p", "Rate"), panel("q", "Rate"), panel("r", "Rate")];
    const l = [rgl("p", 0, 0, 6, 3), rgl("q", 6, 0, 6, 3), rgl("r", 0, 3, 6, 3)];
    const lGroups = computeStoryGroups(lPanels, asStored(l));
    expect(lGroups).toHaveLength(1);
    const block = compositeEditItems(l, lGroups).find((item) => item.i.startsWith("story:"));
    expect(block).toMatchObject({ x: 0, y: 0, w: 12, h: 6 });
    // The members land back inside the moved box only: the story re-forms at its new place.
    const moved = expandCompositeItems(
      [{ ...(block as GridItem), y: 10 }],
      lGroups,
      new Map(l.map((item) => [item.i, item])),
    );
    const again = computeStoryGroups(lPanels, asStored(moved as GridItem[]));
    expect(again).toHaveLength(1);
    expect(again[0].box).toEqual({ x: 0, y: 10, w: 12, h: 6 });
  });

  it("Tidy compacts a story as one block, so its members move together and stay a story", () => {
    // Column 0-5 is free above "a"'s row but 6-11 is not: compacting per item would pull "a" up alone and split them.
    const tidyPanels = [panel("a", "Rate"), panel("b", "Rate"), panel("x", "Other")];
    const stored = [
      { panelId: "x", x: 6, y: 0, w: 6, h: 2 },
      { panelId: "a", x: 0, y: 4, w: 6, h: 3 },
      { panelId: "b", x: 6, y: 4, w: 6, h: 3 },
    ];
    const compact = (list: readonly (typeof stored)[number][]) => compactLayout(list, 12);
    // Per item, "a" would rise to row 0 and "b" stop at row 2: the story would split.
    const perItem = compact(stored);
    expect(perItem.find((i) => i.panelId === "a")?.y).toBe(0);
    expect(perItem.find((i) => i.panelId === "b")?.y).toBe(2);
    const out = compactWithStories(stored, tidyPanels, compact);
    expect(out.find((i) => i.panelId === "a")?.y).toBe(2);
    expect(out.find((i) => i.panelId === "b")?.y).toBe(2);
    expect(out.some((i) => i.panelId.startsWith("story:"))).toBe(false);
  });

  it("tidy never forms an automatic story out of a stored group's members (CR 7)", () => {
    const members = [
      { id: "m1", title: "Pair", type: "markdown", config: {} },
      { id: "m2", title: "Pair", type: "markdown", config: {} },
      {
        id: "g",
        title: "Held",
        type: "group",
        config: { members: [{ panelId: "m1" }, { panelId: "m2" }], arrangement: "auto" },
      },
    ] as unknown as Panel[];
    const entries = [
      { panelId: "m1", x: 0, y: 0, w: 6, h: 2 },
      { panelId: "m2", x: 6, y: 0, w: 6, h: 2 },
    ];
    const compact = jest.fn((items: readonly (typeof entries)[number][]) => [...items]);
    compactWithStories(entries, members, compact);
    // not merged: compact sees the two entries as they are, no composite block
    expect(compact).toHaveBeenCalledWith(entries);
  });
});

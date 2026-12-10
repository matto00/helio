import { editToStored, toEditLayout, type EditItem } from "./groupEditMap";

const item = (i: string, x: number, y: number, w: number, h: number): EditItem => ({
  i,
  x,
  y,
  w,
  h,
});
const byId = (items: readonly EditItem[], id: string) =>
  items.find((it) => it.i === id) as EditItem;

describe("toEditLayout (forward map)", () => {
  it("keeps stored h when it already covers the content and shifts nothing", () => {
    const stored = [item("g", 0, 0, 12, 6), item("z", 0, 6, 12, 3)];
    expect(toEditLayout(stored, { g: 4 })).toEqual(stored);
  });

  it("grows a group to the ceiled content rows and pushes the items below by that delta, keeping gaps", () => {
    const stored = [item("g", 0, 0, 6, 5), item("z", 0, 6, 12, 3), item("side", 6, 0, 6, 2)];
    const out = toEditLayout(stored, { g: 11.2 });
    expect(byId(out, "g")).toMatchObject({ y: 0, h: 12 });
    expect(byId(out, "z").y).toBe(13); // gap of 1 row kept: 12 + 1
    expect(byId(out, "side")).toMatchObject({ y: 0, h: 2 });
  });

  it("pushes cumulatively through two groups in one column", () => {
    const stored = [item("g1", 0, 0, 12, 4), item("g2", 0, 4, 12, 4), item("z", 0, 8, 12, 2)];
    const out = toEditLayout(stored, { g1: 6, g2: 7 });
    expect(byId(out, "g2").y).toBe(6);
    expect(byId(out, "z").y).toBe(6 + 7);
  });
});

describe("editToStored (inverse)", () => {
  const stored = [item("g", 0, 0, 6, 5), item("z", 0, 5, 12, 3), item("y", 6, 0, 6, 2)];
  const contentRows = { g: 15 };

  it("leaves every untouched item's stored coordinates unchanged", () => {
    const display = toEditLayout(stored, contentRows).map((it) =>
      it.i === "y" ? { ...it, x: 6, y: 1 } : it,
    );
    const next = editToStored(stored, display, "y", contentRows);
    expect(next).not.toBeNull();
    expect(byId(next!, "g")).toEqual(byId(stored, "g"));
    expect(byId(next!, "z")).toEqual(byId(stored, "z"));
    expect(byId(next!, "y")).toMatchObject({ x: 6, y: 1 });
  });

  it("round trip: the gesture item's forward-mapped display position equals where it was dropped", () => {
    const display = toEditLayout(stored, contentRows).map((it) =>
      it.i === "z" ? { ...it, y: 20 } : it,
    );
    const next = editToStored(stored, display, "z", contentRows)!;
    expect(next).not.toBeNull();
    expect(byId(toEditLayout(next, contentRows), "z").y).toBe(20);
  });

  it("a group drag keeps its stored h", () => {
    const dragged = toEditLayout(stored, contentRows).map((it) =>
      it.i === "g" ? { ...it, x: 0, y: 0 } : it,
    );
    expect(byId(editToStored(stored, dragged, "g", contentRows)!, "g").h).toBe(5);
  });

  it("a group resize stores the display h as the new minimum", () => {
    const solo = [item("g", 0, 0, 6, 5), item("y", 6, 0, 6, 2)];
    const resized = toEditLayout(solo, contentRows).map((it) =>
      it.i === "g" ? { ...it, h: 18 } : it,
    );
    expect(byId(editToStored(solo, resized, "g", contentRows)!, "g").h).toBe(18);
  });

  it("REJECTS a drop that is free in display coordinates but collides in stored ones (named case)", () => {
    // G (column A) pushes full-width Z from stored 5..8 down to display 15..18; Y dropped in column B at
    // display 6..12 is free there, but stored 6..12 overlaps Z at 5..8.
    const display = toEditLayout(stored, contentRows).map((it) =>
      it.i === "y" ? { ...it, x: 6, y: 6, h: 6 } : it,
    );
    expect(editToStored(stored, display, "y", contentRows)).toBeNull();
  });
});

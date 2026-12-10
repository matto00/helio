import type { Panel } from "../../../types/panel";
import { resolveStoredArrangement, storedGroupStoryRoles, storedStoryGroups } from "./storedGroups";

const member = (id: string, type: string, title = id) =>
  ({ id, type, title, config: {} }) as unknown as Panel;
const group = (
  id: string,
  members: Array<{ panelId: string; role?: string }>,
  arrangement = "auto",
) => ({ id, type: "group", title: id, config: { members, arrangement } }) as unknown as Panel;
const item = (panelId: string, w: number) => ({ panelId, x: 0, y: 0, w, h: 6 });

describe("storedStoryGroups lg-equivalent columns", () => {
  it("scales the group's width to the 12-column lg grid by the breakpoint's column count", () => {
    const panels = [
      member("a", "image"),
      member("b", "markdown"),
      group("g", [{ panelId: "a" }, { panelId: "b" }]),
    ];
    expect(storedStoryGroups(panels, [item("g", 12)], 12)[0].stored?.lgColumns).toBe(12);
    expect(storedStoryGroups(panels, [item("g", 5)], 10)[0].stored?.lgColumns).toBe(6);
    expect(storedStoryGroups(panels, [item("g", 3)], 6)[0].stored?.lgColumns).toBe(6);
  });
});

describe("resolveStoredArrangement (task 6.1: no stored auto is mapped to stack)", () => {
  it("auto draws the text beside the image at 8+ lg columns and under it below", () => {
    expect(resolveStoredArrangement("auto", true, 12)).toBe("media-left");
    expect(resolveStoredArrangement("auto", true, 6)).toBe("stack");
    expect(resolveStoredArrangement("auto", false, 12)).toBe("stack");
  });
  it("a chosen arrangement is kept as chosen", () => {
    expect(resolveStoredArrangement("overlay", true, 4)).toBe("overlay");
    expect(resolveStoredArrangement("media-right", true, 12)).toBe("media-right");
    expect(resolveStoredArrangement("stack", true, 12)).toBe("stack");
  });
});

describe("storedGroupStoryRoles (the ticket's role defaults reach the card)", () => {
  const members = [
    member("img", "image"),
    member("txt", "markdown"),
    member("tbl", "output"),
    member("kpi", "output"),
  ];
  const kind = (id: string) => ({ tbl: "table", kpi: "metric" })[id];

  it("uses the kind default when the stored role is absent", () => {
    const roles = storedGroupStoryRoles(members, new Map(), kind);
    expect(roles.get("img")).toBe("media"); // hero image
    expect(roles.get("txt")).toBe("text"); // body
    expect(roles.get("tbl")).toBe("table"); // detail
    expect(roles.get("kpi")).toBe("metric"); // headline
  });

  it("a stored role wins over the default", () => {
    const roles = storedGroupStoryRoles(
      members,
      new Map([
        ["txt", "supporting" as const],
        ["tbl", "headline" as const],
      ]),
      kind,
    );
    // A supporting member is sized by its kind (markdown: text), never a fixed "other" slot.
    expect(roles.get("txt")).toBe("text");
    expect(roles.get("tbl")).toBe("metric");
  });
});

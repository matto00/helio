import type { Panel } from "../types/panel";
import { gridPanels, groupMemberIds } from "./gridPanels";

const panel = (id: string, type: string, config: unknown = {}) =>
  ({ id, type, config }) as unknown as Panel;

describe("gridPanels", () => {
  const a = panel("a", "text");
  const b = panel("b", "markdown");
  const c = panel("c", "image");
  const g = panel("g", "group", {
    members: [{ panelId: "a" }, { panelId: "b" }],
    arrangement: "auto",
  });

  it("excludes every member of a stored group but keeps the group and the rest", () => {
    expect(gridPanels([a, b, c, g]).map((p) => p.id)).toEqual(["c", "g"]);
  });

  it("returns the same list when no group exists", () => {
    expect(gridPanels([a, b, c])).toEqual([a, b, c]);
  });

  it("a dangling member id (no such panel) changes nothing", () => {
    const dangling = panel("g2", "group", {
      members: [{ panelId: "gone" }, { panelId: "c" }],
      arrangement: "auto",
    });
    expect(gridPanels([a, c, dangling]).map((p) => p.id)).toEqual(["a", "g2"]);
    expect(groupMemberIds([a, c, dangling])).toEqual(new Set(["gone", "c"]));
  });
});

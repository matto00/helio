import { readFileSync } from "fs";
import { resolve } from "path";
import type { GroupPanel } from "./panel";
import type { GroupArrangement, GroupRole } from "./panelConfigs";
import { gridPanels } from "../state/gridPanels";

/** Client half of the HEL-2028 seam. `PanelGroupSeamSpec` (backend) runs the real routes and must write exactly these
 *  files (ids normalised to g1/m1/m2/m3); here the client proves its types and helpers accept that wire shape. */
const read = (name: string) =>
  JSON.parse(
    readFileSync(
      resolve(__dirname, "../../../../../shared-test-fixtures/panel-group", name),
      "utf8",
    ),
  ) as Omit<GroupPanel, "id"> & {
    warnings?: string[];
    dashboardLayout?: {
      layout: Record<"lg" | "md" | "sm" | "xs", { panelId: string }[]>;
      layoutVersion: number;
    };
  };

const ROLES: GroupRole[] = ["hero", "headline", "body", "detail", "supporting"];
const ARRANGEMENTS: GroupArrangement[] = ["auto", "stack", "media-left", "media-right", "overlay"];

describe("panel group wire shape (server fixtures)", () => {
  it("create: a group with roles, the default arrangement, the hero warning and the stored layout", () => {
    const created = read("create-201.json");
    expect(created.type).toBe("group");
    expect(created.config.arrangement).toBe("auto");
    expect(created.config.members.map((m) => m.panelId)).toEqual(["m1", "m2"]);
    for (const m of created.config.members) expect(ROLES).toContain(m.role);
    expect(created.warnings).toHaveLength(1);
    const lgIds = created.dashboardLayout?.layout.lg.map((i) => i.panelId) ?? [];
    expect(lgIds).toContain("g1");
    expect(lgIds).not.toContain("m1"); // members left the grid
  });

  it("members patch: the removed member is back on the grid, the added one is not", () => {
    const patched = read("members-patch-200.json");
    const ids = patched.dashboardLayout?.layout.lg.map((i) => i.panelId) ?? [];
    expect(ids).toEqual(expect.arrayContaining(["g1", "m2"]));
    expect(ids).not.toContain("m3");
    expect(patched.warnings).toBeUndefined();
  });

  it("arrangement patch: a known arrangement and no layout echo", () => {
    const arranged = read("arrangement-patch-200.json");
    expect(ARRANGEMENTS).toContain(arranged.config.arrangement);
    expect(arranged.dashboardLayout).toBeUndefined();
  });

  it("gridPanels drops exactly the members the server listed", () => {
    const g = { ...read("create-201.json"), id: "g1" } as GroupPanel;
    const members = g.config.members.map(
      (m) => ({ id: m.panelId, type: "text", config: { content: "" } }) as never,
    );
    expect(gridPanels([g, ...members]).map((p) => p.id)).toEqual(["g1"]);
  });
});

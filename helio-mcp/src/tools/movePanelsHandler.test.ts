/**
 * HEL-1768 — `move_panels` handler: patch semantics, live-panel check, guarded rebase-retry and the
 * move_panels conflict result. Exercises the zod-free handler against a fake `HelioApi` that keeps a
 * mutable "server" dashboard; a hook can mutate it just before a PATCH to model a concurrent writer.
 */

import type { HelioApi } from "../helioApi.js";
import { HelioLayoutConflictError } from "../httpClient.js";
import { movePanelsHandler } from "./movePanelsHandler.js";

type Item = { panelId: string; x: number; y: number; w: number; h: number };
type Layout = Record<"lg" | "md" | "sm" | "xs", Item[]>;

function layoutOf(items: Item[]): Layout {
  return { lg: items, md: items, sm: items, xs: items };
}

const A: Item = { panelId: "A", x: 0, y: 0, w: 4, h: 3 };
const B: Item = { panelId: "B", x: 4, y: 0, w: 4, h: 3 };
const C: Item = { panelId: "C", x: 8, y: 0, w: 4, h: 3 };

interface Server {
  layout: Layout;
  version: number;
  panels: string[];
}

/** `beforePatch(n, server)` runs just before the n-th PATCH is evaluated (1-based). */
function fakeApi(server: Server, beforePatch?: (n: number, s: Server) => void) {
  const patches: { layout: Partial<Layout>; expected: number }[] = [];
  const dash = () => ({
    id: "d",
    name: "D",
    layout: structuredClone(server.layout),
    layoutVersion: server.version,
  });
  const api = {
    getDashboard: async () => ({ ...dash(), panels: server.panels.map((id) => ({ id })) }),
    updateDashboardLayout: async (_id: string, layout: Partial<Layout>, expected: number) => {
      patches.push({ layout, expected });
      beforePatch?.(patches.length, server);
      if (expected !== server.version) {
        throw new HelioLayoutConflictError(
          "/api/dashboards/d",
          "layout changed",
          dash() as never,
          expected,
        );
      }
      server.layout = { ...server.layout, ...layout } as Layout;
      server.version += 1;
      return dash();
    },
  } as unknown as HelioApi;
  return { api, patches };
}

const fresh = (): Server => ({ layout: layoutOf([A, B, C]), version: 5, panels: ["A", "B", "C"] });

function bump(s: Server, panelId: string, patch: Partial<Item>) {
  for (const bp of ["lg", "md", "sm", "xs"] as const) {
    s.layout[bp] = s.layout[bp].map((i) => (i.panelId === panelId ? { ...i, ...patch } : i));
  }
  s.version += 1;
}

describe("movePanelsHandler: patch semantics", () => {
  it("moves one panel: one PATCH, only lg, named fields change, others stay", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server);
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", x: 2, y: 5 }],
    });
    expect(patches).toHaveLength(1);
    expect(patches[0]!.expected).toBe(5);
    expect(Object.keys(patches[0]!.layout)).toEqual(["lg"]);
    expect(patches[0]!.layout.lg).toEqual([{ panelId: "A", x: 2, y: 5, w: 4, h: 3 }, B, C]);
    expect("dashboard" in result && result.dashboard.layoutVersion).toBe(6);
  });

  it("applies several breakpoints from `layouts` and leaves unnamed ones unsent", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server);
    await movePanelsHandler(api, {
      dashboardId: "d",
      layouts: { xs: [{ panelId: "B", w: 2 }], md: [{ panelId: "C", h: 9 }] },
    });
    expect(Object.keys(patches[0]!.layout).sort()).toEqual(["md", "xs"]);
    expect(patches[0]!.layout.xs).toEqual([A, { ...B, w: 2 }, C]);
    expect(patches[0]!.layout.md).toEqual([A, B, { ...C, h: 9 }]);
  });

  it("requires all four fields for a panel absent from the breakpoint, and sends nothing", async () => {
    const server = fresh();
    server.layout.xs = [A, B];
    const { api, patches } = fakeApi(server);
    await expect(
      movePanelsHandler(api, {
        dashboardId: "d",
        items: [{ panelId: "C", w: 2 }],
        breakpoint: "xs",
      }),
    ).rejects.toThrow(/C.*xs|xs.*C/);
    expect(patches).toHaveLength(0);
  });

  it("accepts a full item for a panel absent from the breakpoint", async () => {
    const server = fresh();
    server.layout.xs = [A, B];
    const { api, patches } = fakeApi(server);
    await movePanelsHandler(api, {
      dashboardId: "d",
      breakpoint: "xs",
      items: [{ panelId: "C", x: 0, y: 3, w: 2, h: 3 }],
    });
    expect(patches[0]!.layout.xs).toEqual([A, B, { panelId: "C", x: 0, y: 3, w: 2, h: 3 }]);
  });

  it("refuses an id that is not a live panel (ghost item in layout), sending nothing", async () => {
    const server = fresh();
    server.panels = ["A", "B"]; // C deleted; its ghost item is still stored
    const { api, patches } = fakeApi(server);
    await expect(
      movePanelsHandler(api, { dashboardId: "d", items: [{ panelId: "C", x: 1, y: 1 }] }),
    ).rejects.toThrow(/C/);
    expect(patches).toHaveLength(0);
  });

  it("rejects an item that changes nothing and duplicate panel ids in one breakpoint", async () => {
    const { api, patches } = fakeApi(fresh());
    await expect(
      movePanelsHandler(api, { dashboardId: "d", items: [{ panelId: "A" }] }),
    ).rejects.toThrow(/at least one/);
    await expect(
      movePanelsHandler(api, {
        dashboardId: "d",
        items: [
          { panelId: "A", x: 1 },
          { panelId: "A", y: 1 },
        ],
      }),
    ).rejects.toThrow(/duplicate|more than once/i);
    expect(patches).toHaveLength(0);
  });

  it("reports a named panel the returned layout does not carry (never a silent success)", async () => {
    const server = fresh();
    const { api } = fakeApi(server);
    const real = api.updateDashboardLayout.bind(api);
    (api as unknown as { updateDashboardLayout: unknown }).updateDashboardLayout = async (
      ...args: Parameters<typeof real>
    ) => {
      const out = await real(...args);
      return { ...out, layout: layoutOf([A, B, C]) }; // server dropped the change
    };
    await expect(
      movePanelsHandler(api, { dashboardId: "d", items: [{ panelId: "A", x: 7 }] }),
    ).rejects.toThrow(/A/);
  });
});

describe("movePanelsHandler: rebase-retry", () => {
  it("a concurrent move of another panel survives the retry", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server, (n, s) => {
      if (n === 1) bump(s, "B", { y: 9 });
    });
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", x: 1 }],
    });
    expect(patches).toHaveLength(2);
    expect(patches[1]!.expected).toBe(6);
    expect(patches[1]!.layout.lg).toEqual([{ ...A, x: 1 }, { ...B, y: 9 }, C]);
    expect("dashboard" in result).toBe(true);
    expect(server.layout.lg.find((i) => i.panelId === "B")!.y).toBe(9);
  });

  it("a concurrent move of a named panel is surfaced, with no further PATCH", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server, (n, s) => {
      if (n === 1) bump(s, "A", { x: 6 });
    });
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", y: 4 }],
    });
    expect(patches).toHaveLength(1);
    expect(result).toMatchObject({
      conflict: {
        error: "layout_conflict",
        reason: "named_panel_changed",
        changedPanelIds: ["A"],
        attempts: 1,
        currentLayoutVersion: 6,
      },
    });
    const c = (result as { conflict: { nextStep: string; dashboard: { layoutVersion: number } } })
      .conflict;
    expect(c.dashboard.layoutVersion).toBe(6);
    expect(c.nextStep).toContain("move_panels");
    expect(c.nextStep).not.toMatch(/was not retried/i);
  });

  it("a concurrent delete of a named panel (item removed) is surfaced", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server, (n, s) => {
      if (n === 1) {
        for (const bp of ["lg", "md", "sm", "xs"] as const) {
          s.layout[bp] = s.layout[bp].filter((i) => i.panelId !== "A");
        }
        s.version += 1;
      }
    });
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", x: 1 }],
    });
    expect(patches).toHaveLength(1);
    expect(result).toMatchObject({ conflict: { reason: "named_panel_changed" } });
  });

  it("stops after 3 PATCHes when every conflict touches only unnamed panels", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server, (_n, s) => bump(s, "B", { y: s.version }));
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", x: 1 }],
    });
    expect(patches).toHaveLength(3);
    expect(result).toMatchObject({
      conflict: { reason: "attempts_exhausted", attempts: 3 },
    });
  });
});

describe("movePanelsHandler: strict mode (expectedLayoutVersion)", () => {
  it("returns layout_conflict without writing when the live version differs", async () => {
    const { api, patches } = fakeApi(fresh());
    const result = await movePanelsHandler(api, {
      dashboardId: "d",
      items: [{ panelId: "A", x: 1 }],
      expectedLayoutVersion: 4,
    });
    expect(patches).toHaveLength(0);
    expect(result).toMatchObject({
      conflict: { reason: "version_mismatch", attempts: 0, currentLayoutVersion: 5 },
    });
  });

  it("sends one PATCH when the version matches and surfaces a 409 without retrying", async () => {
    const server = fresh();
    const { api, patches } = fakeApi(server, (_n, s) => bump(s, "B", { y: 2 }));
    await expect(
      movePanelsHandler(api, {
        dashboardId: "d",
        items: [{ panelId: "A", x: 1 }],
        expectedLayoutVersion: 5,
      }),
    ).rejects.toBeInstanceOf(HelioLayoutConflictError);
    expect(patches).toHaveLength(1);
  });
});

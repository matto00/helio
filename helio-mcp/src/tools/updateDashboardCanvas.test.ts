/**
 * HEL-2084 — `update_dashboard` sets, keeps and clears a dashboard's background canvas.
 *   set    : `appearance.canvas` is an object, sent unchanged.
 *   clear  : `appearance.canvas: null` sends an appearance with NO `canvas` (the server replaces, so that clears it).
 *   keep   : `appearance` without the `canvas` key resends the stored canvas, read from the dashboards LIST record
 *            (paged, never `/export`); a dashboard that is not found fails closed and sends no PATCH.
 * Imports the zod-free `scheduleTools.ts` (not `write.ts`, see `write.test.ts`'s header).
 */

import type { HelioApi } from "../helioApi.js";
import type { DashboardCanvas } from "../types.js";
import { UPDATE_DASHBOARD_DESCRIPTION, updateDashboardHandler } from "./scheduleTools.js";

type Canvas = DashboardCanvas;
interface Item {
  id: string;
  appearance: { background: string; gridBackground: string; canvas?: Canvas };
}

const gradient: Canvas = { kind: "gradient", stops: ["#9ca3af", "#a1a1aa"], direction: "radial" };
const texture: Canvas = { kind: "texture", texture: "paper" };
const image: Canvas = {
  kind: "image",
  uploadId: "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90",
  fit: "cover",
};

function fakeApi(items: Item[]) {
  const patches: { dashboardId: string; input: unknown }[] = [];
  const listCalls: { limit?: number; offset?: number }[] = [];
  const api = {
    listDashboards: async (limit = 200, offset = 0) => {
      listCalls.push({ limit, offset });
      return { items: items.slice(offset, offset + limit), total: items.length, offset, limit };
    },
    getDashboardSnapshot: async () => {
      throw new Error("the keep-read must not call /export");
    },
    getDashboard: async () => {
      throw new Error("the keep-read must not call getDashboard");
    },
    updateDashboard: async (dashboardId: string, input: unknown) => {
      patches.push({ dashboardId, input });
      return { id: dashboardId };
    },
  } as unknown as HelioApi;
  return { api, patches, listCalls };
}

const colours = { background: "#111111", gridBackground: "#222222" };
const stored = (canvas?: Canvas): Item => ({
  id: "d1",
  appearance: { background: "#000000", gridBackground: "#000000", ...(canvas ? { canvas } : {}) },
});

describe("update_dashboard canvas", () => {
  it.each([
    ["gradient", gradient],
    ["texture", texture],
    ["image", image],
  ])("sends a %s canvas unchanged, with no keep-read", async (_name, canvas) => {
    const { api, patches, listCalls } = fakeApi([stored()]);
    await updateDashboardHandler(api, { dashboardId: "d1", appearance: { ...colours, canvas } });
    expect(patches).toEqual([{ dashboardId: "d1", input: { appearance: { ...colours, canvas } } }]);
    expect(listCalls).toEqual([]);
  });

  it("clears with canvas: null by sending an appearance with no canvas key, and does not read", async () => {
    const { api, patches, listCalls } = fakeApi([stored(gradient)]);
    await updateDashboardHandler(api, {
      dashboardId: "d1",
      appearance: { ...colours, canvas: null },
    });
    expect(patches).toHaveLength(1);
    const sent = patches[0]?.input as { appearance: Record<string, unknown> };
    expect(sent.appearance).toEqual(colours);
    expect("canvas" in sent.appearance).toBe(false);
    expect(listCalls).toEqual([]);
  });

  it("keeps the stored canvas on a colour-only call", async () => {
    const { api, patches } = fakeApi([stored(gradient)]);
    await updateDashboardHandler(api, { dashboardId: "d1", appearance: colours });
    expect(patches).toEqual([
      { dashboardId: "d1", input: { appearance: { ...colours, canvas: gradient } } },
    ]);
  });

  it("sends no canvas on a colour-only call when the dashboard has none", async () => {
    const { api, patches } = fakeApi([stored()]);
    await updateDashboardHandler(api, { dashboardId: "d1", appearance: colours });
    expect(patches).toEqual([{ dashboardId: "d1", input: { appearance: colours } }]);
  });

  it("finds the dashboard on the second list page", async () => {
    const filler: Item[] = Array.from({ length: 200 }, (_, i) => ({
      id: `other-${i}`,
      appearance: { background: "#000000", gridBackground: "#000000" },
    }));
    const { api, patches, listCalls } = fakeApi([...filler, stored(image)]);
    await updateDashboardHandler(api, { dashboardId: "d1", appearance: colours });
    expect(listCalls.map((c) => c.offset)).toEqual([0, 200]);
    expect(patches).toEqual([
      { dashboardId: "d1", input: { appearance: { ...colours, canvas: image } } },
    ]);
  });

  it("fails closed when the dashboard is not in the list: an error and no PATCH", async () => {
    const { api, patches } = fakeApi([{ ...stored(gradient), id: "someone-else" }]);
    await expect(
      updateDashboardHandler(api, { dashboardId: "d1", appearance: colours }),
    ).rejects.toThrow(/d1/);
    expect(patches).toEqual([]);
  });

  it("sends no appearance and reads nothing on a name-only call", async () => {
    const { api, patches, listCalls } = fakeApi([stored(gradient)]);
    await updateDashboardHandler(api, { dashboardId: "d1", name: "Renamed" });
    expect(patches).toEqual([{ dashboardId: "d1", input: { name: "Renamed" } }]);
    expect(listCalls).toEqual([]);
  });

  it("surfaces a server refusal of a foreign upload as the rejection", async () => {
    const refusal = new Error("status 400: canvas.uploadId does not name an image you can use");
    const api = {
      updateDashboard: async () => {
        throw refusal;
      },
    } as unknown as HelioApi;
    await expect(
      updateDashboardHandler(api, { dashboardId: "d1", appearance: { ...colours, canvas: image } }),
    ).rejects.toBe(refusal);
  });

  it("states set, keep, clear and the race in its description, within the description cap", () => {
    for (const word of ["canvas", "null", "keeps", "gradient", "texture", "image", "last"]) {
      expect(UPDATE_DASHBOARD_DESCRIPTION).toContain(word);
    }
    expect(UPDATE_DASHBOARD_DESCRIPTION.length).toBeLessThanOrEqual(4096);
  });
});

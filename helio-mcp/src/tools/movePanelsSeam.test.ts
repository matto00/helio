/**
 * HEL-1768 — `move_panels` and sized `create_content_panel` through a REAL MCP client/server pair,
 * the real `HelioApi`/`HelioHttpClient`, and a fake `fetch` standing in for the backend.
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import type { HelioConfig } from "../config.js";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient, type HelioRequestInit } from "../httpClient.js";
import { createServer } from "../server.js";
import { listRegisteredTools } from "../testing/serverSurface.js";

const config = { baseUrl: "https://helio.test", pat: "pat" } as HelioConfig;

const item = (panelId: string, x: number) => ({ panelId, x, y: 0, w: 4, h: 3 });
const layout = { lg: [item("A", 0), item("B", 4)], md: [], sm: [], xs: [] };
const RECORD = { id: "dash-1", name: "D", layoutVersion: 7, layout, accessRole: "owner" };

type Handler = (
  url: string,
  init: HelioRequestInit,
  n: number,
) => { status: number; body: unknown };

function reply(status: number, body: unknown) {
  return {
    status,
    statusText: String(status),
    ok: status >= 200 && status < 300,
    headers: { get: () => null },
    json: async () => body,
    text: async () => (body === undefined ? "" : JSON.stringify(body)),
  } as unknown as Response;
}

/** Default reads: dashboard list, export snapshot (panels A and B). */
function backend(over: Handler): Handler {
  return (url, init, n) => {
    if (init.method === "GET" && url.includes("/api/dashboards?")) {
      return { status: 200, body: { items: [RECORD], total: 1 } };
    }
    if (init.method === "GET" && url.endsWith("/export")) {
      return { status: 200, body: { panels: [{ id: "A" }, { id: "B" }] } };
    }
    return over(url, init, n);
  };
}

async function connect(handler: Handler) {
  const calls: { url: string; method: string; body: unknown }[] = [];
  const fetchImpl = async (url: string, init: HelioRequestInit) => {
    calls.push({
      url,
      method: init.method,
      body: typeof init.body === "string" ? JSON.parse(init.body) : undefined,
    });
    const r = handler(url, init, calls.length);
    return reply(r.status, r.body);
  };
  const api = new HelioApi(new HelioHttpClient(config, { fetchImpl }));
  const server = createServer(api);
  const [ct, st] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "t", version: "0" });
  await Promise.all([server.connect(st), client.connect(ct)]);
  return { client, calls, close: () => Promise.all([client.close(), server.close()]) };
}

const text = (r: Awaited<ReturnType<Client["callTool"]>>) =>
  (r.content as { text: string }[])[0]!.text;
const patches = <T extends { method: string }>(calls: T[]) =>
  calls.filter((c) => c.method === "PATCH");

describe("move_panels (seam)", () => {
  it("moves one panel without a version or the full list; result carries the new version", async () => {
    const { client, calls, close } = await connect(
      backend(() => ({
        status: 200,
        body: {
          ...RECORD,
          layoutVersion: 8,
          layout: { ...layout, lg: [item("A", 2), item("B", 4)] },
        },
      })),
    );
    try {
      const result = await client.callTool({
        name: "move_panels",
        arguments: { dashboardId: "dash-1", items: [{ panelId: "A", x: 2 }] },
      });
      expect(result.isError).toBeFalsy();
      expect(JSON.parse(text(result)).layoutVersion).toBe(8);
      expect(patches(calls)).toHaveLength(1);
      expect(patches(calls)[0]!.body).toEqual({
        layout: { lg: [item("A", 2), item("B", 4)] },
        expectedLayoutVersion: 7,
      });
    } finally {
      await close();
    }
  });

  it("returns the move_panels conflict result when attempts are exhausted", async () => {
    const { client, calls, close } = await connect(
      backend(() => ({ status: 409, body: { message: "changed", dashboard: RECORD } })),
    );
    try {
      const result = await client.callTool({
        name: "move_panels",
        arguments: { dashboardId: "dash-1", items: [{ panelId: "A", x: 2 }] },
      });
      expect(result.isError).toBe(true);
      const payload = JSON.parse(text(result));
      expect(payload).toMatchObject({
        error: "layout_conflict",
        reason: "attempts_exhausted",
        attempts: 3,
        currentLayoutVersion: 7,
      });
      expect(payload.nextStep).toContain("move_panels");
      expect(payload.nextStep).not.toMatch(/was not retried/i);
      expect(patches(calls)).toHaveLength(3);
    } finally {
      await close();
    }
  });

  it("refuses an unknown panel id without any PATCH", async () => {
    const { client, calls, close } = await connect(backend(() => ({ status: 200, body: RECORD })));
    try {
      const result = await client.callTool({
        name: "move_panels",
        arguments: { dashboardId: "dash-1", items: [{ panelId: "ghost", x: 1, y: 1, w: 2, h: 2 }] },
      });
      expect(result.isError).toBe(true);
      expect(text(result)).toContain("ghost");
      expect(patches(calls)).toHaveLength(0);
    } finally {
      await close();
    }
  });
});

describe("create_content_panel sizing (seam)", () => {
  const created = { id: "P", dashboardId: "dash-1", type: "markdown", layoutVersion: 8 };

  it("creates then auto-lays-out exactly that panel; result carries the pack's version", async () => {
    const { client, calls, close } = await connect((url) =>
      url.endsWith("/auto-layout")
        ? { status: 200, body: { ...RECORD, layoutVersion: 9 } }
        : { status: 200, body: created },
    );
    try {
      const result = await client.callTool({
        name: "create_content_panel",
        arguments: { dashboardId: "dash-1", type: "markdown", w: 12, h: 3 },
      });
      expect(result.isError).toBeFalsy();
      const pack = calls.filter((c) => c.url.endsWith("/auto-layout"));
      expect(pack).toHaveLength(1);
      expect(pack[0]!.body).toMatchObject({ items: [{ panelId: "P", w: 12, h: 3 }] });
      expect(JSON.parse(text(result))).toMatchObject({ id: "P", layoutVersion: 9 });
    } finally {
      await close();
    }
  });

  it("defaults the missing dimension to 4", async () => {
    const { client, calls, close } = await connect((url) =>
      url.endsWith("/auto-layout")
        ? { status: 200, body: { ...RECORD, layoutVersion: 9 } }
        : { status: 200, body: created },
    );
    try {
      await client.callTool({
        name: "create_content_panel",
        arguments: { dashboardId: "dash-1", type: "text", w: 6 },
      });
      const pack = calls.find((c) => c.url.endsWith("/auto-layout"))!;
      expect(pack.body).toMatchObject({ items: [{ panelId: "P", w: 6, h: 4 }] });
    } finally {
      await close();
    }
  });

  it("without w/h makes no auto-layout call and returns the panel unchanged", async () => {
    const { client, calls, close } = await connect(() => ({ status: 200, body: created }));
    try {
      const result = await client.callTool({
        name: "create_content_panel",
        arguments: { dashboardId: "dash-1", type: "text" },
      });
      expect(calls).toHaveLength(1);
      expect(JSON.parse(text(result))).toEqual(created);
    } finally {
      await close();
    }
  });

  it("names the created panel as not positioned when the pack 409s", async () => {
    const { client, close } = await connect((url) =>
      url.endsWith("/auto-layout")
        ? { status: 409, body: { message: "changed", dashboard: RECORD } }
        : { status: 200, body: created },
    );
    try {
      const result = await client.callTool({
        name: "create_content_panel",
        arguments: { dashboardId: "dash-1", type: "text", w: 4, h: 4 },
      });
      expect(result.isError).toBe(true);
      const payload = JSON.parse(text(result));
      expect(payload.createdPanelIds).toEqual(["P"]);
      expect(payload.createdButNotPositioned).toMatch(/NOT positioned/);
      expect(payload.dashboard.layoutVersion).toBe(7);
    } finally {
      await close();
    }
  });
});

describe("layout tool descriptions (HEL-1768)", () => {
  // Scoped to the layout tools this change touches: other, pre-existing tools are already longer.
  it("every layout tool description fits the 4096-character MCP cap", async () => {
    const tools = await listRegisteredTools();
    const layoutTools = [
      "move_panels",
      "update_dashboard_layout",
      "auto_layout_dashboard",
      "place_outputs",
      "create_content_panel",
    ];
    for (const name of layoutTools) {
      const d = tools.find((t) => t.name === name)?.description;
      expect(d).toBeDefined();
      expect(d!.length).toBeLessThanOrEqual(4096);
    }
  });

  it("place_outputs and create_content_panel point at auto_layout_dashboard and move_panels", async () => {
    const tools = await listRegisteredTools();
    for (const name of ["place_outputs", "create_content_panel"]) {
      const d = tools.find((t) => t.name === name)?.description ?? "";
      expect(d).toContain("auto_layout_dashboard");
      expect(d).toContain("move_panels");
    }
  });

  it("update_dashboard_layout points at move_panels", async () => {
    const tools = await listRegisteredTools();
    expect(tools.find((t) => t.name === "update_dashboard_layout")?.description).toContain(
      "move_panels",
    );
  });
});

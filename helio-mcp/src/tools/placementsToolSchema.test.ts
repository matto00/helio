/**
 * HEL-1312 — through the REAL registered tool input schemas (in-memory MCP client + injected
 * fetch). The handler and HelioApi tests bypass zod, so only these catch a schema key being
 * dropped (`z.object` strips unknown keys before the handler runs).
 */

import { connectMcp, resultText, type FakeFetch } from "../testing/mcpFetchHarness.js";

interface Sent {
  method: string;
  path: string;
  body: Record<string, unknown> | undefined;
}

function recorder(respond: (path: string) => unknown) {
  const sent: Sent[] = [];
  const fake: FakeFetch = (url, init) => {
    const path = new URL(url).pathname;
    sent.push({
      method: String(init.method),
      path,
      body: init.body ? JSON.parse(init.body as string) : undefined,
    });
    return { status: 200, body: respond(path) };
  };
  return { fake, sent };
}

describe("place_outputs input schema (HEL-1312)", () => {
  it("carries a per-item appearance through to the batch request", async () => {
    const { fake, sent } = recorder(() => ({ panels: [{ id: "p1" }] }));
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "place_outputs",
        arguments: {
          dashboardId: "d1",
          items: [{ outputId: "o1", appearance: { background: "#fff" } }],
        },
      });
      expect(result.isError).toBeFalsy();
      const items = sent[0]?.body?.panels as Array<Record<string, unknown>>;
      expect(items[0]?.appearance).toEqual({ background: "#fff" });
    } finally {
      await h.close();
    }
  });
});

describe("create_content_panel input schema (HEL-1312)", () => {
  it("accepts type form and posts it", async () => {
    const { fake, sent } = recorder(() => ({ id: "p1" }));
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "create_content_panel",
        arguments: { dashboardId: "d1", type: "form", config: { dataSourceId: "s1" } },
      });
      expect(result.isError).toBeFalsy();
      expect(sent[0]?.body?.type).toBe("form");
    } finally {
      await h.close();
    }
  });
});

describe("update_dashboard input schema (HEL-883)", () => {
  it("accepts exactly the keys its description names, and requires both appearance keys", async () => {
    const { fake } = recorder(() => ({ id: "d1" }));
    const h = await connectMcp(fake);
    try {
      const tool = (await h.client.listTools()).tools.find((t) => t.name === "update_dashboard");
      const props = (tool?.inputSchema as { properties: Record<string, unknown> }).properties;
      const keys = Object.keys(props);
      expect(keys.sort()).toEqual(["appearance", "dashboardId", "name"]);
      for (const key of keys) expect(tool?.description).toContain(`\`${key}\``);
      const appearance = (props.appearance as { required?: string[] }).required ?? [];
      expect(appearance.sort()).toEqual(["background", "gridBackground"]);
      for (const key of appearance) expect(tool?.description).toContain(key);

      const bad = await h.client.callTool({
        name: "update_dashboard",
        arguments: { dashboardId: "d1", appearance: { background: "#111" } },
      });
      expect(bad.isError).toBe(true);
      expect(resultText(bad)).toContain("gridBackground");
    } finally {
      await h.close();
    }
  });
});

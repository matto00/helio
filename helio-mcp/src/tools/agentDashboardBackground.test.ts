/**
 * HEL-2084 -- through the real MCP server and `HelioApi` (injected `fetch`): the proposal tools carry an optional
 * dashboard `appearance` end to end (propose, apply, combined apply), sending no `appearance` key when none is given,
 * and `update_dashboard` sends a canvas unchanged and surfaces the server's foreign-upload refusal as a tool error.
 */

import { connectMcp, resultText, type FakeFetch } from "../testing/mcpFetchHarness.js";

interface Seen {
  method: string;
  path: string;
  body: Record<string, unknown> | undefined;
}

const appearance = {
  background: "#20232f",
  gridBackground: "#263040",
  canvas: {
    kind: "image",
    uploadId: "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90",
    fit: "contain",
  },
};
const FIXED = "canvas.uploadId does not name an image you can use as this dashboard's background";

function recording(respond: (method: string, path: string) => { status: number; body: unknown }) {
  const seen: Seen[] = [];
  const fake: FakeFetch = (url, init) => {
    const u = new URL(url);
    const raw = (init as { body?: unknown }).body;
    seen.push({
      method: String(init.method),
      path: u.pathname,
      body: typeof raw === "string" ? (JSON.parse(raw) as Record<string, unknown>) : undefined,
    });
    return respond(String(init.method), u.pathname);
  };
  return { fake, seen };
}

const ok = () => ({
  status: 200,
  body: { valid: true, items: [], total: 0, dashboard: {}, panels: [] },
});

describe("dashboard proposals carry an appearance (HEL-2084)", () => {
  it("propose_dashboard sends it to the server dry run and returns it in the proposal", async () => {
    const { fake, seen } = recording(ok);
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "propose_dashboard",
        arguments: { dashboardName: "D", panels: [], appearance },
      });
      const validate = seen.find((s) => s.path === "/api/dashboards/validate-proposal");
      expect(validate?.body).toEqual({ dashboardName: "D", panels: [], appearance });
      expect(JSON.parse(resultText(result)).proposal.appearance).toEqual(appearance);
    } finally {
      await h.close();
    }
  });

  it("apply_proposal forwards it unchanged, and sends no appearance key when absent", async () => {
    const { fake, seen } = recording(ok);
    const h = await connectMcp(fake);
    try {
      await h.client.callTool({
        name: "apply_proposal",
        arguments: { dashboardName: "D", panels: [], appearance },
      });
      await h.client.callTool({
        name: "apply_proposal",
        arguments: { dashboardName: "Plain", panels: [] },
      });
      const applies = seen.filter((s) => s.path === "/api/dashboards/apply-proposal");
      expect(applies[0]?.body).toEqual({ dashboardName: "D", panels: [], appearance });
      expect(applies[1]?.body).toEqual({ dashboardName: "Plain", panels: [] });
      expect("appearance" in (applies[1]?.body ?? {})).toBe(false);
    } finally {
      await h.close();
    }
  });

  it("apply_combined_proposal forwards the dashboard's appearance", async () => {
    const { fake, seen } = recording(ok);
    const h = await connectMcp(fake);
    try {
      await h.client.callTool({
        name: "apply_combined_proposal",
        arguments: {
          pipeline: { pipelineName: "P", roots: [{ sourceId: "s1" }], steps: [], outputs: [] },
          dashboard: { dashboardName: "D", panels: [], appearance },
        },
      });
      const apply = seen.find((s) => s.path === "/api/proposals/apply");
      expect((apply?.body?.dashboard as Record<string, unknown>).appearance).toEqual(appearance);
    } finally {
      await h.close();
    }
  });

  it("refuses a malformed canvas before any request", async () => {
    const { fake, seen } = recording(ok);
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "apply_proposal",
        arguments: {
          dashboardName: "D",
          panels: [],
          appearance: { ...appearance, canvas: { kind: "video" } },
        },
      });
      expect(result.isError).toBe(true);
      expect(seen).toEqual([]);
    } finally {
      await h.close();
    }
  });
});

describe("update_dashboard with a canvas through MCP (HEL-2084)", () => {
  it("sends the canvas in the PATCH body and surfaces a foreign-upload 400 as a tool error", async () => {
    const { fake, seen } = recording(() => ({ status: 400, body: { message: FIXED } }));
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "update_dashboard",
        arguments: { dashboardId: "d1", appearance },
      });
      expect(result.isError).toBe(true);
      expect(resultText(result)).toContain(FIXED);
      expect(seen).toHaveLength(1);
      expect(seen[0]?.method).toBe("PATCH");
      expect(seen[0]?.body).toEqual({ appearance });
    } finally {
      await h.close();
    }
  });
});

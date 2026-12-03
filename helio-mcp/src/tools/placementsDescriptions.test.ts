/**
 * HEL-1312 — drift guards for the `place_outputs` and `create_content_panel` descriptions: they
 * must state the accepted appearance/form wire, never the stale "no data binding" claim, and fit
 * Claude Code's 4096-character MCP description cap.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { HelioApi } from "../helioApi.js";
import { registerPlacementTools } from "./placements.js";

function toolOf(tool: string): { description: string; schemaKeys: string[]; typeValues: string[] } {
  let found = { description: "", schemaKeys: [] as string[], typeValues: [] as string[] };
  const server = {
    registerTool: (
      name: string,
      config: { description?: string; inputSchema?: Record<string, { options?: string[] }> },
    ) => {
      if (name !== tool) return;
      found = {
        description: config.description ?? "",
        schemaKeys: Object.keys(config.inputSchema ?? {}),
        typeValues: config.inputSchema?.type?.options ?? [],
      };
    },
  } as unknown as McpServer;
  registerPlacementTools(server, {} as HelioApi);
  return found;
}

describe("place_outputs description (HEL-1312)", () => {
  const { description } = toolOf("place_outputs");

  it("documents the per-item appearance and that it never sets chartType", () => {
    expect(description).toMatch(/`appearance`/);
    expect(description).toMatch(/update_panel_appearance/);
    expect(description).toMatch(/never sets? (a )?chartType|no chartType unless/i);
  });

  it("does not claim a single request overall", () => {
    expect(description).not.toMatch(/one request/i);
  });

  it("fits the 4096-character cap", () => {
    expect(description.length).toBeLessThanOrEqual(4096);
  });
});

describe("create_content_panel description (HEL-1312)", () => {
  const { description, typeValues } = toolOf("create_content_panel");

  it("accepts form in the type enum", () => {
    expect(typeValues).toContain("form");
  });

  it("no longer says content panels have no data binding", () => {
    expect(description).not.toMatch(/no data binding/i);
    expect(description).not.toMatch(/text\/markdown\/image\/divider only/);
  });

  it("documents the form wire: config.dataSourceId, fields, submit, never a top-level dataSourceId", () => {
    expect(description).toContain("config.dataSourceId");
    expect(description).toMatch(/fields/);
    expect(description).toMatch(/submit/);
    expect(description).toMatch(/writeMode/);
    // The backend answers 400 "control is required" for a field without one.
    expect(description).toMatch(/`control` \(REQUIRED\)/);
    expect(description).not.toMatch(/use (a )?top-level/i);
  });

  it("fits the 4096-character cap", () => {
    expect(description.length).toBeLessThanOrEqual(4096);
  });
});

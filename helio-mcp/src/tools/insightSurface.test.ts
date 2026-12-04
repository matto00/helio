/**
 * HEL-1747 -- the insight MCP surface: `insight` in every kind enum (and a drift guard against the
 * backend schema), the config docs, `place_outputs` kind-agnosticism, and the three new tools
 * (`get_output_insight`, `refresh_insight`, `ask_dashboard`) driven through the real server.
 */

import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { connectMcp } from "../testing/mcpFetchHarness.js";
import { OUTPUT_KINDS } from "./outputKinds.js";
import { recorder, listTools } from "../testing/insightSurfaceHarness.js";

const REPO_ROOT = path.resolve(__dirname, "../../..");

const SRC_ROOT = path.resolve(__dirname, "..");

/** Every `enum` array reachable in a JSON schema value. */
function collectEnums(node: unknown, out: string[][] = []): string[][] {
  if (Array.isArray(node)) {
    for (const n of node) collectEnums(n, out);
  } else if (node && typeof node === "object") {
    for (const [k, v] of Object.entries(node)) {
      if (k === "enum" && Array.isArray(v)) out.push(v as string[]);
      else collectEnums(v, out);
    }
  }
  return out;
}

function kindEnums(schema: unknown): string[][] {
  return collectEnums(schema).filter((e) => e.includes("timeline") && e.includes("markdown"));
}

describe("Output kind enums (HEL-1747 D5)", () => {
  it("OUTPUT_KINDS equals the backend schema's kind enum", () => {
    const schema = JSON.parse(
      readFileSync(
        path.join(
          REPO_ROOT,
          "schemas/pipelines/create-pipeline-transactional-output-request.schema.json",
        ),
        "utf8",
      ),
    ) as { properties: { kind: { enum: string[] } } };

    expect([...OUTPUT_KINDS].sort()).toEqual([...schema.properties.kind.enum].sort());
    expect(OUTPUT_KINDS).toContain("insight");
  });

  it("no helio-mcp source file re-inlines a kind enum literal", () => {
    const offenders: string[] = [];
    const walk = (dir: string): void => {
      for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) walk(full);
        else if (
          entry.name.endsWith(".ts") &&
          !entry.name.endsWith(".test.ts") &&
          entry.name !== "outputKinds.ts"
        ) {
          if (/"timeline",\s*"markdown"/.test(readFileSync(full, "utf8"))) offenders.push(full);
        }
      }
    };
    walk(SRC_ROOT);

    expect(offenders).toEqual([]);
  });

  it.each([
    ["add_output"],
    ["add_outputs_from_shape"],
    ["create_pipeline"],
    ["analyze_pipeline_proposal"],
    ["apply_pipeline_proposal"],
    ["propose_pipeline"],
    ["apply_combined_proposal"],
  ])("%s accepts the insight kind and nothing but the backend's kinds", async (toolName) => {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      const tool = (await listTools(h)).find((t) => t.name === toolName);
      const enums = kindEnums(tool?.inputSchema);

      expect(enums.length).toBeGreaterThan(0);
      for (const e of enums) expect([...e].sort()).toEqual([...OUTPUT_KINDS].sort());
    } finally {
      await h.close();
    }
  });

  it("add_output with kind insight issues one POST with that kind", async () => {
    const { fake, calls } = recorder({
      "POST /api/pipelines/p-1/outputs": { status: 201, body: { id: "o-1", kind: "insight" } },
    });
    const h = await connectMcp(fake);
    try {
      const result = await h.client.callTool({
        name: "add_output",
        arguments: {
          pipelineId: "p-1",
          kind: "insight",
          name: "Why",
          config: { refresh: "manual" },
        },
      });

      expect((result as { isError?: boolean }).isError).toBeFalsy();
      expect(calls).toHaveLength(1);
      expect(calls[0]!.body).toMatchObject({ kind: "insight", name: "Why" });
    } finally {
      await h.close();
    }
  });
});

describe("insight config docs (HEL-1747 D6)", () => {
  async function descriptions(): Promise<Map<string, string>> {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      return new Map((await listTools(h)).map((t) => [t.name, t.description ?? ""]));
    } finally {
      await h.close();
    }
  }

  // HEL-1959: the insight config doc (stored-ids rule, defaults) lives in update_output's description;
  // add_output lists the keys, says creation does not render, and points at update_output.
  it("update_output documents the stored-ids rule and that creation does not render", async () => {
    const d = await descriptions();
    const text = d.get("update_output") ?? "";
    expect(text).toContain("`reads.outputs` names STORED ids of other non-insight Outputs");
    expect(text).toContain("does not render");
    for (const key of ["preset", "prompt", "maxSentences", "maxChars", "refresh", "model"]) {
      expect(text).toContain(`\`${key}\``);
    }
  });

  it("add_output lists the insight keys, says creation does not render, and points at update_output", async () => {
    const d = await descriptions();
    const text = d.get("add_output") ?? "";
    expect(text).toContain("does not render");
    expect(text).toContain("update_output's description");
    for (const key of ["preset", "prompt", "maxSentences", "maxChars", "refresh", "model"]) {
      expect(text).toContain(`\`${key}\``);
    }
  });

  it.each([
    "create_pipeline",
    "propose_pipeline",
    "analyze_pipeline_proposal",
    "apply_pipeline_proposal",
    "apply_combined_proposal",
  ])("%s says a non-empty insight reads.outputs is rejected on a new pipeline", async (name) => {
    const d = await descriptions();

    expect(d.get(name)).toContain(
      "any non-empty insight `reads.outputs` is rejected (400) because a brand-new pipeline has no stored Output to read",
    );
  });

  it("the keys doc lists the insight keys", async () => {
    const d = await descriptions();

    // HEL-1959: the keys doc lives in add_output's description; create_pipeline points at it.
    expect(d.get("add_output")).toContain("insight: `preset`");
    expect(d.get("create_pipeline")).toContain("add_output's description");
  });
});

describe("place_outputs is kind-agnostic (HEL-1747)", () => {
  it("places an insight Output by outputId only", async () => {
    const { fake, calls } = recorder({
      "POST /api/panels/batch": { status: 201, body: { panels: [] } },
    });
    const h = await connectMcp(fake);
    try {
      await h.client.callTool({
        name: "place_outputs",
        arguments: { dashboardId: "d-1", items: [{ outputId: "insight-out-1", title: "Why" }] },
      });

      expect(calls).toEqual([
        {
          method: "POST",
          path: "/api/panels/batch",
          body: {
            dashboardId: "d-1",
            panels: [{ title: "Why", type: "output", config: { outputId: "insight-out-1" } }],
          },
        },
      ]);
    } finally {
      await h.close();
    }
  });
});

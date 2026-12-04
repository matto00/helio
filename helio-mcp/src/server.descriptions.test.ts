/**
 * Tool-description contracts of the registered tool surface.
 *
 * Split from `server.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "./server.js";
import type { HelioApi } from "./helioApi.js";
import { listRegisteredTools } from "./testing/serverSurface.js";

// each description must name the other and say which id it takes.
describe("analyze tools document the non-blocking warnings array (HEL-1235)", () => {
  it.each(["analyze_pipeline", "analyze_pipeline_proposal"])(
    "%s names warnings, the three codes, and that they never block or affect canRun",
    async (name) => {
      const tools = await listRegisteredTools();
      const description = tools.find((t) => t.name === name)?.description ?? "";

      expect(description).toContain("warnings");
      expect(description).toContain("field-not-in-input-schema");
      expect(description).toContain("join-key-type-mismatch");
      expect(description).toContain("join-column-renamed");
      expect(description).toContain("numeric-op-on-text-field");
      expect(description).toContain("lookup keys");
      expect(description).toContain("NON-BLOCKING");
      expect(description).toContain("NOT affect canRun");
      // distinguished from propose_pipeline's string warnings and from run warnings
      expect(description).toContain("propose_pipeline's warnings");
      expect(description).toContain("run");
    },
  );

  it("analyze_pipeline concise wording matches the payload (HEL-1414)", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "analyze_pipeline")?.description ?? "";
    expect(description).not.toContain("no column lists");
    expect(description).toContain("omits the per-step schema column lists");
    expect(description).toContain("may name up to 20 available columns");
  });

  it("get_workspace_context documents per-step warnings as non-blocking (HEL-1414)", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "get_workspace_context")?.description ?? "";
    expect(description).toContain("warnings");
    expect(description).toContain("do not affect whether the pipeline can run");
  });
});

describe("filter-capabilities vs step-capabilities tool descriptions (HEL-1193 D1)", () => {
  it("each description names the other tool and the id it takes", async () => {
    const tools = await listRegisteredTools();
    const stepMenu = tools.find((t) => t.name === "get_output_capabilities")?.description ?? "";
    const filterMenu =
      tools.find((t) => t.name === "get_output_filter_capabilities")?.description ?? "";

    expect(stepMenu).toContain("get_output_filter_capabilities");
    expect(stepMenu).toContain("takes a pipeline id");
    expect(filterMenu).toContain("NOT get_output_capabilities");
    expect(filterMenu).toContain("takes an OUTPUT id");
  });
});

// HEL-1193 C2: status codes in tool copy are the ones observed from the running backend
// (openspec/changes/mcp-output-panel-controls/evidence-status-codes.md), never spec/prior copy.
describe("control tool copy states the observed status codes (HEL-1193 C2)", () => {
  it.each(["add_output_control", "update_output_control"])(
    "%s documents the 400 control-not-eligible message and the client-side refusals",
    async (name) => {
      const tools = await listRegisteredTools();
      const description = tools.find((t) => t.name === name)?.description ?? "";

      expect(description).toContain("HTTP 400");
      expect(description).toContain("control not eligible: column '<c>', kind '<k>'");
      expect(description).toContain("HTTP 404 `Dashboard not found`");
      expect(description).not.toContain("422");
    },
  );

  it("apply_patch_set documents the 200-with-failure shape, not an HTTP error", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "apply_patch_set")?.description ?? "";

    expect(description).toContain("HTTP 200");
    expect(description).toContain("control not eligible");
  });

  it("apply_patch_set documents the 409 PATCH_SET_STALE refusal and to re-propose rather than retry (HEL-1458)", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "apply_patch_set")?.description ?? "";

    expect(description).toContain("HTTP 409");
    expect(description).toContain("PATCH_SET_STALE");
    expect(description).toContain("do not retry");
  });

  // HEL-1313: the Output config key set and aggregation shapes live in add_output's description (HEL-1959:
  // the owning tool) and no longer claim the dead legend/tooltip deep merge. Every other tool that writes
  // Output config points at add_output (next test).
  it.each(["add_output"])(
    "%s documents the Output config key set and aggregation shapes",
    async (name) => {
      const tools = await listRegisteredTools();
      const description = tools.find((t) => t.name === name)?.description ?? "";

      for (const key of [
        "chartType",
        "chartOptions",
        "columnOrder",
        "columnFormats",
        "pinnedColumns",
        "conditionalFormats",
        "layout",
        "sort",
        "content",
        "{ groupBy, agg, yField }",
        "{ agg }",
        "{ value, agg }",
      ]) {
        expect(description).toContain(key);
      }
      expect(description).toContain("rejected with a 400");
      expect(description).not.toContain("merges one level deep");
    },
  );

  // HEL-1959: every other tool that writes Output config points at add_output for the key set, keeping
  // the "rejected with a 400" fact.
  it.each([
    "update_output",
    "create_pipeline",
    "propose_pipeline",
    "analyze_pipeline_proposal",
    "apply_pipeline_proposal",
    "apply_combined_proposal",
    "apply_patch_set",
  ])(
    "%s points at add_output for the Output config key set and aggregation shapes",
    async (name) => {
      const tools = await listRegisteredTools();
      const description = tools.find((t) => t.name === name)?.description ?? "";

      expect(description).toContain("add_output's description");
      expect(description).toContain("rejected with a 400");
      expect(description).not.toContain("merges one level deep");
    },
  );

  // HEL-1307: update_output documents the rule shape so an agent can write a valid list (HEL-1959: the
  // owning tool); add_output lists the key and points at it.
  it.each(["update_output"])("%s documents the conditionalFormats rule shape", async (name) => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === name)?.description ?? "";

    for (const word of [
      "`gt`",
      "`gte`",
      "`lt`",
      "`lte`",
      "`between`",
      "`eq`",
      "`neq`",
      "`success`",
      "`warning`",
      "`error`",
      "first matching rule wins",
      "`column`",
      "`target`",
      "raw (unformatted) value",
      "`[]`",
    ]) {
      expect(description).toContain(word);
    }
  });

  it.each(["propose_dashboard", "apply_proposal", "replace_dashboard_contents"])(
    "%s documents controls and the apply-time 400",
    async (name) => {
      const tools = await listRegisteredTools();
      const description = tools.find((t) => t.name === name)?.description ?? "";

      expect(description).toContain("controls: [{ kind:");
      expect(description).toContain("HTTP 400");
    },
  );

  // HEL-1959: apply_combined_proposal no longer repeats the controls rules apply_proposal carries; it
  // names apply_proposal and keeps the combined-only sentence and the apply-time 400.
  it("apply_combined_proposal points at apply_proposal for controls and keeps the apply-time 400", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "apply_combined_proposal")?.description ?? "";

    expect(description).toContain("Panel `controls` rules: see apply_proposal's description.");
    expect(description).toContain("HTTP 400");
    expect(description).toContain("the pipeline is rolled back");
  });
});

describe("HEL-1274 get_output_history + compare documentation", () => {
  async function descriptions(): Promise<Record<string, string>> {
    const server = createServer({} as HelioApi);
    const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
    const client = new Client({ name: "test-client", version: "0.0.0" });
    await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
    try {
      const { tools } = await client.listTools();
      return Object.fromEntries(tools.map((t) => [t.name, t.description ?? ""]));
    } finally {
      await client.close();
      await server.close();
    }
  }

  it("get_output_history says non-metric values are null and history is thinned, never 'previous run'", async () => {
    const d = (await descriptions()).get_output_history ?? "";

    expect(d).toMatch(/non-null ONLY for metric/);
    expect(d).toMatch(/thinned/);
    expect(d).toMatch(/never an Output's newest 101 points/);
    expect(d).not.toMatch(/RETAINED/);
    expect(d.toLowerCase()).not.toContain("previous run");
  });

  it("documents compare on add_output, update_output, create_pipeline, propose_pipeline only", async () => {
    const all = await descriptions();

    // HEL-1959: the semantics live in get_output_history (the tool that resolves compare); the four
    // config-writing tools name it.
    expect(all.get_output_history).toContain("compare");
    expect(all.get_output_history).toContain("previous_run");
    // a phrase only COMPARE_CONFIG_DOC carries, so removing the block turns this red
    expect(all.get_output_history).toContain("custom:<ISO-8601 duration>");
    // the clause scopes to compare VALUES and the MCP-side "does not validate" fact stays in the writers
    for (const tool of ["add_output", "update_output"]) {
      expect(all[tool]).toContain(
        "any other value is rejected by the backend with a 400; this tool does not validate it.",
      );
      expect(all[tool]).not.toContain("anything else is rejected by the backend");
    }
    for (const tool of ["add_output", "update_output", "create_pipeline", "propose_pipeline"]) {
      expect(all[tool]).toContain("compare");
      expect(all[tool]).toContain("get_output_history's");
    }
    expect(all.place_outputs).not.toContain("compare");
  });
});

// HEL-1331: `update_output` is the MCP path to `config.historyPayloads`; the description is the
// only place an agent learns the key, the caps, the tier rule and the opt-out behaviour.
describe("update_output description documents config.historyPayloads (HEL-1331)", () => {
  it("names the key, both caps, the tier rule, historyPayloadsAvailable and the no-purge opt-out", async () => {
    const tools = await listRegisteredTools();
    const description = tools.find((t) => t.name === "update_output")?.description ?? "";

    expect(description).toContain("historyPayloads");
    expect(description).toContain("historyPayloadLimits");
    expect(description).not.toContain("1,000 rows");
    expect(description).not.toContain("1 MiB");
    expect(description).toContain("historyPayloadsAvailable");
    expect(description).toContain("free keeps none");
    expect(description).toContain("does not purge");
  });
});

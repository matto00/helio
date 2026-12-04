/**
 * HEL-1959 -- guidance moved out of an over-long tool description stays reachable.
 *
 * Every moved block is a named exported constant. For a description destination the registered tool
 * list (what an MCP client receives) must contain the constant verbatim; for the step contracts the
 * registered `describe_step_type` tool is CALLED through the in-memory client. Every trimmed source
 * must carry its pointer and name destination tools that exist. Ledger: the change's moved-guidance.md.
 */

import { readFileSync } from "node:fs";
import path from "node:path";
import { connectMcp } from "./testing/mcpFetchHarness.js";
import { listRegisteredTools } from "./testing/serverSurface.js";
import { COMPUTE_EXPRESSION_DOC, COMPUTE_POINTER_DOC } from "./tools/computeExpression.js";
import {
  ADD_OUTPUT_UPDATE_POINTER_DOC,
  COMPARE_CONFIG_DOC,
  COMPARE_POINTER_DOC,
  CONDITIONAL_FORMATS_CONFIG_DOC,
  HISTORY_PAYLOADS_CONFIG_DOC,
  INSIGHT_CONFIG_DOC,
  OUTPUT_CONFIG_KEYS_DOC,
  OUTPUT_CONFIG_POINTER_DOC,
  OUTPUT_CONFIG_SHORT_POINTER_DOC,
  UPDATE_OUTPUT_KEYS_POINTER_DOC,
} from "./tools/outputsDocs.js";
import {
  CONTROLS_COMBINED_COPY,
  CONTROLS_POINTER_DOC,
  CONTROLS_RULES_COPY,
} from "./tools/proposal.js";
import { STEP_TYPE_DOCS } from "./tools/stepTypeDocs.js";

const stepTypes = (
  JSON.parse(
    readFileSync(
      path.resolve(__dirname, "../../shared-test-fixtures/pipeline-steps/step-type-contract.json"),
      "utf8",
    ),
  ) as { stepTypes: string[] }
).stepTypes;

async function descriptions(): Promise<Map<string, string>> {
  return new Map((await listRegisteredTools()).map((t) => [t.name, t.description ?? ""]));
}

describe("moved description blocks are verbatim in their destination (HEL-1959)", () => {
  it.each([
    { name: "OUTPUT_CONFIG_KEYS_DOC", block: OUTPUT_CONFIG_KEYS_DOC, destination: "add_output" },
    { name: "COMPARE_CONFIG_DOC", block: COMPARE_CONFIG_DOC, destination: "get_output_history" },
    {
      name: "CONDITIONAL_FORMATS_CONFIG_DOC",
      block: CONDITIONAL_FORMATS_CONFIG_DOC,
      destination: "update_output",
    },
    { name: "INSIGHT_CONFIG_DOC", block: INSIGHT_CONFIG_DOC, destination: "update_output" },
    {
      name: "HISTORY_PAYLOADS_CONFIG_DOC",
      block: HISTORY_PAYLOADS_CONFIG_DOC,
      destination: "update_output",
    },
    { name: "CONTROLS_RULES_COPY", block: CONTROLS_RULES_COPY, destination: "apply_proposal" },
    {
      name: "CONTROLS_COMBINED_COPY",
      block: CONTROLS_COMBINED_COPY,
      destination: "apply_combined_proposal",
    },
  ])("$name is in $destination's description", async ({ block, destination }) => {
    const d = await descriptions();

    expect(d.get(destination)).toContain(block);
  });
});

describe("describe_step_type returns the moved step contracts (HEL-1959)", () => {
  it("returns STEP_TYPE_DOCS[type] for every authorable type, called through the MCP client", async () => {
    const h = await connectMcp(() => ({ status: 500, body: {} }));
    try {
      expect(stepTypes.length).toBeGreaterThan(0);
      for (const type of stepTypes) {
        const result = (await h.client.callTool({
          name: "describe_step_type",
          arguments: { type },
        })) as { isError?: boolean; content: { text: string }[] };

        expect(result.isError).toBeFalsy();
        expect(result.content[0]!.text).toBe(STEP_TYPE_DOCS[type]);
        if (type === "compute") expect(result.content[0]!.text).toContain(COMPUTE_EXPRESSION_DOC);
      }
    } finally {
      await h.close();
    }
  });
});

describe("every trimmed source carries its pointer and names tools that exist (HEL-1959)", () => {
  const pointers: [string, string, string[]][] = [
    ["add_output", COMPARE_POINTER_DOC, ["get_output_history"]],
    ["add_output", ADD_OUTPUT_UPDATE_POINTER_DOC, ["update_output"]],
    ["update_output", COMPARE_POINTER_DOC, ["get_output_history"]],
    ["update_output", UPDATE_OUTPUT_KEYS_POINTER_DOC, ["add_output"]],
    [
      "create_pipeline",
      OUTPUT_CONFIG_POINTER_DOC,
      ["add_output", "get_output_history", "update_output"],
    ],
    [
      "propose_pipeline",
      OUTPUT_CONFIG_POINTER_DOC,
      ["add_output", "get_output_history", "update_output"],
    ],
    ["propose_pipeline", COMPUTE_POINTER_DOC, ["describe_step_type"]],
    [
      "analyze_pipeline_proposal",
      OUTPUT_CONFIG_POINTER_DOC,
      ["add_output", "get_output_history", "update_output"],
    ],
    ["analyze_pipeline_proposal", COMPUTE_POINTER_DOC, ["describe_step_type"]],
    [
      "apply_pipeline_proposal",
      OUTPUT_CONFIG_POINTER_DOC,
      ["add_output", "get_output_history", "update_output"],
    ],
    [
      "apply_patch_set",
      OUTPUT_CONFIG_POINTER_DOC,
      ["add_output", "get_output_history", "update_output"],
    ],
    ["apply_combined_proposal", OUTPUT_CONFIG_SHORT_POINTER_DOC, ["add_output"]],
    ["apply_combined_proposal", CONTROLS_POINTER_DOC.trim(), ["apply_proposal"]],
  ];

  it.each(pointers.map(([source, pointer, destinations]) => ({ source, pointer, destinations })))(
    "$source carries a pointer naming $destinations",
    async ({ source, pointer, destinations }) => {
      const d = await descriptions();

      expect(d.get(source)).toContain(pointer);
      for (const destination of destinations) {
        expect(pointer).toContain(destination);
        expect(d.has(destination)).toBe(true);
      }
    },
  );

  it("add_pipeline_step points at describe_step_type", async () => {
    const d = await descriptions();

    expect(d.get("add_pipeline_step")).toContain("describe_step_type({type})");
    expect(d.has("describe_step_type")).toBe(true);
  });

  // The per-root paragraph of apply_combined_proposal was de-duplicated, not moved verbatim: the
  // equivalent guidance is kept in these destination fragments (design D2).
  it("keeps the pipeline.roots[] guidance in propose_pipeline and apply_pipeline_proposal, and names it from apply_combined_proposal", async () => {
    const d = await descriptions();

    expect(d.get("propose_pipeline")).toContain(
      "each root is EITHER an existing caller-owned `sourceId` OR an inline new-source spec",
    );
    expect(d.get("propose_pipeline")).toContain(
      "may be empty to bind the raw source schema unchanged",
    );
    expect(d.get("apply_pipeline_proposal")).toContain(
      "An inline `csv` source is REJECTED at this apply step",
    );
    expect(d.get("apply_combined_proposal")).toContain("propose_pipeline's description");
    expect(d.get("apply_combined_proposal")).toContain("see apply_pipeline_proposal");
  });
});

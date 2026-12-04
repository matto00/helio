/**
 * HEL-1766 seam test, MCP half. `shared-test-fixtures/pipeline-steps/step-type-contract.json` lists every step
 * type the backend registry marks authorable and the filter operators/combinators the engine evaluates
 * (`StepTypeContractSeamSpec` asserts it equals `PipelineStepKind.Authorable` / `FilterStep.SupportedOperators`).
 * Here the lookup tool's docs and every step-writing tool description are held to the same file.
 */

import { readFileSync } from "node:fs";
import { join } from "node:path";

import type { HelioApi } from "../helioApi.js";
import { registerCombinedProposalTools } from "./combinedProposal.js";
import { registerPipelineProposalTools } from "./pipelineProposal.js";
import { registerPipelineTools } from "./pipelines.js";
import { registerRefinementTools } from "./refinement.js";
import { registerStepTypeDocTools, STEP_TYPE_DOCS, STEP_TYPES_PREFIX } from "./stepTypeDocs.js";
import { registerWriteTools } from "./write.js";

const contract = JSON.parse(
  readFileSync(
    join(__dirname, "../../../shared-test-fixtures/pipeline-steps/step-type-contract.json"),
    "utf8",
  ),
) as {
  stepTypes: string[];
  examples: Record<string, unknown>;
  filter: { operators: string[]; combinators: string[] };
};

// The most a client is assumed to show of a description: below the 4096 measured on Claude Code 2.1.333
// (evidence: HEL-1766 description-limit.md) and equal to the older 2048 cap.
const PREFIX_LIMIT = 2048;

type Def = { description?: string };
type Handler = (
  args: Record<string, unknown>,
) => Promise<{ content: { text: string }[]; isError?: boolean }>;

function collect(register: (server: never, api: HelioApi) => void) {
  const defs: Record<string, Def> = {};
  const handlers: Record<string, Handler> = {};
  const server = {
    registerTool: (name: string, def: Def, handler: Handler) => {
      defs[name] = def;
      handlers[name] = handler;
    },
  };
  register(server as never, {} as HelioApi);
  return { defs, handlers };
}

const STEP_WRITING_TOOLS: [string, (s: never, a: HelioApi) => void][] = [
  ["add_pipeline_step", registerWriteTools],
  ["update_pipeline_step", registerWriteTools],
  ["propose_pipeline", registerPipelineProposalTools],
  ["analyze_pipeline_proposal", registerPipelineProposalTools],
  ["apply_pipeline_proposal", registerPipelineProposalTools],
  ["create_pipeline", registerPipelineTools],
  ["apply_combined_proposal", registerCombinedProposalTools],
  ["apply_patch_set", registerRefinementTools],
];

describe("STEP_TYPE_DOCS", () => {
  it("has exactly the backend's authorable step types as keys, both directions", () => {
    expect(Object.keys(STEP_TYPE_DOCS).sort()).toEqual([...contract.stepTypes].sort());
  });

  it("documents every type with non-empty text that names the type", () => {
    for (const type of contract.stepTypes) {
      expect(STEP_TYPE_DOCS[type]).toContain(type);
      expect(STEP_TYPE_DOCS[type]!.length).toBeGreaterThan(40);
    }
  });

  it("documents the filter contract: shape, every engine operator, combinators, and value omission", () => {
    const doc = STEP_TYPE_DOCS["filter"] ?? "";
    expect(doc).toContain("combinator");
    expect(doc).toContain("conditions");
    // The whole operator list, in engine order, so dropping one operator from it cannot hide behind a later mention.
    expect(doc).toContain(contract.filter.operators.map((op) => `'${op}'`).join(", "));
    for (const c of contract.filter.combinators) expect(doc).toContain(c);
    expect(doc).toMatch(/omit/i);
    expect(doc).not.toContain("neq");
  });

  it("quotes, for every type, the example config the backend accepts (fixture-checked) as `Example: {...}`", () => {
    expect(Object.keys(contract.examples).sort()).toEqual([...contract.stepTypes].sort());
    for (const type of contract.stepTypes) {
      expect(STEP_TYPE_DOCS[type]).toContain(`Example: ${JSON.stringify(contract.examples[type])}`);
    }
  });

  it("documents the eight types that had no config doc before HEL-1766", () => {
    for (const type of [
      "filter",
      "rename",
      "cast",
      "aggregate",
      "splittext",
      "extractheadings",
      "chunkbytokencount",
      "groupby",
    ]) {
      if (type === "groupby") {
        expect(STEP_TYPE_DOCS[type]).toBeUndefined(); // legacy, not authorable: `aggregate` covers it
      } else {
        expect(STEP_TYPE_DOCS[type]).toBeDefined();
      }
    }
  });
});

describe("describe_step_type", () => {
  const { defs, handlers } = collect(registerStepTypeDocTools);

  it("is registered read-only with a description naming what it returns", () => {
    expect(defs["describe_step_type"]).toBeDefined();
    expect(defs["describe_step_type"]!.description).toContain("config");
  });

  it("returns the full filter contract in the tool RESULT, not only in a description", async () => {
    const result = await handlers["describe_step_type"]!({ type: "filter" });
    expect(result.isError).toBeFalsy();
    for (const op of contract.filter.operators)
      expect(result.content[0]!.text).toContain(`'${op}'`);
  });

  it.each(["toString", "constructor", "__proto__", "hasOwnProperty"])(
    "treats inherited key %s as an unknown type, never as a doc",
    async (type) => {
      const result = await handlers["describe_step_type"]!({ type });
      expect(result.isError).toBe(true);
      expect(typeof result.content[0]!.text).toBe("string");
      expect(result.content[0]!.text).toContain("Unknown step type");
    },
  );

  it("answers an unknown type with an error listing every known type", async () => {
    const result = await handlers["describe_step_type"]!({ type: "groupBy" });
    expect(result.isError).toBe(true);
    for (const type of contract.stepTypes) expect(result.content[0]!.text).toContain(type);
  });
});

describe("step-writing tool descriptions", () => {
  const all: Record<string, Def> = {};
  for (const reg of new Set(STEP_WRITING_TOOLS.map(([, r]) => r)))
    Object.assign(all, collect(reg).defs);

  it.each(STEP_WRITING_TOOLS.map(([name]) => name))(
    "%s begins with the type list and the lookup pointer",
    (name) => {
      const description = all[name]?.description ?? "";
      expect(description.startsWith(STEP_TYPES_PREFIX)).toBe(true);
      expect(STEP_TYPES_PREFIX).toContain("describe_step_type");
    },
  );

  it("keeps the prefix (type list + pointer) within the client description limit", () => {
    expect(STEP_TYPES_PREFIX.length).toBeLessThanOrEqual(PREFIX_LIMIT);
  });

  it("names exactly the backend's authorable types in the prefix, spelled as the backend spells them", () => {
    const listed = /Step types: ([^.]+)\./.exec(STEP_TYPES_PREFIX)?.[1]?.split(", ") ?? [];
    expect([...listed].sort()).toEqual([...contract.stepTypes].sort());
    expect(listed).not.toContain("groupBy");
  });

  // HEL-1959: the per-type docs left add_pipeline_step's description (it overflowed the client limit);
  // describe_step_type returns each one verbatim and add_pipeline_step points at it.
  it("describe_step_type returns every per-type doc verbatim (nothing an existing spec requires is dropped)", async () => {
    const { handlers } = collect(registerStepTypeDocTools);
    for (const type of contract.stepTypes) {
      const result = await handlers["describe_step_type"]!({ type });
      expect(result.isError).toBeFalsy();
      expect(result.content[0]!.text).toContain(STEP_TYPE_DOCS[type] ?? "<missing>");
    }
  });

  it("add_pipeline_step points at describe_step_type for the per-type contracts", () => {
    const description = all["add_pipeline_step"]!.description ?? "";
    expect(description).toContain("describe_step_type({type})");
  });
});

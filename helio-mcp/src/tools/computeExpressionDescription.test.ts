/**
 * HEL-1314 seam test, MCP half. `shared-test-fixtures/compute-expression-functions.json` lists every
 * function the backend's compute grammar supports (`ComputeExpressionFunctionsSeamSpec` asserts it equals
 * `ExpressionEvaluator.SupportedFunctions`). Here every tool description an agent authors or validates a
 * compute step from must name each one, so a function added to the engine cannot go undocumented.
 */

import { readFileSync } from "node:fs";
import { join } from "node:path";

import type { HelioApi } from "../helioApi.js";
import { COMPUTE_EXPRESSION_DOC, COMPUTE_POINTER_DOC } from "./computeExpression.js";
import { registerPipelineProposalTools } from "./pipelineProposal.js";
import { describeStepType } from "./stepTypeDocs.js";
import { registerWriteTools } from "./write.js";

const { functions, operators, literals } = JSON.parse(
  readFileSync(
    join(__dirname, "../../../shared-test-fixtures/compute-expression-functions.json"),
    "utf8",
  ),
) as { functions: string[]; operators: string[]; literals: string[] };

function descriptions(register: (server: never, api: HelioApi) => void): Record<string, string> {
  const out: Record<string, string> = {};
  const server = {
    registerTool: (name: string, def: { description?: string }) => {
      out[name] = def.description ?? "";
    },
  };
  register(server as never, {} as HelioApi);
  return out;
}

describe("compute expression description (MCP side)", () => {
  // Only the "Functions: ..." list, so prose such as "no now()" never counts as a function name.
  const listed = (): string[] => {
    const start = COMPUTE_EXPRESSION_DOC.indexOf("Functions: ");
    const end = COMPUTE_EXPRESSION_DOC.indexOf(" date_trunc/add_days return");
    expect(start).toBeGreaterThanOrEqual(0);
    expect(end).toBeGreaterThan(start);
    const names = COMPUTE_EXPRESSION_DOC.slice(start, end).match(/\b[a-z_]+(?=\()/g) ?? [];
    return [...new Set(names)];
  };

  it("names exactly the functions in the shared fixture, in both directions", () => {
    expect([...listed()].sort()).toEqual([...functions].sort());
  });

  it("names every comparison and boolean operator and literal in the shared fixture", () => {
    for (const word of [...operators, ...literals]) {
      const escaped = word.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      expect(COMPUTE_EXPRESSION_DOC).toMatch(new RegExp(`(^|[\\s,(])${escaped}([\\s,).]|$)`));
    }
    expect(COMPUTE_EXPRESSION_DOC).toContain("if(cond,then,else)");
    expect(COMPUTE_EXPRESSION_DOC).toContain("three-valued");
  });

  it("documents the date functions' units, UTC semantics and the absence of now()", () => {
    expect(COMPUTE_EXPRESSION_DOC).toContain("seconds_between(end,start)");
    expect(COMPUTE_EXPRESSION_DOC).toContain("quarter, year");
    expect(COMPUTE_EXPRESSION_DOC).toContain("UTC");
    expect(COMPUTE_EXPRESSION_DOC).toContain("no now()");
  });

  // HEL-1959: the grammar left the three descriptions (they overflowed the client limit); it is
  // `STEP_TYPE_DOCS.compute`, which describe_step_type({type: "compute"}) returns verbatim, and each
  // description names that destination.
  it("is returned by describe_step_type for compute, and add_pipeline_step, propose_pipeline and analyze_pipeline_proposal point at it", () => {
    const write = descriptions(registerWriteTools);
    const proposal = descriptions(registerPipelineProposalTools);
    const result = describeStepType("compute");
    expect(result.isError).toBeFalsy();
    expect((result.content[0] as { text: string }).text).toContain(COMPUTE_EXPRESSION_DOC);
    expect(write["add_pipeline_step"]).toContain("describe_step_type({type})");
    expect(proposal["propose_pipeline"]).toContain(COMPUTE_POINTER_DOC);
    expect(proposal["analyze_pipeline_proposal"]).toContain(COMPUTE_POINTER_DOC);
  });
});

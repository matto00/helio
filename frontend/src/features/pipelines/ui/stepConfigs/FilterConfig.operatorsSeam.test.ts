// HEL-1766 seam test, frontend half. `shared-test-fixtures/pipeline-steps/step-type-contract.json` lists the filter
// operators the backend engine evaluates (`StepTypeContractSeamSpec` asserts it equals `FilterStep.SupportedOperators`).
// The editor must offer exactly those, so it can never save an operator the backend now rejects.
import fs from "node:fs";
import path from "node:path";

import { FILTER_OPERATORS } from "./FilterConfig";

function findRepoRoot(dir: string): string {
  if (fs.existsSync(path.join(dir, "shared-test-fixtures"))) return dir;
  const parent = path.dirname(dir);
  if (parent === dir) throw new Error("shared-test-fixtures not found above " + __dirname);
  return findRepoRoot(parent);
}

const contract = JSON.parse(
  fs.readFileSync(
    path.join(
      findRepoRoot(__dirname),
      "shared-test-fixtures/pipeline-steps/step-type-contract.json",
    ),
    "utf8",
  ),
) as { filter: { operators: string[] } };

describe("filter editor operators (shared fixture seam)", () => {
  it("offers exactly the operators the backend engine evaluates, in engine order", () => {
    expect(FILTER_OPERATORS.map((op) => op.value)).toEqual(contract.filter.operators);
  });
});

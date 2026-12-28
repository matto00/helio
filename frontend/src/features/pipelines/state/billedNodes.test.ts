// HEL-2288 (design.md D2): the client's node rule, over the same cases as the server's `BilledNodeReadsSpec`.

import fixture from "../../../../../shared-test-fixtures/billed-source-editor/nodes.json";
import { billedNodeReads, type RuleRoot, type RuleStep } from "./billedNodes";

interface Case {
  name: string;
  roots: { id: string; sourceId: string }[];
  steps: {
    id: string;
    rootId?: string;
    parentStepId?: string;
    op: string;
    source?: string;
    lane?: string;
    enabled?: boolean;
  }[];
  billed: string[];
}

const cases = fixture.cases as Case[];

describe("billedNodeReads", () => {
  it("has cases", () => {
    expect(cases.length).toBeGreaterThanOrEqual(8);
  });

  it.each(cases)("$name", ({ roots, steps, billed }) => {
    const ruleRoots: RuleRoot[] = roots.map((r) => ({ id: r.id, dataSourceId: r.sourceId }));
    const ruleSteps: RuleStep[] = steps.map((s) => ({
      id: s.id,
      rootId: s.rootId,
      parentStepId: s.parentStepId,
      enabled: s.enabled,
      config: s.source
        ? { secondaryInput: { kind: "source", dataSourceId: s.source } }
        : s.lane
          ? { secondaryInput: { kind: "lane", stepId: s.lane } }
          : {},
    }));
    const found = billedNodeReads(ruleRoots, ruleSteps, new Set(fixture.billedSourceIds));
    expect([...found.keys()].sort()).toEqual([...billed].sort());
  });
});

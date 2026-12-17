import { placeProposals } from "./proposalPlacement";
import type { ExtractedProposal } from "../../proposalExtraction";

// HEL-2043 D8: one element after the turn that holds each proposal's tool_use; only the newest proposal is current.

const at = (toolUseId: string, turnIndex: number): ExtractedProposal => ({
  toolUseId,
  kind: "dashboard",
  input: {},
  turnIndex,
});

describe("placeProposals", () => {
  it("keys each proposal by the turn of its tool_use and marks only the newest as current", () => {
    const placed = placeProposals([at("a", 1), at("b", 5)]);
    expect([...placed.keys()]).toEqual([1, 5]);
    expect(placed.get(1)).toEqual([{ proposal: at("a", 1), replaced: true }]);
    expect(placed.get(5)).toEqual([{ proposal: at("b", 5), replaced: false }]);
  });

  it("two proposals in one turn stay in order, only the last current", () => {
    const placed = placeProposals([at("a", 2), at("b", 2)]);
    expect(placed.get(2)?.map((p) => [p.proposal.toolUseId, p.replaced])).toEqual([
      ["a", true],
      ["b", false],
    ]);
  });

  it("nothing to place", () => {
    expect(placeProposals([]).size).toBe(0);
  });
});

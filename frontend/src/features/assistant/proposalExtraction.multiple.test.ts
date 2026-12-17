import { extractProposals } from "./proposalExtraction";
import type { ClaudeToolMessageDto } from "./types";

// HEL-2043 D8: every successful propose_* call, in transcript order, keyed by its tool_use id. A repeated id on either
// side (only a user-appended transcript can repeat one) is never a proposal: the backend answers 404 for it, so the
// client skips it too.

const use = (id: string, name: string, input: unknown): ClaudeToolMessageDto => ({
  role: "assistant",
  content: [{ blockType: "tool_use", id, name, input }],
});
const result = (id: string, content = "{}", isError = false): ClaudeToolMessageDto => ({
  role: "user",
  content: [{ blockType: "tool_result", toolUseId: id, content, isError }],
});
const text = (t: string): ClaudeToolMessageDto => ({
  role: "assistant",
  content: [{ blockType: "text", text: t }],
});

const PROPOSAL_ID = "11111111-1111-4111-8111-111111111111";

describe("extractProposals", () => {
  it("returns every successful proposal in order with its toolUseId and turn index", () => {
    const transcript = [
      text("hi"),
      use("t1", "propose_dashboard", { dashboardName: "A", panels: [] }),
      result("t1"),
      use("t2", "propose_patch_set", { edits: [] }),
      result("t2", JSON.stringify({ proposalId: PROPOSAL_ID })),
    ];
    const found = extractProposals(transcript);
    expect(found.map((p) => [p.toolUseId, p.kind, p.turnIndex])).toEqual([
      ["t1", "dashboard", 1],
      ["t2", "patch", 3],
    ]);
    expect((found[1].input as { proposalId?: string }).proposalId).toBe(PROPOSAL_ID);
  });

  it("skips an errored or unanswered call", () => {
    const transcript = [
      use("t1", "propose_dashboard", {}),
      result("t1", "{}", true),
      use("t2", "propose_dashboard", {}),
    ];
    expect(extractProposals(transcript)).toEqual([]);
  });

  it("skips an id that repeats on tool_use or on tool_result (first-wins is not enough: neither is a proposal)", () => {
    const repeatedUse = [
      use("dup", "propose_dashboard", { dashboardName: "A", panels: [] }),
      use("dup", "propose_dashboard", { dashboardName: "B", panels: [] }),
      result("dup"),
      use("ok", "propose_dashboard", { dashboardName: "C", panels: [] }),
      result("ok"),
    ];
    expect(extractProposals(repeatedUse).map((p) => p.toolUseId)).toEqual(["ok"]);
    const repeatedResult = [use("dup", "propose_dashboard", {}), result("dup"), result("dup")];
    expect(extractProposals(repeatedResult)).toEqual([]);
  });

  it("the last of them is the latest proposal", () => {
    const transcript = [
      use("t1", "propose_dashboard", { dashboardName: "A", panels: [] }),
      result("t1"),
      use("t2", "propose_dashboard", { dashboardName: "B", panels: [] }),
      result("t2"),
    ];
    expect(extractProposals(transcript).at(-1)?.input).toEqual({ dashboardName: "B", panels: [] });
  });
});

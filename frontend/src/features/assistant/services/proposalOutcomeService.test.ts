import fs from "node:fs";
import path from "node:path";

import { httpClient } from "../../../services/httpClient";
import { applyProposalOutcome, rejectProposalOutcome } from "./proposalOutcomeService";
import { parseProposalOutcomes } from "../proposalOutcomeWire";

// HEL-2043 seam: the real routes write shared-test-fixtures/assistant-proposal-outcomes/*.json
// (AssistantProposalOutcomeSeamSpec); this test feeds those exact bodies through the client's decoder and service.

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));

const mockedPost = jest.mocked(httpClient.post);

const FIXTURES = path.resolve(
  __dirname,
  "../../../../../shared-test-fixtures/assistant-proposal-outcomes",
);
const fixture = (name: string): unknown =>
  JSON.parse(fs.readFileSync(path.join(FIXTURES, name), "utf8"));

function httpError(status: number, data: unknown) {
  return Object.assign(new Error("request failed"), {
    isAxiosError: true,
    response: { status, data },
  });
}

beforeEach(() => jest.resetAllMocks());

describe("proposalOutcomeService against the real routes' fixtures", () => {
  it("decodes the conversation's proposalOutcomes", () => {
    const body = fixture("conversation-outcomes.json") as { proposalOutcomes: unknown };
    const outcomes = parseProposalOutcomes(body.proposalOutcomes);
    expect(outcomes).toHaveLength(1);
    expect(outcomes[0]).toMatchObject({
      toolUseId: "tu_seam",
      kind: "dashboard",
      status: "applied",
      retryable: false,
      links: [{ kind: "dashboard", name: "Seam Board" }],
      notes: [],
    });
  });

  it("apply 200 is a recorded outcome", async () => {
    mockedPost.mockResolvedValueOnce({ data: fixture("apply-200.json") });
    const decision = await applyProposalOutcome("c1", "tu_seam", {
      proposal: { dashboardName: "Seam Board", panels: [] },
    });
    expect(mockedPost).toHaveBeenCalledWith(
      "/api/assistant-conversations/c1/proposals/tu_seam/apply",
      {
        proposal: { dashboardName: "Seam Board", panels: [] },
      },
    );
    expect(decision).toMatchObject({ kind: "recorded", outcome: { status: "applied" } });
  });

  it("a tool_use id with a slash stays one URL segment (the transcript is user-writable)", async () => {
    mockedPost.mockResolvedValue({ data: fixture("apply-200.json") });
    await applyProposalOutcome("c1", "a/b?c", { proposal: { dashboardName: "x", panels: [] } });
    await rejectProposalOutcome("c1", "a/b?c");
    expect(mockedPost).toHaveBeenNthCalledWith(
      1,
      "/api/assistant-conversations/c1/proposals/a%2Fb%3Fc/apply",
      expect.anything(),
    );
    expect(mockedPost).toHaveBeenNthCalledWith(
      2,
      "/api/assistant-conversations/c1/proposals/a%2Fb%3Fc/reject",
      undefined,
    );
  });

  it("409 PROPOSAL_ALREADY_DECIDED carries the outcome", async () => {
    mockedPost.mockRejectedValueOnce(httpError(409, fixture("conflict-outcome.json")));
    const decision = await applyProposalOutcome("c1", "tu_seam", {
      proposal: { dashboardName: "x", panels: [] },
    });
    expect(decision).toMatchObject({
      kind: "decided",
      outcome: { toolUseId: "tu_seam", status: "applied" },
    });
  });

  it("409 PROPOSAL_REPLACED is replaced", async () => {
    mockedPost.mockRejectedValueOnce(httpError(409, fixture("conflict-replaced.json")));
    expect(await rejectProposalOutcome("c1", "tu_seam")).toEqual({ kind: "replaced" });
  });

  it("409 PATCH_SET_STALE is a stale rejection with its targets", async () => {
    const body = {
      code: "PATCH_SET_STALE",
      message: "changed",
      staleTargets: [{ index: 0, kind: "panel", id: "p1" }],
    };
    mockedPost.mockRejectedValueOnce(httpError(409, body));
    expect(await applyProposalOutcome("c1", "t", { patchSet: { edits: [] } })).toEqual({
      kind: "stale",
      rejection: body,
    });
  });

  it.each([
    ["no response", Object.assign(new Error("Network Error"), { isAxiosError: true })],
    ["503", httpError(503, { message: "busy" })],
    ["504", httpError(504, "")],
  ])("%s is no-response (the card polls and never re-sends)", async (_name, err) => {
    mockedPost.mockRejectedValueOnce(err);
    expect(
      await applyProposalOutcome("c1", "t", { proposal: { dashboardName: "x", panels: [] } }),
    ).toEqual({
      kind: "no-response",
    });
  });

  it("any other error carries the server's message", async () => {
    mockedPost.mockRejectedValueOnce(httpError(404, { message: "Not found." }));
    expect(await rejectProposalOutcome("c1", "t")).toEqual({
      kind: "failed",
      message: "Not found.",
    });
  });
});

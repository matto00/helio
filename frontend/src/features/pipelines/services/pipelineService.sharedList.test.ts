// HEL-2077, the client half of the shared pipeline list seam: the request opts in with `include=shared`, and the body the
// REAL route writes (the committed fixture, written by `PipelineSharedListSeamSpec`) keeps every item's `accessRole`
// through `normalizePipelineSummary`, so the client reads the owner, viewer and editor items the server wrote.
import { readFileSync } from "fs";
import { resolve } from "path";

import { httpClient } from "../../../services/httpClient";
import { normalizePipelineSummary } from "../state/pipelinesThunks";
import { isSharedPipeline, pipelineListRole } from "../state/pipelineListAccess";
import type { PipelineSummary } from "../types/pipelineStep";
import { getPipelines } from "./pipelineService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));
const get = jest.mocked(httpClient.get);

const wire = JSON.parse(
  readFileSync(
    resolve(
      __dirname,
      "../../../../../shared-test-fixtures/pipeline-list/shared-list-response.json",
    ),
    "utf8",
  ),
) as PipelineSummary[];

describe("pipeline list seam (HEL-2077)", () => {
  beforeEach(() => {
    get.mockReset();
    get.mockResolvedValue({ data: wire });
  });

  it("requests the shared-inclusive list", async () => {
    await getPipelines();
    expect(get).toHaveBeenCalledWith("/api/pipelines", { params: { include: "shared" } });
  });

  it("keeps each root's own id, never the pipeline's", async () => {
    const items = (await getPipelines()).map(normalizePipelineSummary);
    expect(items.map((p) => p.roots[0].id)).toEqual([
      "{{ROOT_EDITOR}}",
      "{{ROOT_VIEWER}}",
      "{{ROOT_OWN}}",
    ]);
    items.forEach((p) => expect(p.roots[0].id).not.toBe(p.id));
  });

  it("keeps the role of the owner, viewer and editor items the server wrote", async () => {
    const items = (await getPipelines()).map(normalizePipelineSummary);
    expect(items.map((p) => [p.name, p.accessRole])).toEqual([
      ["Shared as editor", "editor"],
      ["Shared as viewer", "viewer"],
      ["Mine", "owner"],
    ]);
    const grantee = "{{USER_GRANTEE}}";
    expect(items.map((p) => pipelineListRole(p, grantee))).toEqual(["editor", "viewer", "owner"]);
    expect(items.map((p) => isSharedPipeline(p, grantee))).toEqual([true, true, false]);
    // never-run pipelines still arrive with the null last-run fields the rest of the client trusts
    expect(items.every((p) => p.lastRunAt === null && p.lastRunStatus === null)).toBe(true);
  });
});

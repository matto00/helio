// HEL-2096, the client half of the shared schedule list seam: the request opts in with `include=shared`, and the body
// the REAL route writes (the committed fixture, written by `PipelineScheduleSharedListSeamSpec`) keeps every item's
// `accessRole` through the service's normalization, with null run times restored.
import { readFileSync } from "fs";
import { resolve } from "path";

import { httpClient } from "../../../services/httpClient";
import { fetchPipelineScheduleList } from "./pipelineScheduleListService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn() },
}));
const get = jest.mocked(httpClient.get);

const wire = JSON.parse(
  readFileSync(
    resolve(
      __dirname,
      "../../../../../shared-test-fixtures/pipeline-schedules/shared-schedule-list-response.json",
    ),
    "utf8",
  ),
);

describe("pipeline schedule list seam (HEL-2096)", () => {
  beforeEach(() => {
    get.mockReset();
    get.mockResolvedValue({ data: wire });
  });

  it("requests the shared-inclusive list, once", async () => {
    await fetchPipelineScheduleList();
    expect(get).toHaveBeenCalledTimes(1);
    expect(get).toHaveBeenCalledWith("/api/pipeline-schedules", { params: { include: "shared" } });
  });

  it("keeps each item's accessRole and normalizes absent run times to null", async () => {
    const list = await fetchPipelineScheduleList();
    expect(list.items.map((i) => i.accessRole)).toEqual(["owner", "viewer", "editor"]);
    const editor = list.items[2];
    expect(editor.nextRunAt).toBeNull();
    expect(editor.lastRunAt).toBeNull();
    expect(list.items[1].pipelineId).toBe("{{PIPELINE_VIEWER}}");
  });
});

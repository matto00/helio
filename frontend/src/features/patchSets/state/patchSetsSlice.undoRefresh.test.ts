import { waitFor } from "@testing-library/react";

import { store } from "../../../store/store";
import {
  getPipelineById,
  getPipelineSteps,
  getPipelines,
} from "../../pipelines/services/pipelineService";
import { listOutputs } from "../../pipelines/services/outputService";
import { fetchPipelineById } from "../../pipelines/state/pipelinesThunks";
import { fetchSourceReferences, fetchSources } from "../../sources/services/dataSourceService";
import { undoPatchSet as undoPatchSetRequest } from "../services/patchSetService";
import type { PatchSet } from "../types/patchSet";
import { undoPatchSet } from "./patchSetsSlice";

// HEL-2043 (evaluation-4): undoing a pipeline, pipeline step, Output or data source change refreshes the pipeline and source
// lists the app already holds. `fetchPipelines` skips once loaded, so the undo uses the unconditional list read.

jest.mock("../services/patchSetService", () => ({
  ...jest.requireActual("../services/patchSetService"),
  undoPatchSet: jest.fn(),
}));
jest.mock("../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../pipelines/services/pipelineService"),
  getPipelines: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
}));
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  listOutputs: jest.fn(),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(),
  fetchSourceReferences: jest.fn(),
}));

const patchSet = (kind: string, op: "update" | "create" | "delete"): PatchSet =>
  ({ edits: [{ target: { kind, id: "x" }, op, patch: {} }] }) as unknown as PatchSet;

async function undo(set: PatchSet) {
  jest.mocked(undoPatchSetRequest).mockResolvedValue({ edits: [{ index: 0 }] } as never);
  await (store.dispatch as unknown as (a: unknown) => Promise<unknown>)(
    undoPatchSet({ applicationId: "app-1", patchSet: set }),
  );
}

beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(getPipelines).mockResolvedValue([]);
  jest.mocked(fetchSources).mockResolvedValue([]);
  jest.mocked(fetchSourceReferences).mockResolvedValue([]);
});

describe("undoPatchSet refreshes the lists its edits touched", () => {
  it.each(["pipeline", "pipelineStep", "output"])("%s: pipelines are read again", async (kind) => {
    await undo(patchSet(kind, "update"));
    await waitFor(() => expect(getPipelines).toHaveBeenCalledTimes(1));
    expect(fetchSources).not.toHaveBeenCalled();
  });

  it("dataSource: sources are read again, pipelines are not", async () => {
    await undo(patchSet("dataSource", "update"));
    await waitFor(() => expect(fetchSources).toHaveBeenCalledTimes(1));
    expect(getPipelines).not.toHaveBeenCalled();
  });

  it("a pipeline create also reads sources (its inline sources go with it)", async () => {
    await undo(patchSet("pipeline", "create"));
    await waitFor(() => expect(getPipelines).toHaveBeenCalledTimes(1));
    expect(fetchSources).toHaveBeenCalledTimes(1);
  });

  it("a panel-only patch set reads neither list", async () => {
    await undo(patchSet("panel", "update"));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(getPipelines).not.toHaveBeenCalled();
    expect(fetchSources).not.toHaveBeenCalled();
  });
});

describe("the pipeline page the app already holds", () => {
  it("is read again (summary, steps, Outputs) after an Output edit is undone", async () => {
    jest.mocked(getPipelineById).mockResolvedValue({ id: "open-1", name: "Open" } as never);
    jest.mocked(getPipelineSteps).mockResolvedValue([]);
    jest.mocked(listOutputs).mockResolvedValue([]);
    store.dispatch(
      fetchPipelineById.fulfilled({ id: "open-1", name: "Open" } as never, "r", "open-1"),
    );
    jest.mocked(getPipelineById).mockClear();
    await undo(patchSet("output", "create"));
    await waitFor(() => expect(getPipelineById).toHaveBeenCalledWith("open-1"));
    expect(getPipelineSteps).toHaveBeenCalledWith("open-1");
    expect(listOutputs).toHaveBeenCalled();
  });
});

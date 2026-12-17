import { act, renderHook, waitFor } from "@testing-library/react";

import { getPipelineById } from "../../pipelines/services/pipelineService";
import type { Output } from "../../pipelines/types/output";
import type { PipelineSummary } from "../../pipelines/types/pipelineStep";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { subscribeToPipelineTerminal } from "../services/pipelineRunFanout";
import { refreshHeldOutputs } from "../state/outputFreshness";
import { fetchOutputMeta, getOutputMetaCached } from "../state/outputMetaCache";
import { useDashboardMeta } from "./useDashboardMeta";

// HEL-2043 (skeptic-final-3, facts line): the dashboard meta row follows an apply or an Undo (a source rename, a pipeline rename,
// an Output change) through the refresh a mounted panel follows, keeps what it shows until the new answer arrives, lets only the
// newest answer win, and makes no request when it is not mounted.
jest.mock("../../pipelines/services/pipelineService", () => ({ getPipelineById: jest.fn() }));
jest.mock("../services/pipelineRunFanout", () => ({ subscribeToPipelineTerminal: jest.fn() }));
jest.mock("../state/outputMetaCache", () => ({
  fetchOutputMeta: jest.fn(),
  getOutputMetaCached: jest.fn(),
}));

const getPipeline = jest.mocked(getPipelineById);
const fetchOutput = jest.mocked(fetchOutputMeta);
const cached = jest.mocked(getOutputMetaCached);

const output = (id: string): Output =>
  ({
    id,
    pipelineId: "pl",
    ownerId: "u",
    name: id,
    kind: "table",
    config: {},
    schema: [],
  }) as unknown as Output;
const summary = (source: string, lastRunAt = "2026-10-15T09:00:00Z"): PipelineSummary =>
  ({
    id: "pl",
    name: "pl",
    roots: [{ id: "r", dataSourceId: "d", dataSourceName: source }],
    lastRunStatus: "succeeded",
    lastRunAt,
    lastRunRowCount: null,
  }) as unknown as PipelineSummary;

function deferred<T>() {
  let resolve!: (v: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

const panels = [makeOutputPanel({ id: "p1", config: { outputId: "o1" } })];

beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(subscribeToPipelineTerminal).mockImplementation(() => () => undefined);
  cached.mockReturnValue(undefined);
  fetchOutput.mockImplementation((id) => Promise.resolve(output(id)));
});

describe("useDashboardMeta follows an apply and an Undo", () => {
  it("a source renamed by an apply shows without leaving the board, and the old name stays until it arrives", async () => {
    getPipeline.mockResolvedValueOnce(summary("Orders"));
    const { result } = renderHook(() => useDashboardMeta("d1", panels));
    await waitFor(() => expect(result.current.sources).toEqual(["Orders"]));
    const next = deferred<PipelineSummary>();
    getPipeline.mockReturnValueOnce(next.promise);
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(getPipeline).toHaveBeenCalledTimes(2));
    expect(result.current.sources).toEqual(["Orders"]);
    await act(async () => next.resolve(summary("Orders v2")));
    expect(result.current.sources).toEqual(["Orders v2"]);
  });

  it("an Output changed by an apply is read again", async () => {
    getPipeline.mockResolvedValue(summary("Orders"));
    renderHook(() => useDashboardMeta("d1", panels));
    await waitFor(() => expect(fetchOutput).toHaveBeenCalledTimes(1));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(fetchOutput).toHaveBeenCalledTimes(2));
  });

  it("two refreshes in a row: only the newest answer wins, whichever lands last", async () => {
    getPipeline.mockResolvedValueOnce(summary("Orders"));
    const { result } = renderHook(() => useDashboardMeta("d1", panels));
    await waitFor(() => expect(result.current.sources).toEqual(["Orders"]));
    const older = deferred<PipelineSummary>();
    const newer = deferred<PipelineSummary>();
    getPipeline.mockReturnValueOnce(older.promise).mockReturnValueOnce(newer.promise);
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(getPipeline).toHaveBeenCalledTimes(2));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(getPipeline).toHaveBeenCalledTimes(3));
    await act(async () => newer.resolve(summary("Newest")));
    await act(async () => older.resolve(summary("Older")));
    expect(result.current.sources).toEqual(["Newest"]);
  });

  it("an unmounted board causes no request", async () => {
    getPipeline.mockResolvedValue(summary("Orders"));
    const { unmount } = renderHook(() => useDashboardMeta("d1", panels));
    await waitFor(() => expect(getPipeline).toHaveBeenCalledTimes(1));
    unmount();
    act(() => refreshHeldOutputs());
    await act(async () => undefined);
    expect(getPipeline).toHaveBeenCalledTimes(1);
    expect(fetchOutput).toHaveBeenCalledTimes(1);
  });
});

// HEL-2276 D12: what a finished run does to held Output metadata.

import * as outputService from "../../pipelines/services/outputService";
import type { Output } from "../../pipelines/types/output";
import { invalidateOutput, resetOutputFreshness, retain } from "./outputFreshness";
import {
  fetchOutputMeta,
  getOutputMetaCached,
  invalidateForRun,
  markRefreshDelivered,
  refreshSeqOf,
  seedOutputMeta,
  withSchema,
} from "./outputMetaCache";

jest.mock("../../pipelines/services/outputService", () => ({ getOutputById: jest.fn() }));
const read = jest.mocked(outputService.getOutputById);

const output = (id: string, pipelineId: string, name = "first"): Output => ({
  id,
  pipelineId,
  ownerId: "u1",
  name,
  kind: "table",
  config: {},
  schema: [],
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
});

beforeEach(() => {
  jest.useFakeTimers();
  read.mockReset();
  read.mockImplementation((id) => Promise.resolve(output(id, `pipe-of-${id}`)));
});

afterEach(() => {
  resetOutputFreshness();
  jest.useRealTimers();
});

const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);

/** A mounted card's metadata, read now. */
async function hold(id: string) {
  retain(id);
  await fetchOutputMeta(id);
  read.mockClear();
}

// A table adopts its saved settings again when this number changes, so a run's new columns must not change it.
it("hands a card a changed schema under the same refresh number and the same config", () => {
  const shown = output("o1", "p", "n");
  markRefreshDelivered(shown);
  const next = withSchema(shown, [{ name: "added", type: "string" }]);
  expect(next.schema).toEqual([{ name: "added", type: "string" }]);
  expect(next.config).toBe(shown.config);
  expect(refreshSeqOf(next)).toBe(refreshSeqOf(shown));
  expect(withSchema(next, next.schema)).toBe(next);
});

it("keeps metadata read less than 60 s ago across a run, with no request", async () => {
  await hold("o1");
  await advance(59_000);
  invalidateForRun(["pipe-of-o1"]);
  await fetchOutputMeta("o1");
  expect(getOutputMetaCached("o1")).toBeDefined();
  expect(read).not.toHaveBeenCalled();
});

it("keeps every pipeline's metadata when several are announced together", async () => {
  await Promise.all([hold("o1"), hold("o2"), hold("o3")]);
  invalidateForRun(["pipe-of-o1", "pipe-of-o2", "pipe-of-o3"]);
  for (const id of ["o1", "o2", "o3"]) expect(getOutputMetaCached(id)).toBeDefined();
});

it("reads it again once it is 60 s old, and shows the old one until the answer is in", async () => {
  await hold("o1");
  await advance(10_000);
  invalidateForRun(["pipe-of-o1"]);
  await advance(50_000);
  expect(read).not.toHaveBeenCalled(); // a next refresh would read it now
  let answer: (value: Output) => void = () => undefined;
  read.mockImplementationOnce(() => new Promise((resolve) => (answer = resolve)));

  const again = fetchOutputMeta("o1");
  expect(read).toHaveBeenCalledTimes(1);
  expect(getOutputMetaCached("o1")?.name).toBe("first"); // phone swap and story kind lookups
  answer(output("o1", "pipe-of-o1", "second"));
  await again;
  expect(getOutputMetaCached("o1")?.name).toBe("second");
});

it("is read again by the page's timer when no refresh comes, once, for mounted cards only", async () => {
  await hold("o1");
  await fetchOutputMeta("o2"); // no card
  read.mockClear();
  invalidateForRun(["pipe-of-o1", "pipe-of-o2"]);
  await advance(64_999);
  expect(read).not.toHaveBeenCalled();
  await advance(1);
  expect(read.mock.calls).toEqual([["o1", { join: true }]]);
  await advance(600_000);
  expect(read).toHaveBeenCalledTimes(1);
});

it("never makes usable what an edit had made invalid: edit, run, remount reads afresh", async () => {
  await hold("o1");
  invalidateOutput("o1");
  invalidateForRun(["pipe-of-o1"]);
  expect(getOutputMetaCached("o1")).toBeUndefined();
  read.mockResolvedValueOnce(output("o1", "pipe-of-o1", "edited"));
  await fetchOutputMeta("o1");
  expect(read).toHaveBeenCalledTimes(1);
  expect(getOutputMetaCached("o1")?.name).toBe("edited");
});

it("reads a restored copy again at the next fetch after a run, still showing it meanwhile", async () => {
  retain("o1");
  seedOutputMeta("o1", output("o1", "pipe-of-o1", "restored"));
  invalidateForRun(["pipe-of-o1"]);
  expect(getOutputMetaCached("o1")?.name).toBe("restored");
  await fetchOutputMeta("o1");
  expect(read).toHaveBeenCalledTimes(1);
});

import {
  currentGeneration,
  registerOutputPipeline,
  resetOutputFreshness,
} from "../state/outputFreshness";
import { hasRunBaseline } from "./pipelineRunFanout";
import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-1392 design.md D5 -- the last terminal run id observed per pipeline outlives the shared
// connection, so a run that finished while no card was subscribed is noticed on reconnect.

const h = runStreamHarness();

describe("pipelineRunFanout run baseline across a resubscribe (HEL-1392)", () => {
  it("notifies a resubscriber about a run that finished while nobody was subscribed", async () => {
    registerOutputPipeline("out-A", "pipe-A");
    h.server.record("pipe-A", "run-1", "succeeded", LONG_AGO());
    const first = await h.open("pipe-A");
    expect(hasRunBaseline("pipe-A")).toBe(true);
    expect(first.told).not.toHaveBeenCalled();
    first.leave();
    await h.advance(1_000);

    h.server.record("pipe-A", "run-2");
    const generation = currentGeneration("out-A");
    const second = await h.open("pipe-A");
    await h.advance(1_999);
    expect(second.told).not.toHaveBeenCalled();
    await h.advance(1);

    expect(second.told).toHaveBeenCalledTimes(1);
    expect(currentGeneration("out-A")).toBeGreaterThan(generation);
  });

  it("does not notify, or invalidate, when the resubscriber sees the run it already knew", async () => {
    registerOutputPipeline("out-B", "pipe-B");
    h.server.record("pipe-B", "run-1", "succeeded", LONG_AGO());
    const first = await h.open("pipe-B");
    first.leave();
    await h.advance(1_000);
    const generation = currentGeneration("out-B");
    const second = await h.open("pipe-B");
    await h.advance(5_000);
    expect(second.told).not.toHaveBeenCalled();
    expect(currentGeneration("out-B")).toBe(generation);
  });

  it.each([
    ["latest run still running", "running" as const],
    ["pipeline has never run", null],
  ])("records no baseline when the %s", async (_name, status) => {
    const id = `pipe-${_name}`;
    if (status !== null) h.server.record(id, "run-1", status);
    await h.open(id);
    await h.advance(5_000);
    expect(hasRunBaseline(id)).toBe(false);
  });

  it("records no baseline when runs/latest fails", async () => {
    global.fetch = jest.fn(() =>
      Promise.reject(new Error("network down")),
    ) as unknown as typeof fetch;
    h.watch("pipe-failed-latest");
    await h.advance(60_000);
    expect(hasRunBaseline("pipe-failed-latest")).toBe(false);
  });

  it("forgets every recorded run id when the freshness state is reset (logout)", async () => {
    h.server.record("pipe-reset", "run-1", "succeeded", LONG_AGO());
    const { leave } = await h.open("pipe-reset");
    expect(hasRunBaseline("pipe-reset")).toBe(true);
    leave();
    resetOutputFreshness();
    expect(hasRunBaseline("pipe-reset")).toBe(false);
  });

  it("a live succeeded event invalidates the pipeline's Outputs", async () => {
    registerOutputPipeline("out-live", "pipe-live");
    const { told } = await h.open("pipe-live");
    const generation = currentGeneration("out-live");
    await h.run("pipe-live", "live-1");
    expect(told).toHaveBeenCalledTimes(1);
    expect(currentGeneration("out-live")).toBeGreaterThan(generation);
  });
});

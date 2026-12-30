import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-1094 task 3.2 / HEL-1174 / HEL-1207: who is told about which run.

const h = runStreamHarness();

describe("subscribeToPipelineSucceeded — scoped refetch only (task 3.2, C6)", () => {
  it("does not call a listener for a different pipelineId when an unrelated pipeline succeeds", async () => {
    const a = h.watch("pipe-3-2-a");
    const b = h.watch("pipe-3-2-b");
    await h.settled();
    await h.accept();

    await h.run("pipe-3-2-a", "a1");
    await h.advance(5_000);

    expect(a.told).toHaveBeenCalledTimes(1);
    expect(b.told).not.toHaveBeenCalled();
  });

  it("does not call a listener when its watched pipeline fails rather than succeeds", async () => {
    const { told } = await h.open("pipe-3-2-c");
    await h.run("pipe-3-2-c", "f1", "failed");
    await h.advance(5_000);
    expect(told).not.toHaveBeenCalled();
  });
});

describe("a run that ended while nothing carried it (HEL-1174)", () => {
  it("does not fire on the very first connect, even when the pipeline's latest run is already succeeded", async () => {
    h.server.record("pipe-4-1", "run-already-done", "succeeded", LONG_AGO());
    const { told } = await h.open("pipe-4-1");
    await h.advance(5_000);
    expect(told).not.toHaveBeenCalled();
  });

  it("fires when a run that was in-flight (queued) at mount time later succeeds via the live SSE path, with the SAME run id", async () => {
    h.server.record("pipe-4-6", "run-inflight", "queued");
    const { told } = await h.open("pipe-4-6");
    expect(told).not.toHaveBeenCalled();

    await h.run("pipe-4-6", "run-inflight");

    expect(told).toHaveBeenCalledTimes(1);
  });

  it("HEL-1174 regression: a run completing entirely during the reconnect gap is still observed via reconcile-on-connect", async () => {
    const { told } = await h.open("pipe-4-2");
    await h.run("pipe-4-2", "run-1");
    expect(told).toHaveBeenCalledTimes(1);
    h.server.lastStream().close();
    h.server.record("pipe-4-2", "run-2"); // no event: the stream is down
    await h.advance(1_000);
    await h.accept();
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a run id already observed via a live SSE event is not re-fired when the following reconcile call redundantly reports the same id", async () => {
    const { told } = await h.open("pipe-4-3");
    await h.run("pipe-4-3", "run-1");
    await h.reconnect();
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("does not fire when a RECONNECT's reconcile call reports a NEW but non-succeeded (failed) run", async () => {
    const { told } = await h.open("pipe-4-4");
    await h.run("pipe-4-4", "run-1");
    await h.pastTheGap();
    h.server.record("pipe-4-4", "run-2-failed", "failed");
    await h.reconnect();
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("does not fire when reconcile reports 404 (pipeline has never run)", async () => {
    const { told } = h.watch("pipe-4-5");
    await h.settled();
    h.server.lastStream().refuse(404); // an older server: the latest run is read, and answers 404
    await h.advance(5_000);
    expect(h.server.latestReads).toEqual(["pipe-4-5"]);
    expect(told).not.toHaveBeenCalled();
  });
});

describe("subscribeToPipelineTerminal (HEL-1207)", () => {
  it("fires on a failed run (which the succeeded-only listener ignores) and on succeeded, once per run", async () => {
    const { told, terminal } = await h.open("pipe-term-1");

    await h.run("pipe-term-1", "r1", "failed");
    expect(terminal).toHaveBeenCalledTimes(1);
    expect(told).not.toHaveBeenCalled();

    await h.pastTheGap();
    await h.run("pipe-term-1", "r2");
    expect(terminal).toHaveBeenCalledTimes(2);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("keeps the shared connection open for a terminal-only subscriber and closes on its unsubscribe", async () => {
    const { subscribeToPipelineTerminal } = await import("./pipelineRunFanout");
    const unsub = subscribeToPipelineTerminal("pipe-term-2", jest.fn());
    await h.settled();
    await h.accept();
    await h.advance(1_000);
    expect(h.server.lastStream().aborted()).toBe(false);
    unsub();
    await h.advance(150);
    expect(h.server.lastStream().aborted()).toBe(true);
  });
});

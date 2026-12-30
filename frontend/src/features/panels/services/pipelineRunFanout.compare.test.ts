import { resetOutputFreshness } from "../state/outputFreshness";
import { getObservedRunId } from "./pipelineRunFanout";
import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-2269 design.md D1-D5 / HEL-2276 D8 -- what the stream's first snapshot may and may not tell.

const h = runStreamHarness();

/** A stream open on `pipelineId`, whose record held `before` long before it was watched. */
async function open(pipelineId: string, before: string | null) {
  if (before !== null) h.server.record(pipelineId, before, "succeeded", LONG_AGO());
  return h.open(pipelineId);
}

/** A run succeeds between the watch and the stream being accepted: it now waits for its event. */
async function openWithPending(pipelineId: string) {
  h.server.record(pipelineId, `${pipelineId}-old`, "succeeded", LONG_AGO());
  const watched = h.watch(pipelineId);
  await h.settled();
  h.server.record(pipelineId, `${pipelineId}-new`);
  await h.accept();
  return watched;
}

/** A terminal event of `runId` on the stream, without recording it again. */
async function event(pipelineId: string, status: "succeeded" | "failed", runId: string) {
  h.server.lastStream().push(pipelineId, status, runId);
  await h.settle();
}

describe("what is not told", () => {
  it("a plain page load tells nobody, with no read beside the stream", async () => {
    const { told, terminal } = await open("plain", "r1");
    await h.advance(10_000);
    expect(told).not.toHaveBeenCalled();
    expect(terminal).not.toHaveBeenCalled();
    expect(h.server.fetch).toHaveBeenCalledTimes(1);
  });

  it("an adopted run is told once by its event, not again by a repeat", async () => {
    const { told } = await open("once", "r1");
    await event("once", "succeeded", "r1");
    await h.pastTheGap();
    await event("once", "succeeded", "r1");
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a running run is not in the snapshot, so its event tells", async () => {
    h.server.record("running", "r1", "running");
    const { told } = await h.open("running");
    expect(getObservedRunId("running")).toBeUndefined();
    await event("running", "succeeded", "r1");
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("two runs end close together: the record naming the earlier one tells nothing more", async () => {
    const { told } = await open("close", null);
    await h.run("close", "run-b");
    await h.pastTheGap();
    await event("close", "succeeded", "run-a");
    await h.pastTheGap();
    await h.reconnect(); // the record still names run-b
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a failed run in the record is told at once to terminal listeners, and its event is dropped", async () => {
    const { told, terminal } = await open("failed", "r1");
    h.server.record("failed", "r2", "failed");
    await h.reconnect();
    expect(terminal).toHaveBeenCalledTimes(1);
    await h.pastTheGap();
    await event("failed", "failed", "r2");
    expect(terminal).toHaveBeenCalledTimes(1);
    expect(told).not.toHaveBeenCalled();
  });

  it("a dry run tells nobody", async () => {
    const { told, terminal } = await open("dry", "r1");
    await h.run("dry", "r2", "dry_run");
    await h.reconnect();
    await h.advance(5_000);
    expect(told).not.toHaveBeenCalled();
    expect(terminal).not.toHaveBeenCalled();
    expect(getObservedRunId("dry")).toBe("r2");
  });
});

describe("reconnects and leaving", () => {
  it("a run found while the stream is refused is told", async () => {
    const { told } = await open("refused", "r1");
    h.server.lastStream().close();
    await h.advance(1_000);
    h.server.lastStream().refuse();
    await h.advance(2_000);
    h.server.record("refused", "r2");
    await h.accept();
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a reconnect needs no read beside the stream", async () => {
    await open("reconnect-reads", null);
    await h.run("reconnect-reads", "r1");
    await h.reconnect();
    await h.advance(10_000);
    expect(h.server.latestReads).toEqual([]);
  });

  it.each(["settling wait", "stream opening", "retry wait"])(
    "leaving during the %s tells nothing and retries nothing",
    async (during) => {
      h.server.record(`leave ${during}`, "r1");
      const { told, leave } = h.watch(`leave ${during}`);
      if (during !== "settling wait") await h.settled();
      if (during === "retry wait") {
        h.server.lastStream().refuse();
        await h.settle();
      }
      leave();
      await h.advance(60_000);
      expect(told).not.toHaveBeenCalled();
      expect(h.server.streams).toHaveLength(during === "settling wait" ? 0 : 1);
      expect(jest.getTimerCount()).toBe(0);
    },
  );

  it("a run known only from a live event is compared with the next snapshot", async () => {
    const { told } = await open("live-only", null);
    await h.run("live-only", "r1");
    await h.pastTheGap();
    h.server.record("live-only", "r2");
    await h.reconnect();
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a return to a pipeline that never ran opens once and tells nobody", async () => {
    const first = await open("never-ran", null);
    first.leave();
    await h.advance(1_000);
    const { told } = await open("never-ran", null);
    await h.advance(5_000);
    expect(h.server.streams).toHaveLength(2);
    expect(told).not.toHaveBeenCalled();
  });

  it("a first run that finished while away is told once on the return", async () => {
    const first = await open("first-away", null);
    first.leave();
    await h.advance(1_000);
    h.server.record("first-away", "r1", "succeeded", LONG_AGO()); // older than any watching
    const { told } = await h.open("first-away");
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe("the stream stays open after a terminal event (HEL-2276)", () => {
  it("the event tells the listeners at once, with no timer advanced", async () => {
    const { told } = await open("at-once", null);
    h.server.lastStream().push("at-once", "succeeded", "r1");
    for (let i = 0; i < 20; i++) await Promise.resolve();
    expect(told).toHaveBeenCalledTimes(1);
    expect(h.server.streams).toHaveLength(1);
  });

  it("two pipelines whose runs end together are each told once", async () => {
    const first = h.watch("two-a");
    const second = h.watch("two-b");
    await h.settled();
    await h.accept();
    h.server.lastStream().push("two-a", "succeeded", "a1");
    h.server.lastStream().push("two-b", "succeeded", "b1");
    await h.settle();
    expect(first.told).toHaveBeenCalledTimes(1);
    await h.pastTheGap(); // the second arrived in its own chunk, so it waits for the next refresh
    expect(second.told).toHaveBeenCalledTimes(1);
    expect(first.told).toHaveBeenCalledTimes(1);
    expect(h.server.streams).toHaveLength(1);
  });

  it("a run that ends while there is no stream is told once, from the next snapshot", async () => {
    const { told } = await open("during", null);
    await h.run("during", "r1");
    await h.pastTheGap();
    h.server.lastStream().close();
    h.server.record("during", "r2"); // ends while no stream is open
    await h.advance(1_000);
    expect(told).toHaveBeenCalledTimes(1);
    await h.accept();
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(2);
    expect(getObservedRunId("during")).toBe("r2");
  });

  it("leaving after a run leaves no timer and opens nothing", async () => {
    const { leave } = await open("leave-after", null);
    await h.run("leave-after", "r1");
    leave();
    await h.advance(10_000);
    expect(jest.getTimerCount()).toBe(0);
    expect(h.server.streams).toHaveLength(1);
  });
});

describe("a succeeded run found in the snapshot waits for its event (D5)", () => {
  it("event within the wait: told once, not before the event", async () => {
    const { told, terminal } = await openWithPending("d5-within");
    await h.advance(1_500);
    expect(told).not.toHaveBeenCalled();
    expect(getObservedRunId("d5-within")).toBeUndefined(); // not adopted while it waits
    await event("d5-within", "succeeded", "d5-within-new");
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(terminal).toHaveBeenCalledTimes(1);
  });

  it("no event: told once, after the wait", async () => {
    const { told } = await openWithPending("d5-none");
    await h.advance(1_999);
    expect(told).not.toHaveBeenCalled();
    await h.advance(1);
    expect(told).toHaveBeenCalledTimes(1);
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-none")).toBe("d5-none-new");
  });

  it("event after the wait: told again, and only once more", async () => {
    const { told } = await openWithPending("d5-late");
    await h.advance(2_000);
    await h.pastTheGap();
    await event("d5-late", "succeeded", "d5-late-new");
    expect(told).toHaveBeenCalledTimes(2);
    await h.reconnect();
    await event("d5-late", "succeeded", "d5-late-new");
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a newer succeeded run replaces the waiting one and restarts the wait", async () => {
    const { told } = await openWithPending("d5-newer");
    await h.advance(500);
    h.server.lastStream().close();
    h.server.record("d5-newer", "d5-newer-newest");
    await h.advance(1_000);
    await h.accept(); // 1,500 ms after the first run was found
    await h.advance(1_999); // past the first run's deadline
    expect(told).not.toHaveBeenCalled();
    await h.advance(1);
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-newer")).toBe("d5-newer-newest");
  });

  it("a newer failed run announced during the wait stays the baseline", async () => {
    const { told, terminal } = await openWithPending("d5-back");
    await h.run("d5-back", "d5-back-failed", "failed");
    await h.advance(2_000); // the waiting run's timer fires
    await h.pastTheGap();
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-back")).toBe("d5-back-failed");

    await h.reconnect();
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(terminal).toHaveBeenCalledTimes(2); // the failed run, then the waiting one
    expect(getObservedRunId("d5-back")).toBe("d5-back-failed");
  });

  it("a late event after a newer run is told again, and the newer run stays the baseline", async () => {
    const { told, terminal } = await openWithPending("d5-late-back");
    await h.advance(2_000); // the waiting run is told from the snapshot
    await h.pastTheGap();
    await h.run("d5-late-back", "d5-late-back-failed", "failed");
    await h.pastTheGap();

    await event("d5-late-back", "succeeded", "d5-late-back-new");
    expect(told).toHaveBeenCalledTimes(2);
    expect(getObservedRunId("d5-late-back")).toBe("d5-late-back-failed");

    await h.reconnect(); // the record names the newer run
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(2);
    expect(terminal).toHaveBeenCalledTimes(3);
    expect(getObservedRunId("d5-late-back")).toBe("d5-late-back-failed");
  });

  it("a live succeeded event of another run clears the waiting one", async () => {
    const { told } = await openWithPending("d5-other");
    await h.run("d5-other", "d5-other-live");
    await h.pastTheGap();
    await h.reconnect();
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("the same run found again after a reconnect keeps its first deadline", async () => {
    const { told } = await openWithPending("d5-keep");
    h.server.lastStream().close();
    await h.advance(1_000);
    await h.accept(); // the snapshot still names the waiting run
    await h.advance(999); // 1,999 ms after it was first found
    expect(told).not.toHaveBeenCalled();
    await h.advance(1);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("leaving within the wait leaves no timer, and the return tells", async () => {
    const first = await openWithPending("d5-leave");
    await h.advance(1_000);
    first.leave();
    await h.advance(10_000);
    expect(jest.getTimerCount()).toBe(0);
    expect(first.told).not.toHaveBeenCalled();

    const { told } = await h.open("d5-leave");
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a session reset within the wait leaves no timer and tells nothing", async () => {
    const { told, leave } = await openWithPending("d5-reset");
    const stream = h.server.lastStream();
    resetOutputFreshness();
    expect(stream.aborted()).toBe(true);
    leave();
    await h.advance(10_000);
    expect(jest.getTimerCount()).toBe(0);
    expect(told).not.toHaveBeenCalled();
  });
});

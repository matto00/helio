import { resetOutputFreshness } from "../state/outputFreshness";
import {
  getObservedRunId,
  subscribeToPipelineSucceeded,
  subscribeToPipelineTerminal,
} from "./pipelineRunFanout";
import { flushMicrotasks } from "../test/pipelineRunFanoutHelpers";
import { createRunServer, type RunRecord } from "../test/runServerMock";

// HEL-2269 design.md D1-D5 -- what the comparison after the stream opens may and may not tell.

let server: ReturnType<typeof createRunServer>;
let cleanups: Array<() => void> = [];
const realFetch = global.fetch;

beforeEach(() => {
  jest.useFakeTimers();
  server = createRunServer();
  global.fetch = server.fetch as unknown as typeof fetch;
});

afterEach(() => {
  cleanups.forEach((unsubscribe) => unsubscribe());
  cleanups = [];
  global.fetch = realFetch;
  jest.useRealTimers();
});

const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);
const settle = () => advance(0);
const succeeded = (id: string): RunRecord => ({ id, status: "succeeded" });

function watch(pipelineId: string) {
  const told = jest.fn();
  const terminal = jest.fn();
  const offTold = subscribeToPipelineSucceeded(pipelineId, told);
  const offTerminal = subscribeToPipelineTerminal(pipelineId, terminal);
  const leave = () => {
    offTold();
    offTerminal();
  };
  cleanups.push(leave);
  return { told, terminal, leave };
}

async function accept() {
  server.lastStream().accept();
  await settle();
}

/** A terminal event ends the stream; the next one is requested 500 ms later (D6). */
async function reopen() {
  await advance(500);
  await accept();
}

async function event(status: RunRecord["status"], runId: string) {
  server.lastStream().push(status, runId);
  await settle();
}

/** First connect with `record` in place, stream open and compared. */
async function open(pipelineId: string, record: RunRecord | null) {
  server.record = record;
  const watched = watch(pipelineId);
  await settle();
  await accept();
  return watched;
}

/** A run succeeded between the first read and the stream being accepted: it is now waiting for its event. */
async function openWithPending(pipelineId: string) {
  server.record = succeeded(`${pipelineId}-old`);
  const watched = watch(pipelineId);
  await settle();
  server.record = succeeded(`${pipelineId}-new`);
  await accept();
  return watched;
}

describe("what is not told", () => {
  it("a plain page load tells nobody, with two reads", async () => {
    const { told, terminal } = await open("plain", succeeded("r1"));
    await advance(10_000);
    expect(told).not.toHaveBeenCalled();
    expect(terminal).not.toHaveBeenCalled();
    expect(server.latestReads).toBe(2);
  });

  it("an adopted run is told once by its event, not again by a repeat", async () => {
    const { told } = await open("once", succeeded("r1"));
    await event("succeeded", "r1");
    await reopen();
    await event("succeeded", "r1");
    await advance(5_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a running run is not adopted by either read, so its event tells", async () => {
    const { told } = await open("running", { id: "r1", status: "running" });
    expect(getObservedRunId("running")).toBeUndefined();
    await event("succeeded", "r1");
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("two runs end close together: the record naming the earlier one tells nothing more", async () => {
    const { told } = await open("close", null);
    server.record = succeeded("run-b");
    await event("succeeded", "run-b");
    await reopen();
    await event("succeeded", "run-a");
    await reopen(); // the record still names run-b
    await advance(5_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a failed run in the record is told at once to terminal listeners, and its event is dropped", async () => {
    server.record = succeeded("r1");
    const { told, terminal } = watch("failed");
    await settle();
    server.record = { id: "r2", status: "failed" };
    await accept();
    expect(terminal).toHaveBeenCalledTimes(1);
    await event("failed", "r2");
    expect(terminal).toHaveBeenCalledTimes(1);
    expect(told).not.toHaveBeenCalled();
  });

  it("a dry run tells nobody", async () => {
    server.record = succeeded("r1");
    const { told, terminal } = watch("dry");
    await settle();
    server.record = { id: "r2", status: "dry_run" };
    await accept();
    await advance(5_000);
    expect(told).not.toHaveBeenCalled();
    expect(terminal).not.toHaveBeenCalled();
  });
});

describe("reads and aborts", () => {
  it("a refused stream reads once per attempt, and a run found while down is told", async () => {
    server.record = succeeded("r1");
    const { told } = watch("refused");
    await settle();
    server.lastStream().refuse();
    await settle();
    expect(server.latestReads).toBe(1);
    await advance(1_000);
    server.record = succeeded("r2");
    server.lastStream().refuse();
    await settle();
    expect(server.latestReads).toBe(2);
    await advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a reconnect reads once", async () => {
    await open("reconnect-reads", null);
    await event("succeeded", "r1");
    const before = server.latestReads;
    await reopen();
    expect(server.latestReads - before).toBe(1);
  });

  it.each(["first read", "stream opening", "comparison read"])(
    "leaving during the %s tells nothing and retries nothing",
    async (during) => {
      server.record = succeeded("r1");
      server.latestHangs = during === "first read";
      const { told, leave } = watch(`leave ${during}`);
      await settle();
      if (during === "comparison read") {
        server.latestHangs = true;
        await accept();
      }
      leave();
      await advance(60_000);
      expect(told).not.toHaveBeenCalled();
      expect(server.streams).toHaveLength(during === "first read" ? 0 : 1);
      expect(jest.getTimerCount()).toBe(0);
    },
  );

  it("an id known only from a live event is compared with (both first reads failed)", async () => {
    server.latestFails = true;
    const { told } = await open("live-only", null);
    await event("succeeded", "r1");
    server.latestFails = false;
    server.record = succeeded("r2");
    await reopen();
    await advance(2_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a return to a pipeline that never ran reads once and tells nobody", async () => {
    const first = await open("never-ran", null);
    first.leave();
    const before = server.latestReads;
    const { told } = await open("never-ran", null);
    await advance(5_000);
    expect(server.latestReads - before).toBe(1);
    expect(told).not.toHaveBeenCalled();
  });

  it("a first run that finished while away is told once on the return", async () => {
    const first = await open("first-away", null);
    first.leave();
    const { told } = await open("first-away", succeeded("r1"));
    await advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe("the stream is reopened a moment after a terminal event (D6)", () => {
  it("not before 500 ms", async () => {
    await open("d6-wait", null);
    await event("succeeded", "r1");
    await advance(499);
    expect(server.streams).toHaveLength(1);
    await advance(1);
    expect(server.streams).toHaveLength(2);
  });

  it("the event tells the listeners at once: only the reopening waits", async () => {
    const { told } = await open("d6-at-once", null);
    server.lastStream().push("succeeded", "r1");
    await flushMicrotasks(20); // no timer is advanced
    expect(told).toHaveBeenCalledTimes(1);
    expect(server.streams).toHaveLength(1);
  });

  it("two pipelines whose runs end together: each told once, each reopened 500 ms later", async () => {
    const first = await open("d6-two-a", null);
    const second = await open("d6-two-b", null);
    server.streams[0].push("succeeded", "a1");
    server.streams[1].push("succeeded", "b1");
    await settle();
    expect(first.told).toHaveBeenCalledTimes(1);
    expect(second.told).toHaveBeenCalledTimes(1);
    await advance(499);
    expect(server.streams).toHaveLength(2);
    await advance(1);
    expect(server.streams).toHaveLength(4);
  });

  it("a run that ends during the delay is told once, from the read after the reopened stream", async () => {
    const { told } = await open("d6-during", null);
    await event("succeeded", "r1");
    server.record = succeeded("r2"); // ends while no stream is open
    const reads = server.latestReads;
    await advance(10_000);
    expect(server.latestReads).toBe(reads); // nothing reads until the new stream is accepted
    expect(told).toHaveBeenCalledTimes(1);
    await accept();
    expect(server.latestReads).toBe(reads + 1);
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(2);
    expect(getObservedRunId("d6-during")).toBe("r2");
  });

  it("leaving during the delay leaves no timer and opens nothing", async () => {
    const { leave } = await open("d6-leave", null);
    await event("succeeded", "r1");
    leave();
    expect(jest.getTimerCount()).toBe(0);
    await advance(10_000);
    expect(server.streams).toHaveLength(1);
  });
});

describe("a succeeded run found in the record waits for its event (D5)", () => {
  it("event within the wait: told once, not before the event", async () => {
    const { told, terminal } = await openWithPending("d5-within");
    await advance(1_500);
    expect(told).not.toHaveBeenCalled();
    expect(getObservedRunId("d5-within")).toBe("d5-within-old");
    await event("succeeded", "d5-within-new");
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(terminal).toHaveBeenCalledTimes(1);
  });

  it("no event: told once, after the wait", async () => {
    const { told } = await openWithPending("d5-none");
    await advance(1_999);
    expect(told).not.toHaveBeenCalled();
    await advance(1);
    expect(told).toHaveBeenCalledTimes(1);
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-none")).toBe("d5-none-new");
  });

  it("event after the wait: told again, and only once more", async () => {
    const { told } = await openWithPending("d5-late");
    await advance(2_000);
    await event("succeeded", "d5-late-new");
    expect(told).toHaveBeenCalledTimes(2);
    await reopen();
    await event("succeeded", "d5-late-new");
    await advance(5_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("a newer succeeded run replaces the waiting one and restarts the wait", async () => {
    const { told } = await openWithPending("d5-newer");
    await advance(1_000);
    await event("failed", "d5-newer-other"); // ends the stream
    server.record = succeeded("d5-newer-newest");
    await reopen();
    await advance(1_999); // past the first run's deadline
    expect(told).not.toHaveBeenCalled();
    await advance(1);
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-newer")).toBe("d5-newer-newest");
  });

  it("a newer failed run announced during the wait stays the baseline", async () => {
    const { told, terminal } = await openWithPending("d5-back");
    await event("failed", "d5-back-failed");
    await advance(2_000); // the waiting run's timer fires
    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("d5-back")).toBe("d5-back-failed");

    server.record = { id: "d5-back-failed", status: "failed" };
    await accept();
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
    expect(terminal).toHaveBeenCalledTimes(2); // the failed run, then the waiting one
    expect(getObservedRunId("d5-back")).toBe("d5-back-failed");
  });

  it("a late event after a newer run is told again, and the newer run stays the baseline", async () => {
    const { told, terminal } = await openWithPending("d5-late-back");
    await advance(2_000); // the waiting run is told from the record
    server.record = { id: "d5-late-back-failed", status: "failed" };
    await event("failed", "d5-late-back-failed");
    await reopen();

    await event("succeeded", "d5-late-back-new");
    expect(told).toHaveBeenCalledTimes(2);
    expect(getObservedRunId("d5-late-back")).toBe("d5-late-back-failed");

    await reopen(); // the record names the newer run
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(2);
    expect(terminal).toHaveBeenCalledTimes(3);
    expect(getObservedRunId("d5-late-back")).toBe("d5-late-back-failed");
  });

  it("a live succeeded event of another run clears the waiting one", async () => {
    const { told } = await openWithPending("d5-other");
    server.record = succeeded("d5-other-live");
    await event("succeeded", "d5-other-live");
    await reopen();
    await advance(10_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("the same run found again after a reconnect keeps its first deadline", async () => {
    const { told } = await openWithPending("d5-keep");
    await advance(1_000);
    await event("failed", "d5-keep-other");
    await reopen(); // the record still names the waiting run
    await advance(499); // 1,999 ms after it was first found
    expect(told).not.toHaveBeenCalled();
    await advance(1);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("leaving within the wait leaves no timer, and the return tells", async () => {
    const first = await openWithPending("d5-leave");
    await advance(1_000);
    first.leave();
    expect(jest.getTimerCount()).toBe(0);
    await advance(10_000);
    expect(first.told).not.toHaveBeenCalled();

    const { told } = await open("d5-leave", succeeded("d5-leave-new"));
    await advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("a session reset within the wait leaves no timer and tells nothing", async () => {
    const { told } = await openWithPending("d5-reset");
    resetOutputFreshness();
    expect(jest.getTimerCount()).toBe(0);
    await advance(10_000);
    expect(told).not.toHaveBeenCalled();
  });
});

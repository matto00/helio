import { getObservedRunId, subscribeToPipelineSucceeded } from "./pipelineRunFanout";
import { createRunServer } from "../test/runServerMock";

// HEL-2269 design.md D3 -- the comparison with the run record runs beside its stream and lives only as long as it.

let server: ReturnType<typeof createRunServer>;
let unsubscribe: (() => void) | null = null;
const realFetch = global.fetch;

beforeEach(() => {
  jest.useFakeTimers();
  server = createRunServer();
  global.fetch = server.fetch as unknown as typeof fetch;
});

afterEach(() => {
  unsubscribe?.();
  unsubscribe = null;
  global.fetch = realFetch;
  jest.useRealTimers();
});

const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);
const settle = () => advance(0);

/** First read answered with `r1`, stream accepted, and the comparison after it left to the test. */
async function openWithHeldComparison(pipelineId: string) {
  server.record = { id: "r1", status: "succeeded" };
  const told = jest.fn();
  unsubscribe = subscribeToPipelineSucceeded(pipelineId, told);
  await settle();
  server.latestHeld = true;
  server.lastStream().accept();
  await settle();
  server.latestHeld = false;
  expect(server.heldReads).toHaveLength(1);
  return told;
}

/** The held comparison answers now, naming a run the page has never seen. */
async function answerLate() {
  server.heldReads[0].answer({ id: "late", status: "succeeded" });
  await advance(10_000);
}

it("a live event reaches the listeners while the comparison never answers", async () => {
  server.record = { id: "r1", status: "succeeded" };
  const told = jest.fn();
  unsubscribe = subscribeToPipelineSucceeded("beside-hang", told);
  await settle();
  server.latestHangs = true;
  server.lastStream().accept();
  await settle();

  server.lastStream().push("succeeded", "r2");
  await settle();

  expect(told).toHaveBeenCalledTimes(1);
});

// The orders that reading the stream only after the comparison used to rule out. In each, every run is told exactly
// once and the baseline never moves back to an earlier run.
describe("orders the old sequence ruled out", () => {
  it("the live event arrives before the comparison answers", async () => {
    const told = await openWithHeldComparison("order-event-first");
    server.lastStream().push("succeeded", "r2");
    await settle();
    expect(told).toHaveBeenCalledTimes(1);

    server.heldReads[0].answer({ id: "r2", status: "succeeded" });
    await advance(10_000);

    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("order-event-first")).toBe("r2");
  });

  it("the comparison answers after a newer run was announced by the stream", async () => {
    const told = await openWithHeldComparison("order-newer-by-event");
    server.lastStream().push("succeeded", "r3");
    await settle();

    // The answer was produced before r3 existed: it names r2.
    server.heldReads[0].answer({ id: "r2", status: "succeeded" });
    await advance(10_000);

    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("order-newer-by-event")).toBe("r3");
  });

  it("the comparison answers after the waiting run was announced by its timer", async () => {
    server.record = { id: "r1", status: "succeeded" };
    const told = jest.fn();
    unsubscribe = subscribeToPipelineSucceeded("order-newer-by-timer", told);
    await settle();
    server.record = { id: "r2", status: "succeeded" };
    server.lastStream().accept(); // r2 is now waiting for its event
    await settle();
    server.lastStream().close();
    await settle();
    await advance(1_000);
    server.latestHeld = true;
    server.lastStream().accept();
    await settle();
    await advance(1_000); // r2 is announced while this comparison is out
    expect(told).toHaveBeenCalledTimes(1);

    server.heldReads[0].answer({ id: "r2", status: "succeeded" });
    await advance(10_000);

    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("order-newer-by-timer")).toBe("r2");
  });

  it("the stream ends while the comparison is still out", async () => {
    const told = await openWithHeldComparison("order-stream-ends");
    server.record = { id: "r2", status: "succeeded" };
    server.lastStream().close();
    await settle();
    await advance(1_000);
    server.lastStream().accept(); // the reconnect's own comparison finds r2
    await advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);

    // The first stream's answer arrives last, naming the run from before r2.
    server.heldReads[0].answer({ id: "r1-again", status: "succeeded" });
    await advance(10_000);

    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("order-stream-ends")).toBe("r2");
  });
});

describe("a comparison that answers after its stream ended changes nothing", () => {
  it("after a terminal event", async () => {
    const told = await openWithHeldComparison("beside-terminal");
    server.lastStream().push("succeeded", "r2");
    await settle();
    expect(server.heldReads[0].signal?.aborted).toBe(true);

    await answerLate();

    expect(told).toHaveBeenCalledTimes(1);
    expect(getObservedRunId("beside-terminal")).toBe("r2");
  });

  it.each(["drop", "close"] as const)("after a %s and a reconnect", async (end) => {
    const told = await openWithHeldComparison(`beside-${end}`);
    server.lastStream()[end]();
    await settle();
    expect(server.heldReads[0].signal?.aborted).toBe(true);
    await advance(1_000);
    server.lastStream().accept();
    await settle();
    expect(server.streams).toHaveLength(2);

    await answerLate();

    expect(told).not.toHaveBeenCalled();
    expect(getObservedRunId(`beside-${end}`)).toBe("r1");
  });

  it("after the last listener left", async () => {
    const told = await openWithHeldComparison("beside-left");
    unsubscribe?.();
    expect(server.heldReads[0].signal?.aborted).toBe(true);

    await answerLate();

    expect(told).not.toHaveBeenCalled();
    expect(getObservedRunId("beside-left")).toBe("r1");
    expect(jest.getTimerCount()).toBe(0);
  });
});

import { subscribeToPipelineSucceeded } from "./pipelineRunFanout";
import { createRunServer } from "../test/runServerMock";

// HEL-2269 -- events are not replayed, so a run that ends while the stream is opening is only in the run record. The mock
// controls the order: what `runs/latest` answers, when the stream is accepted, and when (or whether) an event is sent.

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

const settle = () => jest.advanceTimersByTimeAsync(0);
/** Past the wait for a run's own event. */
const pastTheWait = () => jest.advanceTimersByTimeAsync(2_500);

function watch(pipelineId: string): jest.Mock {
  const listener = jest.fn();
  unsubscribe = subscribeToPipelineSucceeded(pipelineId, listener);
  return listener;
}

describe("a run that ends while the stream is opening (G1)", () => {
  it("first connect: the listener is told once", async () => {
    server.record = { id: "run-1", status: "succeeded" };
    const listener = watch("gap-first");
    await settle();

    server.record = { id: "run-2", status: "succeeded" };
    server.lastStream().accept();
    await pastTheWait();

    expect(listener).toHaveBeenCalledTimes(1);
  });

  it("reconnect: the listener is told once about the new run", async () => {
    const listener = watch("gap-reconnect");
    await settle();
    server.lastStream().accept();
    await settle();
    server.record = { id: "run-1", status: "succeeded" };
    server.lastStream().push("succeeded", "run-1");
    await settle();
    expect(listener).toHaveBeenCalledTimes(1);
    await jest.advanceTimersByTimeAsync(500); // the stream is reopened (D6)
    expect(server.streams).toHaveLength(2);

    server.record = { id: "run-2", status: "succeeded" };
    server.lastStream().accept();
    await pastTheWait();

    expect(listener).toHaveBeenCalledTimes(2);
  });

  it.each([
    ["no run at all (404)", null],
    ["a run still in progress", { id: "run-1", status: "running" as const }],
  ])("first ever run, the read before the stream found %s: told once", async (_name, before) => {
    server.record = before;
    const listener = watch(`gap-ever-${before === null ? "none" : "running"}`);
    await settle();

    server.record = { id: "run-1", status: "succeeded" };
    server.lastStream().accept();
    await pastTheWait();

    expect(listener).toHaveBeenCalledTimes(1);
  });
});

describe("a run that was only adopted on the first connect", () => {
  it("is announced when its own event arrives later", async () => {
    server.record = { id: "run-1", status: "succeeded" };
    const listener = watch("gap-adopted");
    await settle();
    server.lastStream().accept();
    await settle();
    expect(listener).not.toHaveBeenCalled();

    server.lastStream().push("succeeded", "run-1");
    await settle();

    expect(listener).toHaveBeenCalledTimes(1);
  });
});

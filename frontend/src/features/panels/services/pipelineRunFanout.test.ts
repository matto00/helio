import { computeRetryDelayMs, subscribeToPipelineSucceeded } from "./pipelineRunFanout";
import { flushMicrotasks } from "../test/pipelineRunFanoutHelpers";
import type { MockConnection, LatestRunFixture } from "../test/pipelineRunFanoutHelpers";

/** Mirrors `usePipelineRunEvents.test.ts`'s SSE mock, generalized to record every `/run-events`
 *  `fetch` call as its own connection (this manager may open several over a test — one per
 *  pipeline, plus reconnects/retries) rather than assuming exactly one.
 *
 *  HEL-1174: also routes `/runs/latest` calls (the reconcile-on-connect fetch every `connect()`
 *  now issues BEFORE its `/run-events` call) to a SEPARATE, configurable responder driven by
 *  `latestRuns` — defaulting to "no runs yet" (404) so every pre-existing test's SSE-only
 *  assertions keep working unchanged aside from the doubled total call count (one reconcile call
 *  plus one SSE call per `connect()` attempt now, not one). */
function createFetchMock(
  options: { ok?: boolean; contentType?: string; latestRuns?: Array<LatestRunFixture | null> } = {},
): {
  fetchMock: jest.Mock;
  connections: MockConnection[];
} {
  const { ok = true, contentType = "text/event-stream; charset=UTF-8", latestRuns = [] } = options;
  const connections: MockConnection[] = [];
  const encoder = new TextEncoder();
  let latestRunCallIndex = 0;

  const fetchMock = jest.fn((url: unknown) => {
    if (typeof url === "string" && url.includes("/runs/latest")) {
      const fixture = latestRuns[latestRunCallIndex] ?? undefined;
      latestRunCallIndex += 1;
      if (!fixture) {
        return Promise.resolve({
          ok: false,
          status: 404,
          json: () => Promise.resolve({}),
        } as unknown as Response);
      }
      return Promise.resolve({
        ok: true,
        status: 200,
        json: () =>
          Promise.resolve({ id: fixture.id, status: fixture.status, rowCount: fixture.rowCount }),
      } as unknown as Response);
    }

    let enqueue: (chunk: Uint8Array) => void = () => undefined;
    let closeStream: () => void = () => undefined;
    const stream = new ReadableStream<Uint8Array>({
      start(ctrl) {
        enqueue = (chunk) => ctrl.enqueue(chunk);
        closeStream = () => ctrl.close();
      },
    });

    // Plain object instead of `new Response(...)` — jsdom doesn't expose the global
    // Response constructor in the test environment (same workaround as the sibling hook test).
    const response = {
      ok,
      status: ok ? 200 : 401,
      headers: {
        get: (name: string) => (name.toLowerCase() === "content-type" ? contentType : null),
      },
      body: stream,
    } as unknown as Response;

    connections.push({
      push(eventName: string, data: string) {
        enqueue(encoder.encode(`event: ${eventName}\ndata: ${data}\n\n`));
      },
      close() {
        try {
          closeStream();
        } catch {
          /* already closed by the manager on a terminal event */
        }
      },
    });

    return Promise.resolve(response);
  });

  return { fetchMock, connections };
}

let originalFetch: typeof global.fetch;

beforeEach(() => {
  originalFetch = global.fetch;
});

afterEach(() => {
  global.fetch = originalFetch;
  jest.useRealTimers();
});

describe("computeRetryDelayMs", () => {
  it("doubles from 1s and caps at 30s", () => {
    expect(computeRetryDelayMs(0)).toBe(1000);
    expect(computeRetryDelayMs(1)).toBe(2000);
    expect(computeRetryDelayMs(2)).toBe(4000);
    expect(computeRetryDelayMs(3)).toBe(8000);
    expect(computeRetryDelayMs(4)).toBe(16000);
    expect(computeRetryDelayMs(5)).toBe(30000);
    expect(computeRetryDelayMs(10)).toBe(30000);
  });
});

describe("subscribeToPipelineSucceeded — one connection per pipelineId (task 1.1)", () => {
  it("opens exactly one fetch for two concurrent subscribers to the same pipelineId", async () => {
    const { fetchMock } = createFetchMock();
    global.fetch = fetchMock;

    const listener1 = jest.fn();
    const listener2 = jest.fn();
    const unsubscribe1 = subscribeToPipelineSucceeded("pipe-1-1", listener1);
    const unsubscribe2 = subscribeToPipelineSucceeded("pipe-1-1", listener2);

    await flushMicrotasks();

    // HEL-2269: a first connect reads runs/latest, opens run-events, then reads runs/latest again.
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock).toHaveBeenCalledWith(
      "/api/pipelines/pipe-1-1/run-events",
      expect.objectContaining({ credentials: "include" }),
    );
    expect(fetchMock).toHaveBeenCalledWith(
      "/api/pipelines/pipe-1-1/runs/latest",
      expect.objectContaining({ credentials: "include" }),
    );

    unsubscribe1();
    unsubscribe2();
  });
});

describe("subscribeToPipelineSucceeded — closes on last unsubscribe (task 1.2)", () => {
  it("aborts the connection and stops fetching once the last listener unsubscribes", async () => {
    const { fetchMock } = createFetchMock();
    global.fetch = fetchMock;

    const listener1 = jest.fn();
    const listener2 = jest.fn();
    const unsubscribe1 = subscribeToPipelineSucceeded("pipe-1-2", listener1);
    const unsubscribe2 = subscribeToPipelineSucceeded("pipe-1-2", listener2);

    await flushMicrotasks();

    // HEL-1174: calls[0] is the reconcile call — it shares the SAME AbortController/signal as
    // the SSE call that follows it, so asserting against it still proves the whole connect()
    // attempt (both fetches) is aborted together.
    const signal = (fetchMock.mock.calls[0] as [string, { signal: AbortSignal }])[1].signal;
    expect(signal.aborted).toBe(false);

    unsubscribe1();
    // One listener remains — connection must stay open.
    expect(signal.aborted).toBe(false);

    unsubscribe2();
    expect(signal.aborted).toBe(true);

    await Promise.resolve();
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });
});

describe("subscribeToPipelineSucceeded — reconnect after terminal status (task 1.3)", () => {
  it("reconnects after a succeeded event while a listener remains subscribed", async () => {
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-1-3", listener);

    await flushMicrotasks();
    expect(fetchMock).toHaveBeenCalledTimes(3);

    connections[0].push("run-status", JSON.stringify({ status: "succeeded", rowCount: 1 }));

    await flushMicrotasks();

    // A second connect() attempt (SSE + reconcile) fires on reconnect, 500 ms later (HEL-2269 D6).
    expect(fetchMock).toHaveBeenCalledTimes(3);
    await jest.advanceTimersByTimeAsync(500);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    expect(listener).toHaveBeenCalledTimes(1);

    unsubscribe();
  });

  it("stops reconnecting once all listeners have unsubscribed", async () => {
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-1-3b", listener);

    await flushMicrotasks();
    expect(fetchMock).toHaveBeenCalledTimes(3);

    unsubscribe();
    connections[0].push("run-status", JSON.stringify({ status: "succeeded", rowCount: 1 }));

    await flushMicrotasks();

    // No reconnect — the last listener unsubscribed before the terminal event arrived.
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(listener).not.toHaveBeenCalled();
  });
});

describe("subscribeToPipelineSucceeded — bounded backoff retry (task 1.4, design.md D6)", () => {
  it("retries once after the computed delay on a non-2xx connect failure, then resets on success", async () => {
    jest.useFakeTimers();

    const failing = createFetchMock({ ok: false, contentType: "application/json" });
    global.fetch = failing.fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-1-4", listener);

    await jest.advanceTimersByTimeAsync(0);
    // One reconcile call (no-op 404) plus one failing SSE call.
    expect(failing.fetchMock).toHaveBeenCalledTimes(2);

    // computeRetryDelayMs(0) === 1000ms — no retry before that.
    await jest.advanceTimersByTimeAsync(999);
    expect(failing.fetchMock).toHaveBeenCalledTimes(2);

    await jest.advanceTimersByTimeAsync(1);
    expect(failing.fetchMock).toHaveBeenCalledTimes(4);

    unsubscribe();
  });

  it("resets the attempt counter to 0 once a connection succeeds", async () => {
    jest.useFakeTimers();

    let sseCallCount = 0;
    const succeeding = createFetchMock();
    global.fetch = jest.fn((...args: Parameters<typeof fetch>) => {
      const [url] = args;
      if (typeof url === "string" && url.includes("/runs/latest")) {
        return Promise.resolve({
          ok: false,
          status: 404,
          json: () => Promise.resolve({}),
        } as unknown as Response);
      }
      sseCallCount += 1;
      if (sseCallCount === 1) {
        // First SSE attempt: non-2xx connect failure.
        return Promise.resolve({
          ok: false,
          status: 500,
          headers: { get: () => "application/json" },
          body: null,
        } as unknown as Response);
      }
      return succeeding.fetchMock(...args) as ReturnType<typeof fetch>;
    });

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-1-4b", listener);

    await jest.advanceTimersByTimeAsync(0);
    expect(sseCallCount).toBe(1);

    // computeRetryDelayMs(0) === 1000ms for the first retry.
    await jest.advanceTimersByTimeAsync(1000);
    expect(sseCallCount).toBe(2);
    expect(succeeding.connections).toHaveLength(1);

    // Simulate a second, later connection failure on the now-open connection ending
    // without a terminal event — if the attempt counter had NOT reset to 0 after the
    // success above, this retry would be scheduled at computeRetryDelayMs(1) = 2000ms
    // rather than computeRetryDelayMs(0) = 1000ms.
    succeeding.connections[0].close();
    await jest.advanceTimersByTimeAsync(999);
    expect(sseCallCount).toBe(2);
    await jest.advanceTimersByTimeAsync(1);
    expect(sseCallCount).toBe(3);

    unsubscribe();
  });
});

describe("subscribeToPipelineSucceeded — fan-out to multiple listeners (task 3.1, C5)", () => {
  it("delivers succeeded to two panels bound to the SAME pipeline from one connection", async () => {
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;

    const panelAListener = jest.fn();
    const panelBListener = jest.fn();
    const unsubscribeA = subscribeToPipelineSucceeded("pipe-3-1", panelAListener);
    const unsubscribeB = subscribeToPipelineSucceeded("pipe-3-1", panelBListener);

    await flushMicrotasks();

    // At no point were two concurrent SSE connections open for this pipeline (two reads, one stream).
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(connections).toHaveLength(1);

    connections[0].push("run-status", JSON.stringify({ status: "succeeded", rowCount: 3 }));

    await flushMicrotasks();

    expect(panelAListener).toHaveBeenCalledTimes(1);
    expect(panelBListener).toHaveBeenCalledTimes(1);

    unsubscribeA();
    unsubscribeB();
  });
});

import { subscribeToPipelineSucceeded } from "./pipelineRunFanout";

// GUARD (HEL-1643): already-correct behaviour, locked so the dev-proxy abort fix and the editor hook's reconnect
// stay paired with a fanout that retries. A run-events stream that ENDS CLEANLY without a terminal status is a
// connection failure (design D6), not a normal reconnect: the fanout retries with bounded backoff. Failable by
// mutating the `else scheduleRetry(...)` branch of `connect()` (recorded in the change's evidence).

function installFetch() {
  const closers: Array<() => void> = [];
  const sseCalls: string[] = [];
  const fetchMock = jest.fn((url: unknown) => {
    if (typeof url === "string" && url.includes("/runs/latest")) {
      return Promise.resolve({
        ok: false,
        status: 404,
        json: () => Promise.resolve({}),
      } as Response);
    }
    sseCalls.push(String(url));
    let close: () => void = () => undefined;
    const body = new ReadableStream<Uint8Array>({
      start(ctrl) {
        close = () => ctrl.close();
      },
    });
    closers.push(() => close());
    return Promise.resolve({
      ok: true,
      status: 200,
      headers: { get: () => "text/event-stream" },
      body,
    } as unknown as Response);
  });
  global.fetch = fetchMock as unknown as typeof fetch;
  return { closers, sseCalls };
}

describe("fanout: a clean non-terminal end is retried (GUARD, HEL-1643)", () => {
  const realFetch = global.fetch;
  afterEach(() => {
    global.fetch = realFetch;
    jest.useRealTimers();
  });

  it("reopens the stream after the 1 s backoff when it ends with no terminal event", async () => {
    jest.useFakeTimers();
    const { closers, sseCalls } = installFetch();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-clean-end", jest.fn());
    await jest.advanceTimersByTimeAsync(0);
    expect(sseCalls).toHaveLength(1);

    closers[0]();
    await jest.advanceTimersByTimeAsync(999);
    expect(sseCalls).toHaveLength(1);
    await jest.advanceTimersByTimeAsync(1);
    expect(sseCalls).toHaveLength(2);

    unsubscribe();
  });
});

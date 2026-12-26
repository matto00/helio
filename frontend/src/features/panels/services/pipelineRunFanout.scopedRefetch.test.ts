import { subscribeToPipelineSucceeded, subscribeToPipelineTerminal } from "./pipelineRunFanout";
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

describe("subscribeToPipelineSucceeded — scoped refetch only (task 3.2, C6)", () => {
  it("does not call a listener for a different pipelineId when an unrelated pipeline succeeds", async () => {
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;

    const listenerA = jest.fn();
    const listenerB = jest.fn();
    const unsubscribeA = subscribeToPipelineSucceeded("pipe-3-2-a", listenerA);
    const unsubscribeB = subscribeToPipelineSucceeded("pipe-3-2-b", listenerB);

    await flushMicrotasks();
    // HEL-2269: per pipeline, a first connect is two runs/latest reads and one stream.
    expect(fetchMock).toHaveBeenCalledTimes(6);

    // Only pipeline A succeeds.
    connections[0].push("run-status", JSON.stringify({ status: "succeeded", rowCount: 1 }));

    await flushMicrotasks();

    expect(listenerA).toHaveBeenCalledTimes(1);
    expect(listenerB).not.toHaveBeenCalled();

    unsubscribeA();
    unsubscribeB();
  });

  it("does not call a listener when its watched pipeline fails rather than succeeds", async () => {
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-3-2-c", listener);

    await flushMicrotasks();

    connections[0].push("run-status", JSON.stringify({ status: "failed", errorLog: "boom" }));

    await flushMicrotasks();

    expect(listener).not.toHaveBeenCalled();
    // A failed run is still terminal — the manager reconnects to catch the next run (D3).
    // Two connect() attempts: the first is read + SSE + read, the reconnect SSE + read (HEL-2269),
    // 500 ms after the event (D6).
    await jest.advanceTimersByTimeAsync(500);
    expect(fetchMock).toHaveBeenCalledTimes(5);

    unsubscribe();
  });
});

// HEL-1174 (design.md Decisions 2-3, tasks.md 3.1/4.1): the reconcile-on-connect fallback this
// ticket adds. "reconnect gap regression" below is the deterministic unit-level proof required by
// AC bullet 3 — RED before this file's `reconcile()`/`lastObservedRunId` wiring existed (a run
// completing entirely inside the reconnect gap was unobservable — see probe 1 in
// `SseReconnectGapProbeSpec.scala` for the backend-level equivalent), GREEN after.
describe("subscribeToPipelineSucceeded — reconcile-on-connect (HEL-1174, design.md Decisions 2-3)", () => {
  // Probe-confirmed against the real e2e (see files-modified.md): the very FIRST connect a
  // subscriber ever makes must establish reconcile's baseline WITHOUT firing, even when the
  // pipeline's latest run is already succeeded — the panel's own initial data fetch already
  // reflects it, and firing here too broke hel1094-sse-fan-out-panel-refresh.spec.ts's "status
  // region is empty before any fan-out-triggered refresh" assertion when measured live.
  it("does not fire on the very first connect, even when the pipeline's latest run is already succeeded", async () => {
    const { fetchMock, connections } = createFetchMock({
      // HEL-2269: one answer for the read before the stream, one for the read after it.
      latestRuns: [
        { id: "run-already-done", status: "succeeded", rowCount: 5 },
        { id: "run-already-done", status: "succeeded", rowCount: 5 },
      ],
    });
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-1", listener);

    await flushMicrotasks();

    expect(listener).not.toHaveBeenCalled();
    expect(connections).toHaveLength(1);

    unsubscribe();
  });

  // HEL-1174 (skeptic-final-1.md, Change Request 1) — RED before this fix: a panel/dashboard
  // mount racing an in-flight run (queued/running, not yet terminal) previously adopted that
  // run's id as "already observed" from the reconcile call alone, so the SAME run's terminal
  // `succeeded` event arriving moments later on the live SSE path was silently deduped away and
  // the listener never fired. This is reachable on every ordinary page load that happens to
  // coincide with an in-flight run (auto-run tick, form-submit debounce, or manual run) — a wider
  // window than the reconnect race this ticket originally targeted, and the exact class of bug
  // ("a form/counter works once and then, intermittently, downstream charts silently stop
  // refreshing") this ticket exists to close.
  it("fires when a run that was in-flight (queued) at mount time later succeeds via the live SSE path, with the SAME run id", async () => {
    const { fetchMock, connections } = createFetchMock({
      latestRuns: [
        { id: "run-inflight", status: "queued" },
        { id: "run-inflight", status: "queued" },
      ],
    });
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-6", listener);

    await flushMicrotasks();
    // The in-flight run's "queued" status must not be adopted as an observed baseline.
    expect(listener).not.toHaveBeenCalled();

    // The SAME run later reaches its terminal outcome, delivered on the live SSE path this
    // connect() already opened.
    connections[0].push(
      "run-status",
      JSON.stringify({ status: "succeeded", rowCount: 1, runId: "run-inflight" }),
    );

    await flushMicrotasks();

    expect(listener).toHaveBeenCalledTimes(1);

    unsubscribe();
  });

  it("HEL-1174 regression: a run completing entirely during the reconnect gap is still observed via reconcile-on-connect", async () => {
    // First connect(): no runs yet (404) -- the live SSE stream delivers the FIRST run's
    // succeeded event instead, mirroring the e2e's first form submit.
    // Second connect() (the D3 post-terminal reconnect): runs/latest now reports a SECOND run,
    // "run-2", already succeeded -- simulating it completing entirely inside the gap between the
    // first stream's terminal-triggered close and this second connect()'s SSE subscribe
    // registering, exactly the structural gap probe 1 in SseReconnectGapProbeSpec.scala
    // demonstrates at the registry level. The second SSE connection's mock never pushes anything
    // for run-2 -- if this test passes, it is PURELY because of the reconcile call, not because
    // the live channel happened to catch it.
    // HEL-2269: the first connect reads twice; run-2 is what the reconnect's read finds. It waits 2 s for its event.
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock({
      latestRuns: [null, null, { id: "run-2", status: "succeeded", rowCount: 2 }],
    });
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-2", listener);

    await flushMicrotasks();
    expect(connections).toHaveLength(1);

    connections[0].push(
      "run-status",
      JSON.stringify({ status: "succeeded", rowCount: 1, runId: "run-1" }),
    );

    await flushMicrotasks();
    await jest.advanceTimersByTimeAsync(500); // the reconnect (D6)

    expect(connections).toHaveLength(2);
    expect(listener).toHaveBeenCalledTimes(1);
    await jest.advanceTimersByTimeAsync(2_000);
    // Once for run-1 (live SSE), once for run-2 (reconcile-on-connect alone).
    expect(listener).toHaveBeenCalledTimes(2);

    unsubscribe();
  });

  it("a run id already observed via a live SSE event is not re-fired when the following reconcile call redundantly reports the same id", async () => {
    // First connect(): no runs yet -- the live SSE stream delivers run-1's succeeded event,
    // firing once and establishing the baseline (lastObservedRunId = "run-1").
    // Second connect() (the D3 post-terminal reconnect): reconcile reports run-1 AGAIN (e.g. it
    // was still the latest row at the moment this reconcile call raced the reconnect) — a
    // genuine dedup case now that a baseline already exists, unlike the very-first-connect case
    // above.
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock({
      latestRuns: [null, null, { id: "run-1", status: "succeeded", rowCount: 1 }],
    });
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-3", listener);

    await flushMicrotasks();
    connections[0].push(
      "run-status",
      JSON.stringify({ status: "succeeded", rowCount: 1, runId: "run-1" }),
    );
    await flushMicrotasks();
    await jest.advanceTimersByTimeAsync(2_500); // the reconnect (D6), then past D5's wait

    expect(connections).toHaveLength(2);
    expect(listener).toHaveBeenCalledTimes(1);

    unsubscribe();
  });

  it("does not fire when a RECONNECT's reconcile call reports a NEW but non-succeeded (failed) run", async () => {
    // Establishes a real baseline first (live SSE succeeded for run-1), then the reconnect's
    // reconcile call reports a DIFFERENT id whose status is "failed" -- isolates "non-succeeded
    // status never fires" from the separate "first-connect never fires" rule above.
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock({
      latestRuns: [null, null, { id: "run-2-failed", status: "failed" }],
    });
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-4", listener);

    await flushMicrotasks();
    connections[0].push(
      "run-status",
      JSON.stringify({ status: "succeeded", rowCount: 1, runId: "run-1" }),
    );
    await flushMicrotasks();
    await jest.advanceTimersByTimeAsync(500); // the reconnect (D6)

    expect(connections).toHaveLength(2);
    // Exactly once — from the live run-1 event only, not from run-2-failed's reconcile.
    expect(listener).toHaveBeenCalledTimes(1);

    unsubscribe();
  });

  it("does not fire when reconcile reports 404 (pipeline has never run)", async () => {
    const { fetchMock } = createFetchMock();
    global.fetch = fetchMock;

    const listener = jest.fn();
    const unsubscribe = subscribeToPipelineSucceeded("pipe-4-5", listener);

    await flushMicrotasks();

    expect(listener).not.toHaveBeenCalled();

    unsubscribe();
  });
});

describe("subscribeToPipelineTerminal (HEL-1207)", () => {
  it("fires on a failed run (which the succeeded-only listener ignores) and on succeeded, once per run", async () => {
    jest.useFakeTimers();
    const { fetchMock, connections } = createFetchMock();
    global.fetch = fetchMock;
    const onTerminal = jest.fn();
    const onSucceeded = jest.fn();
    const unsubTerminal = subscribeToPipelineTerminal("pipe-term-1", onTerminal);
    const unsubSucceeded = subscribeToPipelineSucceeded("pipe-term-1", onSucceeded);
    await flushMicrotasks();

    connections[0].push("run-status", JSON.stringify({ status: "failed", runId: "r1" }));
    await flushMicrotasks(20);
    expect(onTerminal).toHaveBeenCalledTimes(1);
    expect(onSucceeded).not.toHaveBeenCalled();

    await jest.advanceTimersByTimeAsync(500); // the reconnect (D6)
    connections[1].push("run-status", JSON.stringify({ status: "succeeded", runId: "r2" }));
    await flushMicrotasks(20);
    expect(onTerminal).toHaveBeenCalledTimes(2);
    expect(onSucceeded).toHaveBeenCalledTimes(1);

    unsubTerminal();
    unsubSucceeded();
  });

  it("keeps the shared connection open for a terminal-only subscriber and closes on its unsubscribe", async () => {
    const { fetchMock } = createFetchMock();
    global.fetch = fetchMock;
    const unsub = subscribeToPipelineTerminal("pipe-term-2", jest.fn());
    await flushMicrotasks();
    expect(fetchMock).toHaveBeenCalledTimes(3);
    unsub();
    await flushMicrotasks();
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });
});

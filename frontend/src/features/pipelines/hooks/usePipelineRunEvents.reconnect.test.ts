import { act, renderHook } from "@testing-library/react";

import { usePipelineRunEvents } from "./usePipelineRunEvents";
import type { RunStatusEventData } from "./usePipelineRunEvents";
import { fetchRunRecord } from "../services/pipelineRunRecordService";

// HEL-1643 (design D4/D6/D7): the editor's run-status hook reconnects after a non-terminal drop, subscribes
// BEFORE it reconciles the watched run's record, reports `stale` while the stream is down, and fires onTerminal
// at most once per run. The fake below models the SERVER: a terminal published at a point is delivered only to
// streams already subscribed (a fetch call subscribes), and the run record reads the status at its call time.

jest.mock("../services/pipelineRunRecordService", () => ({ fetchRunRecord: jest.fn() }));
const fetchRunRecordMock = fetchRunRecord as jest.MockedFunction<typeof fetchRunRecord>;

const RUN = "run-1";

interface FakeStream {
  push: (data: RunStatusEventData) => void;
  end: () => void;
  fail: () => void;
  cancelled: () => boolean;
}

function makeServer() {
  const streams: FakeStream[] = [];
  let recordStatus = "running";
  let nextResponse: { status: number; contentType: string } | null = null;
  const encoder = new TextEncoder();

  const fetchMock = jest.fn((_url: string, init?: RequestInit) => {
    const forced = nextResponse;
    nextResponse = null;
    if (forced) {
      return Promise.resolve({
        ok: forced.status >= 200 && forced.status < 300,
        status: forced.status,
        headers: { get: () => forced.contentType },
        body: new ReadableStream<Uint8Array>(),
      } as unknown as Response);
    }
    let ctrl!: ReadableStreamDefaultController<Uint8Array>;
    let cancelled = false;
    let closed = false;
    const body = new ReadableStream<Uint8Array>({
      start(c) {
        ctrl = c;
      },
      cancel() {
        cancelled = true;
      },
    });
    init?.signal?.addEventListener("abort", () => {
      cancelled = true;
      if (closed) return;
      closed = true;
      ctrl.error(Object.assign(new Error("aborted"), { name: "AbortError" }));
    });
    streams.push({
      push: (d) => {
        if (closed) return;
        ctrl.enqueue(encoder.encode(`event: run-status\ndata: ${JSON.stringify(d)}\n\n`));
      },
      end: () => {
        if (closed) return;
        closed = true;
        ctrl.close();
      },
      fail: () => {
        if (closed) return;
        closed = true;
        ctrl.error(new TypeError("network error"));
      },
      cancelled: () => cancelled,
    });
    return Promise.resolve({
      ok: true,
      status: 200,
      headers: { get: () => "text/event-stream; charset=UTF-8" },
      body,
    } as unknown as Response);
  });

  return {
    streams,
    fetchMock,
    setRecordStatus: (s: string) => {
      recordStatus = s;
    },
    recordStatus: () => recordStatus,
    refuseNext: (status: number, contentType = "application/json") => {
      nextResponse = { status, contentType };
    },
    /** The run finishes: the record changes and every ALREADY-subscribed stream receives the terminal. */
    publishTerminal: (status: RunStatusEventData["status"]) => {
      recordStatus = status;
      for (const s of streams) s.push({ status, rowCount: 3, runId: RUN });
    },
  };
}

type Server = ReturnType<typeof makeServer>;
let server: Server;
const onTerminal = jest.fn();

async function flush(ms = 0) {
  await act(async () => {
    await jest.advanceTimersByTimeAsync(ms);
  });
}

function mount(active = true) {
  return renderHook(
    ({ on }) => usePipelineRunEvents({ pipelineId: "p1", active: on, onTerminal }),
    { initialProps: { on: active } },
  );
}

beforeEach(() => {
  jest.useFakeTimers();
  server = makeServer();
  global.fetch = server.fetchMock as unknown as typeof fetch;
  onTerminal.mockReset();
  fetchRunRecordMock.mockReset();
  fetchRunRecordMock.mockImplementation(
    async () =>
      ({
        id: RUN,
        pipelineId: "p1",
        status: server.recordStatus(),
        rowCount: 3,
        errorLog: null,
      }) as never,
  );
});

afterEach(() => {
  jest.useRealTimers();
});

async function runningThenDrop(how: "end" | "fail" = "end") {
  const view = mount();
  await flush();
  act(() => server.streams[0].push({ status: "running", runId: RUN }));
  await flush();
  expect(view.result.current.status).toBe("running");
  if (how === "end") server.streams[0].end();
  else server.streams[0].fail();
  await flush();
  return view;
}

describe("usePipelineRunEvents reconnect (HEL-1643)", () => {
  it.each(["end", "fail"] as const)(
    "a stream that %ss mid-run sets stale, keeps the status, and reconnects after the 1 s backoff",
    async (how) => {
      const { result } = await runningThenDrop(how);

      expect(result.current.stale).toBe(true);
      expect(result.current.status).toBe("running");
      expect(result.current.connectionError).not.toBeNull();
      expect(server.fetchMock).toHaveBeenCalledTimes(1);

      await flush(999);
      expect(server.fetchMock).toHaveBeenCalledTimes(1);
      await flush(1);
      expect(server.fetchMock).toHaveBeenCalledTimes(2);
    },
  );

  it("a valid event stream after a drop clears stale and the connection error", async () => {
    const { result } = await runningThenDrop();
    await flush(1000);

    expect(result.current.stale).toBe(false);
    expect(result.current.connectionError).toBeNull();
    expect(result.current.status).toBe("running");
  });

  it("backs off 1 s then 2 s while the stream keeps failing, via the fanout's computeRetryDelayMs", async () => {
    const { result } = await runningThenDrop();
    server.refuseNext(502, "text/plain");
    await flush(1000);
    expect(server.fetchMock).toHaveBeenCalledTimes(2);
    expect(result.current.stale).toBe(true);

    await flush(1999);
    expect(server.fetchMock).toHaveBeenCalledTimes(2);
    await flush(1);
    expect(server.fetchMock).toHaveBeenCalledTimes(3);
  });

  it("resets the backoff once a stream is validated: fail (1 s), fail (2 s), connect, drop, then retry after 1 s", async () => {
    const { result } = await runningThenDrop();
    server.refuseNext(502, "text/plain");
    await flush(1000);
    server.refuseNext(502, "text/plain");
    await flush(2000);
    expect(server.fetchMock).toHaveBeenCalledTimes(3);
    // The next attempt (4 s) is a valid stream; it then drops.
    await flush(4000);
    expect(server.fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.stale).toBe(false);
    server.streams[server.streams.length - 1].end();
    await flush();

    await flush(999);
    expect(server.fetchMock).toHaveBeenCalledTimes(4);
    await flush(1);
    expect(server.fetchMock).toHaveBeenCalledTimes(5);
  });

  it("a reconnect whose run record is terminal applies it, fires onTerminal once and does not reopen the stream", async () => {
    const { result } = await runningThenDrop();
    server.setRecordStatus("succeeded");
    await flush(1000);

    expect(fetchRunRecordMock).toHaveBeenCalledWith("p1", RUN);
    expect(result.current.status).toBe("succeeded");
    expect(result.current.rowCount).toBe(3);
    expect(onTerminal).toHaveBeenCalledTimes(1);
    expect(onTerminal.mock.calls[0][0].status).toBe("succeeded");
    expect(server.streams[1].cancelled()).toBe(true);
    await flush(60_000);
    expect(server.fetchMock).toHaveBeenCalledTimes(2);
  });

  it("subscribes before it reconciles: a terminal published right after the record read is not lost", async () => {
    const { result } = await runningThenDrop();
    // The record is read as `running`; the run finishes immediately after that read.
    fetchRunRecordMock.mockImplementationOnce(async () => {
      const snapshot = {
        id: RUN,
        pipelineId: "p1",
        status: server.recordStatus(),
        rowCount: null,
        errorLog: null,
      };
      server.publishTerminal("succeeded");
      return snapshot as never;
    });
    await flush(1000);

    expect(result.current.status).toBe("succeeded");
    expect(onTerminal).toHaveBeenCalledTimes(1);
  });

  it("fires onTerminal exactly once when the stream and the record both report the terminal", async () => {
    const { result } = await runningThenDrop();
    let resolveRecord!: (v: never) => void;
    fetchRunRecordMock.mockImplementationOnce(
      () => new Promise((resolve) => (resolveRecord = resolve as never)),
    );
    await flush(1000);
    act(() => server.publishTerminal("succeeded"));
    await flush();
    expect(onTerminal).toHaveBeenCalledTimes(1);

    await act(async () => {
      resolveRecord({
        id: RUN,
        pipelineId: "p1",
        status: "succeeded",
        rowCount: 3,
        errorLog: null,
      } as never);
    });
    await flush();

    expect(onTerminal).toHaveBeenCalledTimes(1);
    expect(result.current.status).toBe("succeeded");
  });

  it("reconciles the newest run id seen on the stream", async () => {
    const view = mount();
    await flush();
    act(() => {
      server.streams[0].push({ status: "running", runId: "run-old" });
      server.streams[0].push({ status: "running", runId: "run-new" });
    });
    await flush();
    server.streams[0].end();
    await flush(1000);

    expect(fetchRunRecordMock).toHaveBeenCalledWith("p1", "run-new");
    expect(fetchRunRecordMock).not.toHaveBeenCalledWith("p1", "run-old");
    view.unmount();
  });

  it("does not read a record when no run id was observed", async () => {
    mount();
    await flush();
    server.streams[0].end();
    await flush(1000);

    expect(server.fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchRunRecordMock).not.toHaveBeenCalled();
  });

  it.each([401, 403, 404])(
    "a %i from run-events is permanent: stale, no further attempt",
    async (status) => {
      const { result } = await runningThenDrop();
      server.refuseNext(status);
      await flush(1000);
      expect(server.fetchMock).toHaveBeenCalledTimes(2);

      expect(result.current.stale).toBe(true);
      expect(result.current.connectionError).toMatch(String(status));
      await flush(120_000);
      expect(server.fetchMock).toHaveBeenCalledTimes(2);
    },
  );

  it("deactivating during a pending retry cancels it", async () => {
    const view = await runningThenDrop();
    view.rerender({ on: false });
    await flush(60_000);

    expect(server.fetchMock).toHaveBeenCalledTimes(1);
  });

  it("unmounting during a pending retry cancels it", async () => {
    const view = await runningThenDrop();
    view.unmount();
    await flush(60_000);

    expect(server.fetchMock).toHaveBeenCalledTimes(1);
  });

  it("re-activation resets stale, the connection error and the previous run's fields", async () => {
    const view = await runningThenDrop();
    view.rerender({ on: false });
    view.rerender({ on: true });
    await flush();

    expect(view.result.current.stale).toBe(false);
    expect(view.result.current.connectionError).toBeNull();
    expect(view.result.current.status).toBeNull();
    expect(view.result.current.rowCount).toBeNull();
  });
});

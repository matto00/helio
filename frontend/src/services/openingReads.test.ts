import { isAxiosError, isCancel } from "axios";

import { setDashboardOpening, OPENING_MS } from "./openingReads";
import { cancelRunReads, resetRunReadBatch, runReadGet, runReadsState } from "./runReadBatch";
import { statusError } from "./runReadErrors";
import type { RunRead } from "./runReadItems";
import { areUpdatesDelayed } from "./updatesDelayed";
import { runSessionResets } from "../shared/session/sessionReset";
import { createRunReadsMock } from "../test/runReadsMock";

// HEL-2276 D10: the reads made while the user's own dashboard opens. The request is only a saving: however it fails,
// each read ends as its own request would have ended it.

let server: ReturnType<typeof createRunReadsMock>;
const realFetch = global.fetch;

beforeEach(() => {
  jest.useFakeTimers();
  server = createRunReadsMock();
  global.fetch = server.fetch as unknown as typeof fetch;
});

afterEach(() => {
  resetRunReadBatch();
  global.fetch = realFetch;
  jest.useRealTimers();
});

const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);
const output = (id: string): RunRead => ({ kind: "output", outputId: id });

/** A read with its own request (which ends as `ends` says) and what became of it. */
function ask(read: RunRead, ends: () => Promise<unknown> = () => Promise.resolve("single")) {
  const single = jest.fn(ends);
  const outcome: { value?: unknown; error?: unknown } = {};
  runReadGet(read, single, (body) => body, true).then(
    (value) => (outcome.value = value),
    (error: unknown) => (outcome.error = error),
  );
  return { single, outcome };
}

describe("which reads join", () => {
  it("joins metadata, summary and history into one request after 10 ms of quiet", async () => {
    setDashboardOpening(true);
    const reads: RunRead[] = [
      output("a"),
      { kind: "pipeline", pipelineId: "p" },
      { kind: "history", outputId: "a" },
    ];
    const asked = reads.map((read) => ask(read));
    await advance(10);
    expect(server.requests.map((r) => r.reads)).toEqual([reads]);

    server.requests[0].answer([
      [0, 200, "A"],
      [1, 200, "P"],
      [2, 200, "H"],
    ]);
    await advance(0);
    expect(asked.map((a) => a.outcome.value)).toEqual(["A", "P", "H"]);
    expect(asked.map((a) => a.single.mock.calls.length)).toEqual([0, 0, 0]);
  });

  it("never joins rows or insight, and sends a lone read singly", async () => {
    setDashboardOpening(true);
    const rows = ask({ kind: "rows", outputId: "a", offset: 0, limit: 50 });
    const insight = ask({ kind: "insight", outputId: "a" });
    expect([rows, insight].map((a) => a.single.mock.calls.length)).toEqual([1, 1]);
    const lone = ask(output("a"));
    await advance(10);
    expect(lone.single).toHaveBeenCalledTimes(1);
    expect(server.requests).toHaveLength(0);
  });

  it("joins nothing on someone else's dashboard, or once the dashboard has opened", async () => {
    setDashboardOpening(true);
    setDashboardOpening(false);
    const shared = [ask(output("a")), ask(output("b"))];
    expect(shared.map((a) => a.single.mock.calls.length)).toEqual([1, 1]);

    setDashboardOpening(true);
    await advance(OPENING_MS);
    const later = [ask(output("a")), ask(output("b"))];
    await advance(10);
    expect(later.map((a) => a.single.mock.calls.length)).toEqual([1, 1]);
    expect(server.requests).toHaveLength(0);
  });

  it("puts at most 100 reads in a request", async () => {
    setDashboardOpening(true);
    for (let i = 0; i < 101; i++) ask(output(`o${i}`));
    await advance(10);
    expect(server.requests.map((r) => r.reads.length)).toEqual([100, 1]);
  });
});

describe("a joint request that fails as a whole", () => {
  const notFound = () => Promise.reject(statusError(404, { message: "Output not found" }));

  it.each([
    ["the joint read limit (429)", () => server.requests[0].refuse(429, 60)],
    ["the general limit (429)", () => server.requests[0].refuse(429, 52)],
    ["a server error", () => server.requests[0].refuse(500)],
    ["an old server (404)", () => server.requests[0].refuse(404)],
    ["an old server (405)", () => server.requests[0].refuse(405)],
    ["a signed-out answer (401)", () => server.requests[0].refuse(401)],
    ["an answer with no lines", () => server.requests[0].answer([])],
  ])("%s: each read ends as its own request ends it, at once", async (_, fail) => {
    setDashboardOpening(true);
    const good = ask(output("a"));
    const lost = ask(output("b"), notFound);
    await advance(10);
    fail();
    await advance(0);

    expect([good.single, lost.single].map((s) => s.mock.calls.length)).toEqual([1, 1]);
    expect(good.outcome).toEqual({ value: "single" });
    expect(isAxiosError(lost.outcome.error) && lost.outcome.error.response?.status).toBe(404);
    expect(areUpdatesDelayed()).toBe(false);
  });

  it("a network error: the same", async () => {
    setDashboardOpening(true);
    server.fetch.mockRejectedValueOnce(new TypeError("offline"));
    const asked = [ask(output("a")), ask(output("b"))];
    await advance(10);
    expect(asked.map((a) => a.outcome.value)).toEqual(["single", "single"]);
  });

  it("an old server is not asked again for a minute", async () => {
    setDashboardOpening(true);
    ask(output("a"));
    ask(output("b"));
    await advance(10);
    server.requests[0].refuse(404);
    await advance(0);
    setDashboardOpening(true);
    const next = [ask(output("c")), ask(output("d"))];
    await advance(10);
    expect(next.map((a) => a.single.mock.calls.length)).toEqual([1, 1]);
    expect(server.requests).toHaveLength(1);
  });
});

describe("per read, leaving and signing out", () => {
  it("answers a lost Output as its own request would, and the others load", async () => {
    setDashboardOpening(true);
    const lost = ask(output("a"));
    const kept = ask(output("b"));
    await advance(10);
    server.requests[0].answer([
      [0, 404, { message: "Output not found" }],
      [1, 200, "B"],
    ]);
    await advance(0);
    expect(isAxiosError(lost.outcome.error) && lost.outcome.error.response).toMatchObject({
      status: 404,
      data: { message: "Output not found" },
    });
    expect(kept.outcome.value).toBe("B");
    expect(lost.single).not.toHaveBeenCalled();
  });

  it("does not hold up a refresh after a run", async () => {
    setDashboardOpening(true);
    ask(output("a"));
    ask(output("b"));
    await advance(10);
    expect(runReadsState().idle).toBe(true);
  });

  it("cancels the reads of a left dashboard and sends none of them singly", async () => {
    setDashboardOpening(true);
    const asked = [ask(output("a")), ask(output("b"))];
    await advance(10);
    cancelRunReads(() => true);
    await advance(0);
    expect(server.requests[0].signal?.aborted).toBe(true);
    expect(asked.map((a) => isCancel(a.outcome.error))).toEqual([true, true]);
    expect(asked.map((a) => a.single.mock.calls.length)).toEqual([0, 0]);
  });

  it("signing out before the request goes sends nothing", async () => {
    setDashboardOpening(true);
    const asked = [ask(output("a")), ask(output("b"))];
    runSessionResets();
    await advance(20);
    expect(server.requests).toHaveLength(0);
    expect(asked.map((a) => a.single.mock.calls.length)).toEqual([0, 0]);
    const after = ask(output("c"));
    expect(after.single).toHaveBeenCalledTimes(1);
  });
});

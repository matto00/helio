import { isAxiosError, isCancel } from "axios";

import {
  cancelRunReads,
  openRunReadWindow,
  resetRunReadBatch,
  runReadGet,
  runReadsState,
  type RunRead,
} from "./runReadBatch";
import { areUpdatesDelayed } from "./updatesDelayed";
import { runSessionResets } from "../shared/session/sessionReset";
import { createRunReadsMock } from "../test/runReadsMock";

// HEL-2276 D10/D11: which reads join, what a joined read answers, and what a refused batch does.

let server: ReturnType<typeof createRunReadsMock>;
const realFetch = global.fetch;

beforeEach(() => {
  jest.useFakeTimers();
  jest.spyOn(Math, "random").mockReturnValue(0);
  server = createRunReadsMock();
  global.fetch = server.fetch as unknown as typeof fetch;
});

afterEach(() => {
  resetRunReadBatch();
  global.fetch = realFetch;
  jest.restoreAllMocks();
  jest.useRealTimers();
});

const advance = (ms: number) => jest.advanceTimersByTimeAsync(ms);
const output = (id: string): RunRead => ({ kind: "output", outputId: id });

/** A read with its single request and what became of it. */
function ask(id: string, joinable = true) {
  const single = jest.fn(() => Promise.resolve(`single ${id}`));
  const outcome: { value?: unknown; error?: unknown } = {};
  runReadGet(output(id), single, (body) => body as string, joinable).then(
    (value) => (outcome.value = value),
    (error: unknown) => (outcome.error = error),
  );
  return { single, outcome };
}

const status = (error: unknown) => (isAxiosError(error) ? error.response?.status : undefined);

describe("which reads join", () => {
  it("sends a single request outside a window, and joins inside one", async () => {
    const outside = ask("a");
    await advance(0);
    expect(outside.single).toHaveBeenCalledTimes(1);
    expect(server.requests).toHaveLength(0);

    openRunReadWindow();
    const first = ask("a");
    const second = ask("b");
    await advance(50);
    expect(server.requests.map((r) => r.reads)).toEqual([[output("a"), output("b")]]);
    expect([first.single, second.single].map((s) => s.mock.calls.length)).toEqual([0, 0]);

    await advance(450);
    const after = ask("c");
    expect(after.single).toHaveBeenCalledTimes(1);
  });

  it("never joins a read a person started", async () => {
    openRunReadWindow();
    const person = ask("a", false);
    await advance(200);
    expect(person.single).toHaveBeenCalledTimes(1);
    expect(server.requests).toHaveLength(0);
  });

  it("sends equal reads once and answers each asker", async () => {
    openRunReadWindow();
    const one = ask("a");
    const two = ask("a");
    await advance(50);
    expect(server.requests[0].reads).toEqual([output("a")]);
    server.requests[0].answer([[0, 200, "rows"]]);
    await advance(0);
    expect([one.outcome.value, two.outcome.value]).toEqual(["rows", "rows"]);
  });

  it("sends after 50 ms without a new read, and at most 200 ms after the first", async () => {
    openRunReadWindow();
    for (let i = 0; i < 6; i++) {
      ask(`r${i}`);
      await advance(40);
    }
    expect(server.requests).toHaveLength(1);
    expect(server.requests[0].reads).toHaveLength(5);
  });

  it("splits more than 100 reads into requests of 100", async () => {
    openRunReadWindow();
    for (let i = 0; i < 101; i++) ask(`many-${i}`);
    await advance(50);
    expect(server.requests.map((r) => r.reads.length)).toEqual([100, 1]);
  });
});

describe("what a joined read answers", () => {
  async function batch() {
    openRunReadWindow();
    const reads = [ask("a"), ask("b"), ask("c")];
    await advance(50);
    return reads;
  }

  it("fails a non-2xx line as the single request would, with its status and body", async () => {
    const [a, b, c] = await batch();
    server.requests[0].answer([
      [1, 404, { message: "Output not found" }],
      [0, 200, "ok"],
      [2, 400, { message: "bad filter" }],
    ]);
    await advance(0);
    expect(a.outcome.value).toBe("ok");
    expect(status(b.outcome.error)).toBe(404);
    expect(isAxiosError(c.outcome.error) && c.outcome.error.response?.data).toEqual({
      message: "bad filter",
    });
  });

  it("fails a read whose line never came as a network error", async () => {
    const [a, b] = await batch();
    server.requests[0].answer([[0, 200, "ok"]]);
    await advance(0);
    expect(a.outcome.value).toBe("ok");
    expect(isAxiosError(b.outcome.error) && b.outcome.error.code).toBe("ERR_NETWORK");
  });

  it("fails them all on a server error, without repeating", async () => {
    const [a, b] = await batch();
    server.requests[0].refuse(500);
    await advance(60_000);
    expect([status(a.outcome.error), status(b.outcome.error)]).toEqual([500, 500]);
    expect(server.requests).toHaveLength(1);
  });

  it("on 401 sends one read singly, so the usual sign-out runs", async () => {
    const reads = await batch();
    server.requests[0].refuse(401);
    await advance(0);
    expect(reads.map((r) => r.single.mock.calls.length)).toEqual([1, 0, 0]);
    expect(status(reads[1].outcome.error)).toBe(401);
  });

  it.each([404, 405])(
    "on an older server (%i) reads singly, and keeps doing so for 60 s",
    async (refusal) => {
      const reads = await batch();
      server.requests[0].refuse(refusal);
      await advance(0);
      expect(reads.map((r) => r.outcome.value)).toEqual(["single a", "single b", "single c"]);

      await advance(59_000);
      openRunReadWindow();
      const soon = ask("d");
      expect(soon.single).toHaveBeenCalledTimes(1);
      await advance(1_000);
      openRunReadWindow();
      const later = ask("e");
      await advance(50);
      expect(later.single).not.toHaveBeenCalled();
      expect(server.requests).toHaveLength(2);
    },
  );
});

describe("a refused batch (429)", () => {
  async function refusedOnce(seconds: number) {
    openRunReadWindow();
    const first = ask("a");
    await advance(50);
    server.requests[0].refuse(429, seconds);
    await advance(0);
    return first;
  }

  it("is sent again after Retry-After with no error, and says so only after 3 s", async () => {
    const first = await refusedOnce(5);
    await advance(2_999);
    expect(areUpdatesDelayed()).toBe(false);
    await advance(1);
    expect(areUpdatesDelayed()).toBe(true);
    await advance(2_000);
    expect(server.requests).toHaveLength(2);
    server.requests[1].answer([[0, 200, "rows"]]);
    await advance(0);
    expect(first.outcome).toEqual({ value: "rows" });
    expect(areUpdatesDelayed()).toBe(false);
  });

  it("stays the one waiting batch: equal and later run reads join it", async () => {
    const first = await refusedOnce(12);
    await advance(2_000);
    const mount = ask("a"); // no run behind it: it does not wait
    expect(mount.single).toHaveBeenCalledTimes(1);
    openRunReadWindow(); // a timer's window while the refusal lasts
    const equalReread = ask("a");
    const another = ask("b");
    await advance(9_999);
    expect(server.requests).toHaveLength(1);
    await advance(1);
    expect(server.requests.map((r) => r.reads)).toEqual([
      [output("a")],
      [output("a"), output("b")],
    ]);
    expect([equalReread.single, another.single].map((s) => s.mock.calls.length)).toEqual([0, 0]);
    server.requests[1].answer([
      [0, 200, "A"],
      [1, 200, "B"],
    ]);
    await advance(0);
    expect([first.outcome.value, equalReread.outcome.value, another.outcome.value]).toEqual([
      "A",
      "A",
      "B",
    ]);
  });

  it("adds up to 20 % of jitter to the time the server names, and waits 1 s when it names none", async () => {
    jest.mocked(Math.random).mockReturnValue(1);
    await refusedOnce(5);
    await advance(5_999);
    expect(server.requests).toHaveLength(1);
    await advance(1);
    expect(server.requests).toHaveLength(2);
    jest.mocked(Math.random).mockReturnValue(0);
    server.requests[1].refuse(429);
    await advance(999);
    expect(server.requests).toHaveLength(2);
    await advance(1);
    expect(server.requests).toHaveLength(3);
  });

  it("sends the reads singly when the request itself is refused as malformed, and joins the next again", async () => {
    openRunReadWindow();
    const first = ask("a");
    await advance(50);
    server.requests[0].refuse(400);
    await advance(0);
    expect(first.outcome.value).toBe("single a");
    openRunReadWindow();
    ask("b");
    await advance(50);
    expect(server.requests).toHaveLength(2);
  });

  it("answers both askers when two batches holding the same read are refused", async () => {
    openRunReadWindow();
    const first = ask("a");
    await advance(50); // sent, not answered yet
    openRunReadWindow();
    const second = ask("a"); // collected apart: the first batch has left
    await advance(50);
    server.requests[0].refuse(429, 5);
    server.requests[1].refuse(429, 5);
    await advance(5_000);
    expect(server.requests[2].reads).toEqual([output("a")]);
    server.requests[2].answer([[0, 200, "A"]]);
    await advance(0);
    expect([first.outcome.value, second.outcome.value]).toEqual(["A", "A"]);
  });

  it("is repeated once per Retry-After while refused for 12 s, and no more", async () => {
    await refusedOnce(3);
    for (let attempt = 1; attempt < 5; attempt++) {
      openRunReadWindow();
      ask("a");
      await advance(3_000);
      expect(server.requests).toHaveLength(attempt + 1);
      if (attempt < 4) server.requests[attempt].refuse(429, 3);
      await advance(0);
    }
  });

  it("ends when its pipeline is no longer watched: rejected as cancelled, nothing sent", async () => {
    const first = await refusedOnce(5);
    cancelRunReads((read) => read.kind === "output" && read.outputId === "a");
    await advance(60_000);
    expect(isCancel(first.outcome.error)).toBe(true);
    expect(server.requests).toHaveLength(1);
    expect(areUpdatesDelayed()).toBe(false);
    expect(runReadsState().idle).toBe(true);
  });

  it("is forgotten at sign-out, so nothing of one user is sent for the next", async () => {
    const first = await refusedOnce(5);
    runSessionResets();
    await advance(60_000);
    expect(isCancel(first.outcome.error)).toBe(true);
    expect(server.requests).toHaveLength(1);
    expect(jest.getTimerCount()).toBe(0);
  });

  it("is forgotten at sign-out while it is being sent too", async () => {
    openRunReadWindow();
    const first = ask("a");
    await advance(50);
    runSessionResets();
    expect(server.requests[0].signal?.aborted).toBe(true);
    await advance(0);
    expect(isCancel(first.outcome.error)).toBe(true);
  });
});

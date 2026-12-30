import { openRunReadWindow, resetRunReadBatch, runReadGet } from "./runReadBatch";
import type { RunRead } from "./runReadItems";
import { createRunReadsMock } from "../test/runReadsMock";

// HEL-2276 D11: only the re-read after a run waits out a refused batch. A read made because something mounted (a
// resize swapping the phone and desktop shells) is answered at once by its own request.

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

const KINDS: [string, RunRead][] = [
  ["metadata", { kind: "output", outputId: "a" }],
  ["history", { kind: "history", outputId: "a" }],
  ["insight", { kind: "insight", outputId: "a" }],
  ["pipeline summary", { kind: "pipeline", pipelineId: "p" }],
];

/** A read with its own request, as the dashboard's cards and meta row ask for it. */
function ask(read: RunRead) {
  const single = jest.fn(() => Promise.resolve("single"));
  const outcome: { value?: unknown } = {};
  runReadGet(read, single, (body) => body, true).then(
    (value) => (outcome.value = value),
    () => undefined,
  );
  return { single, outcome };
}

describe.each(KINDS)("a %s read made on mount", (_, read) => {
  it("goes singly while the same read waits in a refused batch, which still repeats", async () => {
    openRunReadWindow();
    const refresh = ask(read);
    await advance(50);
    server.requests[0].refuse(429, 20);
    await advance(2_000);

    const mount = ask(read);
    await advance(0);
    expect(mount.single).toHaveBeenCalledTimes(1);
    expect(mount.outcome.value).toBe("single");
    expect(refresh.outcome.value).toBeUndefined();

    await advance(19_000);
    server.requests[1].answer([[0, 200, "joint"]]);
    await advance(0);
    expect(refresh.outcome.value).toBe("joint");
    expect(refresh.single).not.toHaveBeenCalled();
  });

  it("is sent singly at once when the batch it was collected into is refused", async () => {
    openRunReadWindow();
    await advance(10); // a later turn, still inside the window
    const mount = ask(read);
    await advance(50);
    expect(server.requests.map((r) => r.reads)).toEqual([[read]]); // unrefused, it joins as before
    server.requests[0].refuse(429, 20);
    await advance(0);
    expect(mount.outcome.value).toBe("single");
    await advance(60_000);
    expect(server.requests).toHaveLength(1);
  });

  it("does not join a refused batch from a later window either", async () => {
    openRunReadWindow();
    ask({ kind: "output", outputId: "other" });
    await advance(50);
    server.requests[0].refuse(429, 20);
    await advance(1_000);
    openRunReadWindow();
    await advance(10);
    const mount = ask(read);
    await advance(0);
    expect(mount.outcome.value).toBe("single");
  });
});

it("splits one read two asked for when refused: the mount goes singly, the re-read is repeated", async () => {
  const read: RunRead = { kind: "output", outputId: "a" };
  openRunReadWindow();
  const refresh = ask(read);
  await advance(10); // a later turn, same window: a card mounts
  const mount = ask(read);
  await advance(50);
  server.requests[0].refuse(429, 5);
  await advance(0);
  expect(mount.outcome.value).toBe("single");
  expect(refresh.outcome.value).toBeUndefined();
  await advance(5_000);
  server.requests[1].answer([[0, 200, "joint"]]);
  await advance(0);
  expect(refresh.outcome.value).toBe("joint");
});

it("a rows read made on mount is its own request while a refresh of the same rows waits", async () => {
  const rows: RunRead = { kind: "rows", outputId: "a", offset: 0, limit: 200 };
  openRunReadWindow();
  ask(rows); // the refresh path's read
  await advance(50);
  server.requests[0].refuse(429, 20);
  await advance(2_000);
  const single = jest.fn(() => Promise.resolve("single"));
  await expect(runReadGet(rows, single, (body) => body)).resolves.toBe("single");
});

import { cancelRunReads, openRunReadWindow, resetRunReadBatch, runReadGet } from "./runReadBatch";
import { areUpdatesDelayed } from "./updatesDelayed";
import { createRunReadsMock } from "../test/runReadsMock";

// HEL-2276 D11: "Updates delayed" belongs to a refused batch. Once none waits or is being repeated, the words go.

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

/** A read refused once, whose repeat is now on its way with the words showing. */
async function repeatOnItsWay() {
  openRunReadWindow();
  runReadGet(
    { kind: "output", outputId: "a" },
    () => Promise.resolve(null),
    (body) => body,
    true,
  ).catch(() => undefined);
  await advance(50);
  server.requests[0].refuse(429, 5);
  await advance(5_000);
  expect(server.requests).toHaveLength(2);
  expect(areUpdatesDelayed()).toBe(true);
}

it("the words go when the reader leaves while the repeated batch is on its way", async () => {
  await repeatOnItsWay();
  cancelRunReads(() => true);
  await advance(60_000);
  expect(areUpdatesDelayed()).toBe(false);
});

it("the words go when the repeated batch fails on the network", async () => {
  server.fetch.mockImplementationOnce(server.fetch.getMockImplementation() as never);
  server.fetch.mockImplementationOnce(
    () => new Promise((_, reject) => setTimeout(() => reject(new TypeError("offline")), 4_000)),
  );
  openRunReadWindow();
  runReadGet(
    { kind: "output", outputId: "a" },
    () => Promise.resolve(null),
    (body) => body,
    true,
  ).catch(() => undefined);
  await advance(50);
  server.requests[0].refuse(429, 5);
  await advance(5_000);
  expect(areUpdatesDelayed()).toBe(true);
  await advance(4_000);
  expect(areUpdatesDelayed()).toBe(false);
});

import { setDashboardOpening } from "./openingReads";
import { openRunReadWindow, resetRunReadBatch, runReadGet } from "./runReadBatch";
import { createRunReadsMock } from "../test/runReadsMock";

// HEL-2117 / HEL-2276: the joint read targets `API_BASE_URL`, after a run and on opening a dashboard.
jest.mock("../config/env", () => ({ API_BASE_URL: "https://api.example.test" }));

const realFetch = global.fetch;

afterEach(() => {
  resetRunReadBatch();
  global.fetch = realFetch;
  jest.useRealTimers();
});

it.each([
  ["after a run", openRunReadWindow],
  ["on opening a dashboard", () => setDashboardOpening(true)],
])("posts the joint read to the API origin %s", async (_, open) => {
  jest.useFakeTimers();
  const server = createRunReadsMock();
  global.fetch = server.fetch as unknown as typeof fetch;
  open();
  for (const outputId of ["a", "b"]) {
    runReadGet(
      { kind: "output", outputId },
      () => Promise.resolve(null),
      (body) => body,
      true,
    ).catch(() => undefined);
  }
  await jest.advanceTimersByTimeAsync(50);
  expect(server.requests.map((r) => r.url)).toEqual(["https://api.example.test/api/run-reads"]);
});

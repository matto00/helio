import { runStreamHarness } from "../features/panels/test/runStreamHarness";
import { noteRowsColumns } from "../features/panels/state/columnWatch";
import { invalidateForRun, seedOutputMeta } from "../features/panels/state/outputMetaCache";
import { registerOutputPipeline, retain } from "../features/panels/state/outputFreshness";
import * as outputService from "../features/pipelines/services/outputService";
import type { Output } from "../features/pipelines/types/output";
import { createRunReadsMock } from "../test/runReadsMock";
import { cancelRunReads, isRunReadWindowOpen, openRunReadWindow, runReadGet } from "./runReadBatch";
import { areUpdatesDelayed, clearDelay, noteRefused } from "./updatesDelayed";

// HEL-2276: rules of the shared stream and the joint read that hold in the app but had no test (evaluation-6).

jest.mock("../features/pipelines/services/outputService", () => ({
  ...jest.requireActual("../features/pipelines/services/outputService"),
  getOutputById: jest.fn(),
}));

const h = runStreamHarness();
const readMeta = jest.mocked(outputService.getOutputById);
let joint: ReturnType<typeof createRunReadsMock>;

beforeEach(() => {
  joint = createRunReadsMock();
  const stream = h.server.fetch;
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream(url, init),
  ) as unknown as typeof fetch;
  readMeta.mockReset();
});

function ask(outputId: string) {
  const outcome: { value?: unknown; error?: unknown } = {};
  runReadGet(
    { kind: "output", outputId },
    () => Promise.resolve("single"),
    (body) => body,
    true,
  ).then(
    (value) => (outcome.value = value),
    (error: unknown) => (outcome.error = error),
  );
  return outcome;
}

// The API is on its own origin in production, where a request without `include` carries no session cookie.
it("both requests send the session cookie to another origin, and the CSRF header", async () => {
  h.watch("p");
  await h.settled();
  openRunReadWindow();
  ask("a");
  await h.advance(50);
  const sent = jest
    .mocked(global.fetch)
    .mock.calls.map(([url, init]) => [
      url,
      init?.credentials,
      (init?.headers as Record<string, string>)["X-Helio-Requested-With"],
    ]);
  expect(sent).toEqual([
    ["/api/run-events", "include", "1"],
    ["/api/run-reads", "include", "1"],
  ]);
});

it("cancelling one pipeline's read leaves the others of the same request under way", async () => {
  openRunReadWindow();
  const left = ask("left");
  const kept = ask("kept");
  await h.advance(50);
  cancelRunReads((read) => read.kind === "output" && read.outputId === "left");
  await h.settle();
  expect(left.error).toBeDefined();
  expect(joint.requests[0].signal?.aborted).toBe(false);
  joint.requests[0].answer([
    [0, 200, "L"],
    [1, 200, "K"],
  ]);
  await h.settle();
  expect(kept).toEqual({ value: "K" });
});

it("says updates are delayed after 3 s in total, though the refresh is refused again every second", async () => {
  openRunReadWindow();
  ask("a");
  await h.advance(50);
  for (let i = 0; i < 4; i++) {
    joint.requests[i].refuse(429, 1);
    await h.advance(1_200);
  }
  expect(areUpdatesDelayed()).toBe(true);
});

it("keeps saying so while the stream is refused, though the reads get through", async () => {
  noteRefused("stream");
  noteRefused("reads");
  await h.advance(3_000);
  clearDelay("reads");
  expect(areUpdatesDelayed()).toBe(true);
  clearDelay("stream");
  expect(areUpdatesDelayed()).toBe(false);
});

it("stops saying so when the pipelines of a refused stream are left", async () => {
  const card = h.watch("p");
  await h.settled();
  h.server.lastStream().refuse(429, { "Retry-After": "30" });
  await h.advance(3_000);
  expect(areUpdatesDelayed()).toBe(true);
  card.leave();
  await h.settled();
  expect(areUpdatesDelayed()).toBe(false);
});

const held = (id: string, ...columns: string[]) =>
  ({
    id,
    pipelineId: "p",
    kind: "table",
    config: {},
    updatedAt: "2026-01-01T00:00:00Z",
    schema: columns.map((name) => ({ name, type: "string" })),
  }) as unknown as Output;

function mounted(id: string) {
  registerOutputPipeline(id, "p");
  retain(id);
  seedOutputMeta(id, held(id, "a"));
}

it("the metadata re-reads at 60 s and after changed columns are made in a window, so they join", async () => {
  const open: boolean[] = [];
  readMeta.mockImplementation((id) => {
    open.push(isRunReadWindowOpen());
    return Promise.resolve(held(id, "a", "b"));
  });
  mounted("o1");
  noteRowsColumns("panel", "o1", ["a"], false);
  noteRowsColumns("panel", "o1", ["a", "b"], true);
  await h.settle();
  expect(open).toEqual([true]);
  mounted("o2");
  invalidateForRun(["p"]);
  await h.advance(65_000);
  expect(open.length).toBeGreaterThan(1);
  expect(open).not.toContain(false);
});

it("asks for changed columns again at the next refresh when the re-read failed", async () => {
  readMeta.mockRejectedValueOnce(new Error("down")).mockResolvedValue(held("o3", "a", "b"));
  mounted("o3");
  noteRowsColumns("panel", "o3", ["a"], false);
  noteRowsColumns("panel", "o3", ["a", "b"], true);
  await h.settle();
  mounted("o3");
  noteRowsColumns("panel", "o3", ["a", "b"], true);
  await h.settle();
  expect(readMeta).toHaveBeenCalledTimes(2);
});

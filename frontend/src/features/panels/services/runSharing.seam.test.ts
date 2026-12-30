// HEL-2276 seam: the page's real request bodies and the server's real answers, through one set of fixtures
// (`shared-test-fixtures/run-sharing`). The server's half is `SharedRunSeamSpec`.

import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { isAxiosError } from "axios";

import { openRunReadWindow, resetRunReadBatch } from "../../../services/runReadBatch";
import { fetchOutputHistory } from "../history/outputHistoryService";
import { fetchOutputInsight } from "../insight/insightService";
import { getOutputById, getOutputRows } from "../../pipelines/services/outputService";
import { getPipelineById } from "../../pipelines/services/pipelineService";
import { reconcile, type FanoutEntry } from "./pipelineRunRecord";
import { createRunEventStream } from "./runEventStream";

const fixture = <T>(name: string): T =>
  JSON.parse(
    readFileSync(
      resolve(__dirname, "../../../../../shared-test-fixtures/run-sharing", name),
      "utf8",
    ),
  ) as T;

const realFetch = global.fetch;
const encoder = new TextEncoder();
const answer = (chunks: string[], type: string) =>
  Promise.resolve({
    ok: true,
    status: 200,
    headers: { get: () => type },
    body: new ReadableStream<Uint8Array>({
      start(ctrl) {
        chunks.forEach((chunk) => ctrl.enqueue(encoder.encode(chunk)));
        ctrl.close();
      },
    }),
  } as unknown as Response);

beforeEach(() => jest.useFakeTimers());
afterEach(() => {
  resetRunReadBatch();
  global.fetch = realFetch;
  jest.useRealTimers();
});

it("asks for the run stream with the body the server accepts, and reads its frames", async () => {
  const request = fixture<{ pipelineIds: string[] }>("run-events-request.json");
  const { frames } = fixture<{ frames: string[] }>("run-events-frames.json");
  const fetched = jest.fn((_url: string, _init: RequestInit) =>
    answer(frames.slice(0, 2), "text/event-stream"),
  );
  global.fetch = fetched as unknown as typeof fetch;
  const handlers = { latestRuns: jest.fn(), runStatus: jest.fn(), unavailable: jest.fn() };
  const stream = createRunEventStream(handlers);

  stream.watch(request.pipelineIds);
  await jest.advanceTimersByTimeAsync(150);

  expect(fetched.mock.calls[0][0]).toBe("/api/run-events");
  expect(JSON.parse(String(fetched.mock.calls[0][1].body))).toEqual(request);
  expect(handlers.latestRuns.mock.calls).toEqual([
    [request.pipelineIds[0], [{ runId: "run-1", status: "succeeded", ageMs: 2000 }]],
    [request.pipelineIds[1], []],
  ]);
  expect(handlers.runStatus.mock.calls).toEqual([[request.pipelineIds[1], "failed", "run-2"]]);
  stream.reset();
});

it("reads the finished runs of the server's latest-run answer, behind a run still in progress", async () => {
  const { answer: latest } = fixture<{ answer: object }>("latest-run.json");
  global.fetch = (() =>
    Promise.resolve({
      ok: true,
      status: 200,
      json: () => Promise.resolve(latest),
    } as Response)) as typeof fetch;
  const told = jest.fn();
  const entry: FanoutEntry = {
    listeners: new Set([told]),
    terminalListeners: new Set(),
    lastObservedRunId: undefined,
    pending: null,
    waiting: [],
    watchedSince: Date.now(),
  };

  await reconcile("seam-latest", entry, new AbortController().signal);
  await jest.advanceTimersByTimeAsync(2_500);

  expect(told).toHaveBeenCalledTimes(1);
  expect(entry.lastObservedRunId).toBe("run-1");
});

it("asks for joint reads with the body the server accepts, and answers each caller from its line", async () => {
  const request = fixture<object>("run-reads-request.json");
  const { lines } = fixture<{ lines: string[] }>("run-reads-lines.json");
  const fetched = jest.fn((_url: string, _init: RequestInit) =>
    answer(lines, "application/x-ndjson"),
  );
  global.fetch = fetched as unknown as typeof fetch;

  openRunReadWindow();
  const rows = getOutputRows(
    "out-1",
    0,
    200,
    { column: "score", direction: "desc" },
    { ops: [{ column: "name", op: "eq", value: "b" }] },
    true,
  );
  const join = true;
  const metadata = getOutputById("out-1", { join }).catch((error: unknown) => error);
  const others = [
    fetchOutputHistory("out-1", { join }),
    fetchOutputInsight("out-1", { join }),
    getPipelineById("pipe-1", { join }),
  ].map((read) => (read as Promise<unknown>).catch((error: unknown) => error));
  await jest.advanceTimersByTimeAsync(50);

  expect(fetched.mock.calls[0][0]).toBe("/api/run-reads");
  expect(JSON.parse(String(fetched.mock.calls[0][1].body))).toEqual(request);
  expect(await rows).toMatchObject({ total: 1, items: [{ name: "b", score: 2 }] });
  const failed = await metadata;
  expect(isAxiosError(failed) && failed.response?.status).toBe(404);
  await Promise.all(others);
});

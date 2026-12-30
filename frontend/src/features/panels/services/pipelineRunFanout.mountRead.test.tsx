import { act, renderHook } from "@testing-library/react";
import type { PropsWithChildren } from "react";

import { httpClient } from "../../../services/httpClient";
import { openRunReadWindow } from "../../../services/runReadBatch";
import { createRunReadsMock } from "../../../test/runReadsMock";
import { loadHistory, outputHistoryKey, resetHistoryCache } from "../history/outputHistoryCache";
import { fetchOutputHistory } from "../history/outputHistoryService";
import { DashboardReadsContext } from "../hooks/dashboardReads";
import { useInsight } from "../insight/useInsight";
import { registerOutputPipeline } from "../state/outputFreshness";
import { fetchOutputMeta } from "../state/outputMetaCache";
import { runStreamHarness } from "../test/runStreamHarness";

// HEL-2276 D11: what a mounting card asks through the shared caches and hooks while a refresh waits out a refusal.

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

const h = runStreamHarness();
const get = jest.mocked(httpClient.get);
let joint: ReturnType<typeof createRunReadsMock>;

beforeEach(() => {
  resetHistoryCache();
  joint = createRunReadsMock();
  const stream = h.server.fetch;
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream(url, init),
  ) as unknown as typeof fetch;
  get.mockReset();
  get.mockImplementation(() =>
    Promise.resolve({ data: { id: "o", pipelineId: "p", schema: [], config: {}, kind: "table" } }),
  );
});

async function refuse() {
  await h.advance(50);
  await act(async () => {
    joint.requests[0].refuse(429, 20);
    await jest.advanceTimersByTimeAsync(1_000);
  });
}

it("metadata and history not held yet are not waited for in the refused batch", async () => {
  registerOutputPipeline("o", "p");
  openRunReadWindow(); // the re-read after a run
  fetchOutputMeta("o", { join: true }).catch(() => undefined);
  const key = outputHistoryKey("o");
  const read = () => fetchOutputHistory("o", { join: true });
  loadHistory(key, read, true).catch(() => undefined);
  await refuse();

  const answered: string[] = [];
  void fetchOutputMeta("o", { join: true }).then(() => answered.push("metadata"));
  void loadHistory(key, read, true).then(() => answered.push("history"));
  await h.advance(0);
  expect(answered.sort()).toEqual(["history", "metadata"]);
});

const onDashboard = ({ children }: PropsWithChildren) => (
  <DashboardReadsContext.Provider value={true}>{children}</DashboardReadsContext.Provider>
);
const insight = () =>
  renderHook(() => useInsight({ variant: "authenticated", outputId: "o", pipelineId: "p" }), {
    wrapper: onDashboard,
  });

it("an insight re-read after a run still waits and is repeated, and a second card does not", async () => {
  const first = insight();
  await h.settled();
  await act(() => h.accept());
  get.mockClear();
  await act(() => h.run("p", "r1"));
  await refuse();
  expect(get).not.toHaveBeenCalled(); // the refresh waits: no single request, no error

  const second = insight();
  await act(() => h.advance(0));
  expect(get).toHaveBeenCalledTimes(1);
  expect(second.result.current.loading).toBe(false);

  await act(() => h.advance(20_000));
  expect(joint.requests).toHaveLength(2);
  expect(first.result.current.error).toBe(false);
  first.unmount();
  second.unmount();
});

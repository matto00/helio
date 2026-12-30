import { configureStore } from "@reduxjs/toolkit";

import { setDashboardOpening } from "../../../services/openingReads";
import { httpClient } from "../../../services/httpClient";
import { createRunReadsMock } from "../../../test/runReadsMock";
import { pipelinesReducer } from "../../pipelines/state/pipelinesSlice";
import { fetchPipelineById } from "../../pipelines/state/pipelinesThunks";
import { loadHistory, outputHistoryKey, resetHistoryCache } from "../history/outputHistoryCache";
import { fetchOutputHistory } from "../history/outputHistoryService";
import { fetchOutputMeta } from "../state/outputMetaCache";
import { registerOutputPipeline } from "../state/outputFreshness";
import { runStreamHarness } from "../test/runStreamHarness";

// HEL-2276: only the dashboard's cards and meta row join their reads. Every other page sends its own request, so
// leaving the dashboard never cancels a read that somebody still needs.

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

const h = runStreamHarness();
const get = jest.mocked(httpClient.get);
let joint: ReturnType<typeof createRunReadsMock>;

/** Each single request answers after 200 ms, longer than the wait after which a left dashboard cancels. */
beforeEach(() => {
  resetHistoryCache();
  joint = createRunReadsMock();
  const stream = h.server.fetch;
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream(url, init),
  ) as unknown as typeof fetch;
  get.mockReset();
  get.mockImplementation((url: string) => {
    const id = String(url).split("/")[3];
    const data = { id, pipelineId: id.replace("o-", ""), schema: [], config: {}, kind: "table" };
    return new Promise((resolve) => setTimeout(() => resolve({ data }), 200));
  });
});

/** A dashboard with `id` open and just refreshed by a run, i.e. inside the 500 ms in which its reads join. */
async function dashboardJustRefreshed(id: string) {
  const card = await h.open(id);
  await h.run(id, "r1");
  await h.advance(200);
  return card;
}

const jointReads = () => joint.requests.flatMap((r) => r.reads);

const openings: [string, (id: string) => Promise<{ leave: () => void }>][] = [
  ["just after a run", dashboardJustRefreshed],
  [
    "while the dashboard is opening",
    async (id) => {
      const card = await h.open(id);
      setDashboardOpening(true);
      return card;
    },
  ],
];

describe.each(openings)("leaving a dashboard %s", (_, open) => {
  it("leaves the pipeline page's read alone", async () => {
    const card = await open("page");
    const store = configureStore({ reducer: { pipelines: pipelinesReducer } });
    registerOutputPipeline("o-page", "page");
    card.leave();
    void store.dispatch(fetchPipelineById("page"));
    // A second read, so that joined ones would go in a joint request (a lone read goes singly).
    fetchOutputMeta("o-page").catch(() => undefined);
    await h.advance(500);
    expect(store.getState().pipelines.currentPipelineStatus).toBe("succeeded");
    expect(jointReads()).toEqual([]);
  });

  it("leaves the Home shelf's metadata and history reads alone", async () => {
    const card = await open("home");
    registerOutputPipeline("o-home", "home");
    registerOutputPipeline("o-home2", "home");
    card.leave();
    const outcome: string[] = [];
    fetchOutputMeta("o-home2").catch(() => undefined);
    fetchOutputMeta("o-home").then(
      () => outcome.push("meta"),
      (e: Error) => outcome.push(e.name),
    );
    fetchOutputHistory("o-home", { limit: 30 }).then(
      () => outcome.push("history"),
      (e: Error) => outcome.push(e.name),
    );
    await h.advance(500);
    expect(outcome.sort()).toEqual(["history", "meta"]);
    expect(jointReads()).toEqual([]);
  });
});

it("gives a page that did not ask to join its own request, not a card's joined one still in flight", async () => {
  const card = await dashboardJustRefreshed("shared");
  registerOutputPipeline("o-shared", "shared");
  fetchOutputMeta("o-shared", { join: true }).catch(() => undefined);
  const key = outputHistoryKey("o-shared");
  loadHistory(key, () => fetchOutputHistory("o-shared", { join: true }), true).catch(
    () => undefined,
  );
  const outcome: string[] = [];
  fetchOutputMeta("o-shared").then(
    () => outcome.push("meta"),
    (e: Error) => outcome.push(e.name),
  );
  loadHistory(key, () => fetchOutputHistory("o-shared")).then(
    () => outcome.push("history"),
    (e: Error) => outcome.push(e.name),
  );
  card.leave();
  await h.advance(500);
  expect(outcome.sort()).toEqual(["history", "meta"]);
});

it("still joins the reads a card asks for", async () => {
  await dashboardJustRefreshed("asks");
  fetchOutputMeta("o-asks", { join: true }).catch(() => undefined);
  await h.advance(60);
  expect(jointReads()).toEqual([{ kind: "output", outputId: "o-asks" }]);
});

// HEL-2276: a table card from a finished run to the screen, over the real fan-out, joint read and caches. Only the wire
// is faked: the single routes (`httpClient`), the run stream and `POST /api/run-reads` (`fetch`).

import { type UnknownAction } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { UpdatesDelayedNotice } from "../../../app/dashboardMeta/UpdatesDelayedNotice";
import { httpClient } from "../../../services/httpClient";
import { resetRunReadBatch, type RunRead } from "../../../services/runReadBatch";
import { configureStoreOwning } from "../../../test/configureOwnedStore";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { createRunReadsMock } from "../../../test/runReadsMock";
import { authReducer } from "../../auth/state/authSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { useOutputRetention } from "../hooks/useOutputRetention";
import { usePanelData } from "../hooks/usePanelData";
import { resetOutputFreshness } from "../state/outputFreshness";
import { getOutputId } from "../state/panelNarrowing";
import { panelsReducer } from "../state/panelsSlice";
import { createRunStreamServer } from "../test/runStreamMock";
import type { Panel } from "../types/panel";
import { PanelCardBody } from "./PanelCardBody";

const configureStore = configureStoreOwning("dashboard-1");

jest.mock("../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));

const realFetch = global.fetch;
let stream: ReturnType<typeof createRunStreamServer>;
let joint: ReturnType<typeof createRunReadsMock>;
/** What the backend holds now. */
let rows: Record<string, unknown>[];
let schema: { name: string; type: string }[];
let singles: string[];

const metadata = () => ({
  id: "output-1",
  pipelineId: "pipeline-1",
  ownerId: "someone-else",
  name: "Rows",
  kind: "table",
  config: { fieldMapping: {} },
  schema,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
});
const page = () => ({
  items: rows,
  total: rows.length,
  offset: 0,
  limit: 200,
  materialized: true,
  columns: Object.keys(rows[0] ?? {}),
});

beforeEach(() => {
  jest.useFakeTimers();
  jest.spyOn(Math, "random").mockReturnValue(0);
  rows = [{ revenue: 111 }];
  schema = [{ name: "revenue", type: "integer" }];
  singles = [];
  stream = createRunStreamServer();
  joint = createRunReadsMock();
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream.fetch(url, init),
  ) as unknown as typeof fetch;
  jest.spyOn(httpClient, "get").mockImplementation((url: string) => {
    singles.push(url);
    const data =
      url === "/api/outputs/output-1"
        ? metadata()
        : url === "/api/outputs/output-1/rows"
          ? page()
          : { outputId: "output-1", invalid: false, failedRuleCount: 0 };
    return Promise.resolve({ data });
  });
});

afterEach(() => {
  resetOutputFreshness();
  resetRunReadBatch();
  global.fetch = realFetch;
  jest.restoreAllMocks();
  jest.useRealTimers();
});

const advance = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));

function Card({ panel }: { panel: Panel }) {
  const outputId = getOutputId(panel);
  useOutputRetention(outputId);
  const d = usePanelData(panel);
  return (
    <PanelCardBody
      panel={panel}
      frozen={false}
      outputId={outputId}
      data={d.data}
      rawRows={d.rawRows}
      headers={d.headers}
      isLoading={d.isLoading}
      error={d.error}
      errorKind={d.errorKind}
      noData={d.noData}
      neverMaterialized={d.neverMaterialized}
      rowsTruncated={d.rowsTruncated}
      refresh={d.refresh}
      runRefresh={d.queueRefresh}
    />
  );
}

/** The card, loaded and with its run stream accepted. */
async function openCard() {
  const panel = makeOutputPanel({ id: "panel-run", title: "Revenue" });
  const seed = panelsReducer(undefined, { type: "@@INIT" } as UnknownAction);
  const store = configureStore({
    reducer: { panels: panelsReducer, toasts: toastsReducer, auth: authReducer } as never,
    preloadedState: {
      panels: { ...seed, items: [panel] },
      toasts: { items: [] },
      auth: authReducer(undefined, { type: "@@INIT" } as UnknownAction),
    } as never,
  });
  const view = render(
    <MemoryRouter>
      <Provider store={store}>
        <Card panel={panel} />
        <UpdatesDelayedNotice />
      </Provider>
    </MemoryRouter>,
  );
  await advance(200);
  await act(async () => stream.lastStream().accept());
  await advance(0);
  return view;
}

let runs = 0;
async function run() {
  runs += 1;
  stream.record("pipeline-1", `run-${runs}`);
  stream.lastStream().push("pipeline-1", "succeeded", `run-${runs}`);
  await advance(0);
}

const line = (read: RunRead): [number, unknown] =>
  read.kind === "rows" ? [200, page()] : [200, metadata()];

/** Answers the newest joint request from what the backend holds now. */
async function answer() {
  const request = joint.requests[joint.requests.length - 1];
  request.answer(request.reads.map((read, i) => [i, ...line(read)]));
  await advance(0);
}

/** Every metadata read so far, single or joined (a repeated refused batch counts once). */
const metadataReads = () =>
  singles.filter((url) => url === "/api/outputs/output-1").length +
  joint.requests.flatMap((r) => r.reads).filter((r) => r.kind === "output").length;

const cell = (text: string) => screen.queryByRole("cell", { name: text });

describe("a table card after a finished run", () => {
  it("reads its rows in one joint request and shows them", async () => {
    await openCard();
    expect(cell("111")).toBeInTheDocument();
    const before = singles.length;
    rows = [{ revenue: 222 }];
    await run();
    await advance(100);
    expect(joint.requests.map((r) => r.reads.map((read) => read.kind))).toEqual([["rows"]]);
    await answer();
    expect(cell("222")).toBeInTheDocument();
    expect(singles).toHaveLength(before);
  });

  it("keeps its rows with no error while the cap is reached, says so, and shows the new rows after", async () => {
    await openCard();
    rows = [{ revenue: 222 }];
    await run();
    await advance(100);
    joint.requests[0].refuse(429, 5);
    await advance(3_000);
    expect(cell("111")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.getByText("Updates delayed")).toHaveAttribute("role", "status");
    expect(screen.queryByText(/Revenue updated/)).not.toBeInTheDocument();

    await advance(2_000);
    expect(joint.requests).toHaveLength(2);
    await answer();
    expect(cell("222")).toBeInTheDocument();
    expect(screen.queryByText("Updates delayed")).not.toBeInTheDocument();
    expect(screen.getByText("Revenue updated (refresh 1).")).toBeInTheDocument();
  });

  it("does not pile up requests while the cap is held for 12 s and runs go on, then shows the newest rows", async () => {
    await openCard();
    await run();
    await advance(100);
    joint.requests[0].refuse(429, 4);
    for (let second = 1; second <= 12; second++) {
      if (second % 3 === 0) {
        rows = [{ revenue: 1000 + second }];
        await run();
      }
      await advance(1_000);
      if (second === 4 || second === 8) joint.requests[joint.requests.length - 1].refuse(429, 4);
    }
    // One request and one repeat per Retry-After; nothing for the runs that went on.
    expect(joint.requests).toHaveLength(4);
    await answer();
    expect(cell("1012")).toBeInTheDocument();
    // The runs that waited are read in one more refresh.
    await advance(100);
    expect(joint.requests).toHaveLength(5);
  });

  it("sends nothing more once the user has left while a refresh waits", async () => {
    const view = await openCard();
    await run();
    await advance(100);
    joint.requests[0].refuse(429, 5);
    await advance(100);
    view.unmount();
    await advance(60_000);
    expect(joint.requests).toHaveLength(1);
  });

  it("reads the Output's metadata at most twice in a minute of runs every 5 s", async () => {
    await openCard();
    const loaded = metadataReads();
    for (let second = 5; second <= 60; second += 5) {
      rows = [{ revenue: second }];
      await run();
      await advance(100);
      await answer();
      await advance(4_900);
    }
    expect(metadataReads() - loaded).toBeLessThanOrEqual(2);
  });
});

describe("a run that changes an Output's columns (D12)", () => {
  const sortButton = (column: string) =>
    within(screen.getByRole("columnheader", { name: new RegExp(column) })).queryByRole("button", {
      name: column,
    });

  async function refreshWith(next: Record<string, unknown>[]) {
    rows = next;
    await run();
    await advance(100);
    await answer();
    await advance(100);
    // The metadata re-read, if there is one, is the joint request after the rows one.
    const last = joint.requests[joint.requests.length - 1];
    if (last.reads.some((r) => r.kind === "output")) await answer();
    await advance(2_000);
  }

  it.each([
    [
      "added",
      [
        { name: "revenue", type: "integer" },
        { name: "region", type: "string" },
      ],
      [{ revenue: 222, region: "north" }],
      "region",
    ],
    ["renamed", [{ name: "income", type: "integer" }], [{ income: 222 }], "income"],
  ])(
    "re-reads the metadata at once for a column %s, and the open card uses it",
    async (_how, nextSchema, nextRows, column) => {
      await openCard();
      const before = metadataReads();
      schema = nextSchema;
      await refreshWith(nextRows);
      expect(metadataReads()).toBe(before + 1);
      // The sort control comes from the schema: only the new metadata gives the new column one.
      expect(sortButton(column)).toBeInTheDocument();
    },
  );

  it("re-reads for a dropped column and keeps the reader's own sort", async () => {
    schema = [
      { name: "revenue", type: "integer" },
      { name: "region", type: "string" },
    ];
    rows = [{ revenue: 111, region: "north" }];
    await openCard();
    fireEvent.click(sortButton("revenue")!);
    await advance(2_000);
    if (joint.requests.length > 0) await answer();
    const before = metadataReads();
    schema = [{ name: "revenue", type: "integer" }];
    await refreshWith([{ revenue: 222 }]);
    expect(metadataReads()).toBe(before + 1);
    expect(screen.queryByRole("columnheader", { name: /region/ })).not.toBeInTheDocument();
    expect(screen.getByRole("columnheader", { name: /revenue/ })).toHaveAttribute(
      "aria-sort",
      "ascending",
    );
  });

  it("does not re-read at every run for a column that only comes and goes (sparse JSON)", async () => {
    schema = [
      { name: "revenue", type: "integer" },
      { name: "note", type: "string" },
    ];
    rows = [{ revenue: 1, note: "a" }];
    await openCard();
    const before = metadataReads();
    for (let i = 0; i < 4; i++) {
      await refreshWith(i % 2 === 0 ? [{ revenue: 2 }] : [{ revenue: 3, note: "b" }]);
    }
    expect(metadataReads()).toBe(before + 1);
    // Likewise a key the schema never names.
    for (let i = 0; i < 4; i++) {
      await refreshWith(i % 2 === 0 ? [{ revenue: 4, extra: 1 }] : [{ revenue: 5 }]);
    }
    expect(metadataReads()).toBe(before + 2);
  });
});

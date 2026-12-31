// HEL-2258: what a run does to an open table card. It shows no busy state, and the rows the reader loaded stay loaded,
// all from one saved table. Real card, hooks, store, fan-out and joint read; only the wire is faked.

import { type UnknownAction } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { httpClient } from "../../../services/httpClient";
import { resetRunReadBatch, type RunRead } from "../../../services/runReadBatch";
import { configureStoreOwning } from "../../../test/configureOwnedStore";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { createRunReadsMock } from "../../../test/runReadsMock";
import { authReducer } from "../../auth/state/authSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { resetOutputFreshness } from "../state/outputFreshness";
import { panelsReducer } from "../state/panelsSlice";
import { createRunStreamServer } from "../test/runStreamMock";
import { PanelCard } from "./PanelCard";

const configureStore = configureStoreOwning("dashboard-1");

jest.mock("../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));

const realFetch = global.fetch;
let stream: ReturnType<typeof createRunStreamServer>;
let joint: ReturnType<typeof createRunReadsMock>;
/** What the backend holds now: `total` rows, all written by run `saved`. */
let total: number;
let saved: number;
/** Every single rows read the page sent, as `offset:limit`. */
let singles: string[];

function page(offset: number, limit: number) {
  const count = Math.max(0, Math.min(limit, total - offset));
  return {
    items: Array.from({ length: count }, (_, i) => ({ name: `r${offset + i}`, run: saved })),
    total,
    offset,
    limit,
    materialized: true,
    columns: ["name", "run"],
    version: `v${saved}`,
  };
}

const metadata = {
  id: "output-1",
  pipelineId: "pipeline-1",
  ownerId: "u1",
  name: "Rows",
  kind: "table",
  config: { fieldMapping: {} },
  schema: [
    { name: "name", type: "string" },
    { name: "run", type: "integer" },
  ],
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
};

beforeEach(() => {
  jest.useFakeTimers();
  total = 500;
  saved = 1;
  singles = [];
  stream = createRunStreamServer();
  joint = createRunReadsMock();
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream.fetch(url, init),
  ) as unknown as typeof fetch;
  jest.spyOn(httpClient, "get").mockImplementation((url: string, config?: unknown) => {
    if (url === "/api/outputs/output-1/rows") {
      const { offset, limit } = (config as { params: { offset: number; limit: number } }).params;
      singles.push(`${offset}:${limit}`);
      return Promise.resolve({ data: page(offset, limit) });
    }
    const data =
      url === "/api/outputs/output-1"
        ? metadata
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
const noop = () => undefined;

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
  render(
    <MemoryRouter>
      <Provider store={store}>
        <PanelCard
          panel={panel}
          theme="light"
          isDragging={false}
          dashboardId="dashboard-1"
          isEditingTitle={false}
          editingTitle=""
          editingTitleError={null}
          isConfirmingDelete={false}
          onMouseDown={noop}
          onCardClick={noop}
          onStartEdit={noop}
          onTitleChange={noop}
          onTitleKeyDown={noop}
          onTitleBlur={noop}
          onRequestDelete={noop}
          onCancelDelete={noop}
          onDetail={noop}
        />
      </Provider>
    </MemoryRouter>,
  );
  await advance(200);
  await act(async () => stream.lastStream().accept());
  await advance(0);
  // jsdom: the loaded rows, as the store holds them.
  const rows = () =>
    (
      store.getState() as unknown as {
        panels: { paginationState: Record<string, { rows: { name: string; run: number }[] }> };
      }
    ).panels.paginationState[panel.id].rows;
  return { rows };
}

let runs = 0;
/** A run saves new values and ends; the page hears of it and asks for its rows. */
async function run() {
  runs += 1;
  saved += 1;
  stream.record("pipeline-1", `run-${runs}`);
  const sent = joint.requests.length;
  stream.lastStream().push("pipeline-1", "succeeded", `run-${runs}`);
  // Until the joint request goes (at most 2 s between two refreshes); a little time passes either way.
  for (let i = 0; i < 40 && joint.requests.length === sent; i++) await advance(60);
}

const answerFor = (read: RunRead): [number, unknown] =>
  read.kind === "rows" ? [200, page(read.offset, read.limit)] : [200, metadata];

async function answer(lines = answerFor) {
  const request = joint.requests[joint.requests.length - 1];
  request.answer(request.reads.map((read, i) => [i, ...lines(read)]));
  await advance(0);
}

const rowReads = () =>
  joint.requests.flatMap((r) =>
    r.reads.flatMap((read) => (read.kind === "rows" ? [`${read.offset}:${read.limit}`] : [])),
  );

const refreshButton = () => screen.getByRole("button", { name: "Refresh Revenue" });
const loadMoreButton = () => screen.getByRole("button", { name: /Load more|Loading/ });
const spinnerIn = (element: HTMLElement) => element.querySelector(".ui-spinner");

async function loadMore(times: number) {
  for (let i = 0; i < times; i++) {
    fireEvent.click(loadMoreButton());
    await advance(0);
  }
}

describe("a refresh that a run started", () => {
  it("shows nothing busy, keeps the buttons usable and leaves focus where it is", async () => {
    await openCard();
    refreshButton().focus();
    await run();
    expect(joint.requests).toHaveLength(1);
    expect(refreshButton()).toBeEnabled();
    expect(spinnerIn(refreshButton())).toBeNull();
    expect(refreshButton()).toHaveFocus();
    expect(loadMoreButton()).toBeEnabled();
    expect(loadMoreButton()).toHaveTextContent("Load more");
    await answer();
    expect(refreshButton()).toHaveFocus();
  });

  it("shows the spinner once it has taken 1 s, with the button still enabled and focused", async () => {
    await openCard();
    refreshButton().focus();
    await run();
    await advance(800);
    expect(spinnerIn(refreshButton())).toBeNull();
    await advance(200);
    expect(spinnerIn(refreshButton())).not.toBeNull();
    expect(refreshButton()).toBeEnabled();
    expect(refreshButton()).toHaveFocus();
    expect(loadMoreButton()).toHaveTextContent("Load more");
    await answer();
    expect(spinnerIn(refreshButton())).toBeNull();
  });

  it("answers a press made while it is under way with a busy button and another read", async () => {
    await openCard();
    await run();
    fireEvent.click(refreshButton());
    expect(refreshButton()).toBeDisabled();
    expect(spinnerIn(refreshButton())).not.toBeNull();
    const before = singles.length;
    await answer();
    await advance(100);
    expect(singles.length + joint.requests.length).toBeGreaterThan(before + 1);
  });

  it("still shows the spinner and disables the button for a press with nothing under way", async () => {
    await openCard();
    fireEvent.click(refreshButton());
    expect(refreshButton()).toBeDisabled();
    expect(spinnerIn(refreshButton())).not.toBeNull();
    await advance(0);
    expect(refreshButton()).toBeEnabled();
  });
});

describe("the loaded rows", () => {
  it("are read by 'Load more' from where the loaded ones end", async () => {
    const { rows } = await openCard();
    await loadMore(2);
    expect(singles).toEqual(["0:200", "200:50", "250:50"]);
    expect(rows().map((row) => row.name)).toEqual(Array.from({ length: 300 }, (_, i) => `r${i}`));
  });

  it("stay loaded through a run, with the new values, read in pages of 200 in one request", async () => {
    const { rows } = await openCard();
    await loadMore(4);
    await run();
    expect(joint.requests).toHaveLength(1);
    expect(rowReads()).toEqual(["0:200", "200:200"]);
    await answer();
    expect(rows()).toHaveLength(400);
    expect(rows().map((row) => row.name)).toEqual(Array.from({ length: 400 }, (_, i) => `r${i}`));
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([saved]));
  });

  it("are never shown half from one run and half from the next", async () => {
    const { rows } = await openCard();
    await loadMore(4);
    await run();
    const older = saved;
    // The second page is answered after another run saved its rows.
    await answer((read) => {
      if (read.kind === "rows" && read.offset === 200) saved = older + 1;
      return answerFor(read);
    });
    // Nothing of the torn answer is shown; the pages are asked for again, together.
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([1]));
    await advance(100);
    expect(joint.requests).toHaveLength(2);
    await answer();
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([saved]));
    expect(rows()).toHaveLength(400);
  });

  // A table with no version row answers none. Pages without one are one saved table if the totals agree.
  const unnamed = (read: RunRead): [number, unknown] => {
    const [status, body] = answerFor(read);
    return [status, { ...(body as object), version: undefined }];
  };

  it("are read once and shown when no page carries a version", async () => {
    const { rows } = await openCard();
    await loadMore(4);
    await run();
    await answer(unnamed);
    await advance(100);
    expect(joint.requests).toHaveLength(1);
    expect(rows()).toHaveLength(400);
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([saved]));
  });

  it("are not mixed when a write gives the table a version between two pages", async () => {
    const { rows } = await openCard();
    await loadMore(4);
    await run();
    await answer((read) =>
      read.kind === "rows" && read.offset === 0 ? unnamed(read) : ((saved += 1), answerFor(read)),
    );
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([1]));
    await advance(100);
    await answer();
    expect(joint.requests).toHaveLength(2);
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([saved]));
    expect(rows()).toHaveLength(400);
  });

  it("keep what is shown when the pages never agree", async () => {
    const { rows } = await openCard();
    await loadMore(1);
    const shown = rows().map((row) => row.run);
    await run();
    let version = 100;
    const torn = (read: RunRead): [number, unknown] => {
      version += 1;
      saved = version;
      return answerFor(read);
    };
    for (let attempt = 1; attempt <= 3; attempt++) {
      expect(joint.requests).toHaveLength(attempt);
      await answer(torn);
      await advance(100);
    }
    // Three tries, then it stops asking.
    expect(joint.requests).toHaveLength(3);
    expect(rows().map((row) => row.run)).toEqual(shown);
    expect(refreshButton()).toBeEnabled();
  });

  it("are read again from the start by 'Load more' when a run changed them since", async () => {
    const { rows } = await openCard();
    saved += 1;
    await loadMore(1);
    expect(rows()).toHaveLength(250);
    expect(new Set(rows().map((row) => row.run))).toEqual(new Set([saved]));
    expect(rows().map((row) => row.name)).toEqual(Array.from({ length: 250 }, (_, i) => `r${i}`));
  });

  it("above 1,000 go back to the first page", async () => {
    total = 1_200;
    const { rows } = await openCard();
    await loadMore(17);
    expect(rows()).toHaveLength(1_050);
    await run();
    expect(rowReads()).toEqual(["0:200"]);
    await answer();
    expect(rows()).toHaveLength(200);
  });

  it("go back to the first page when the reader sorts", async () => {
    const { rows } = await openCard();
    await loadMore(2);
    fireEvent.click(screen.getByRole("button", { name: "run" }));
    await advance(1_000);
    expect(singles[singles.length - 1]).toBe("0:200");
    expect(rows()).toHaveLength(200);
    await run();
    expect(rowReads()).toEqual(["0:200"]);
  });
});

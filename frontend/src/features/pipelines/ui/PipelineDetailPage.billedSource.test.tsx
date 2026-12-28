// HEL-2288 (design.md D5/D7): the desktop pipeline page over a source billed per read. The real page, store and services run
// under StrictMode against a fake HTTP layer whose log is the request count.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";

import type { Toast } from "../../toasts/state/toastsSlice";
import { updatePipeline } from "../state/pipelinesSlice";
import {
  BQ,
  CSV,
  installFakeApi,
  limitStep,
  outputOn,
  rootOf,
  sampleOf,
  source,
  type FakeApi,
  type FakeOptions,
} from "../test/billedPipelineFakeApi";
import { makeSpineStore, renderSpinePageSettled } from "./pipelineSpineTestKit";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

// Each step waits a fixed 700 ms, so a test with several outlasts jest's 5 s on a slow machine.
jest.setTimeout(30_000);

const LOADED = "GET /api/data-sources/bq/sample?pipelineId=pipe-1&load=true";
const READ = "Read a sample of events";

const oneBilled: FakeOptions = {
  roots: [rootOf("r1", BQ)],
  steps: [limitStep("s1", 10), limitStep("s2", 9, { parentStepId: "s1", rootId: undefined })],
  outputs: [outputOn("o1", "shown", { nodeStepId: "s1" })],
};

export async function open(options: FakeOptions) {
  const api = installFakeApi(options);
  const store = makeSpineStore({
    currentUserId: "u-1",
    pipeline: api.pipeline,
    sources: api.sources,
    outputs: options.outputs ?? [],
  });
  const view = await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
  await quiet();
  return { api, store, view };
}

export const quiet = () => act(() => new Promise((r) => setTimeout(r, 700)));
const rows = () => screen.getByRole("region", { name: /^Rows after step/ });
const output = () => screen.getByRole("region", { name: "Live Output" });
const card = () => screen.getByRole("region", { name: "Source" });
const stepRow = (n: number) => screen.getByRole("button", { name: new RegExp(`^Step ${n}:`) });
const press = async (region: HTMLElement, name = READ) => {
  await act(async () => {
    fireEvent.click(within(region).getByRole("button", { name }));
  });
  await quiet();
};

afterEach(() => jest.clearAllMocks());

describe("a pipeline over a billed source", () => {
  it("reads nothing on open and on step selection, and offers the read in each place", async () => {
    const { api } = await open(oneBilled);
    fireEvent.click(stepRow(2));
    await quiet();

    expect(api.sampleRequests()).toEqual([]);
    expect(api.unaskedReads()).toEqual([]);
    expect(within(card()).getByText("Sample not loaded")).toBeInTheDocument();
    expect(within(card()).getByRole("button", { name: READ })).toBeInTheDocument();
    expect(within(rows()).getByRole("button", { name: READ })).toBeInTheDocument();
    expect(within(rows()).getByText(/bills for every read/)).toBeInTheDocument();
    expect(within(output()).getByRole("button", { name: READ })).toBeInTheDocument();
    // Not an error: no alert, no editor error, no red step row.
    expect(screen.queryAllByRole("alert")).toEqual([]);
    expect(screen.queryByRole("img", { name: /error/i })).toBeNull();
  });

  it("sends one request for one press and shows the sample everywhere, under StrictMode", async () => {
    const { api } = await open(oneBilled);
    await press(rows());

    expect(api.sampleRequests()).toEqual([LOADED]);
    expect(within(rows()).getByRole("cell", { name: "south" })).toBeInTheDocument();
    expect(within(rows()).getByRole("status", { name: "Preview is sample" })).toBeInTheDocument();
    expect(within(rows()).queryByText("live")).toBeNull();
    expect(within(card()).getByText(/^sample · 2 rows/)).toBeInTheDocument();
    await waitFor(() =>
      expect(within(output()).getByRole("cell", { name: "south" })).toBeInTheDocument(),
    );
    expect(
      within(output()).getByText("Rendered from the saved pipeline over the cached sample."),
    ).toBeInTheDocument();

    fireEvent.click(stepRow(2));
    await quiet();
    expect(within(rows()).getByRole("cell", { name: "south" })).toBeInTheDocument();
    expect(api.sampleRequests()).toEqual([LOADED]);
    expect(api.unaskedReads()).toEqual([]);
  });

  it("moves the focus to the region's heading when the pressed button goes away", async () => {
    await open(oneBilled);
    within(rows()).getByRole("button", { name: READ }).focus();
    await press(rows());
    expect(screen.getByRole("heading", { name: "Rows after step 1" })).toHaveFocus();
  });

  it("is busy while reading, and a second press sends nothing", async () => {
    const { api } = await open(oneBilled);
    let answer: (s: ReturnType<typeof sampleOf>) => void = () => {};
    api.samples.bq = new Promise((r) => (answer = r));
    await press(rows());
    const busy = within(rows()).getByRole("button", { name: "Reading events…" });
    expect(busy).toHaveAttribute("aria-disabled", "true");
    fireEvent.click(busy);
    expect(api.sampleRequests()).toEqual([LOADED]);
    await act(async () => answer(sampleOf(["north"])));
  });

  it("shows the server's message after a failure and reads again only on a press", async () => {
    const { api } = await open(oneBilled);
    api.samples.bq = "BigQuery refused the query.";
    await press(rows());
    fireEvent.click(stepRow(2));
    await quiet();

    // Still shown on the other step, and not announced a second time.
    expect(within(rows()).getByText("BigQuery refused the query.")).toBeInTheDocument();
    expect(screen.queryAllByRole("alert")).toEqual([]);
    expect(api.sampleRequests()).toEqual([LOADED]);

    api.samples.bq = sampleOf(["west"]);
    await press(rows());
    expect(api.sampleRequests()).toEqual([LOADED, LOADED]);
    expect(within(rows()).getByRole("cell", { name: "west" })).toBeInTheDocument();
  });

  it("says there is no saved data, not an empty last run, before the first run", async () => {
    await open(oneBilled);

    expect(
      within(output()).getByText("No saved data yet. Run the pipeline to populate it."),
    ).toBeInTheDocument();
    expect(within(output()).queryByText("Showing the last run.")).toBeNull();
    expect(within(output()).queryByText("Rows out")).toBeNull();
    expect(within(output()).queryByRole("table")).toBeNull();
    expect(within(output()).queryByRole("status")).toBeNull();
    expect(within(output()).getByRole("button", { name: READ })).toBeInTheDocument();
  });

  it("keeps the last-run caption when a run saved no rows", async () => {
    await open({ ...oneBilled, materialized: true });

    expect(within(output()).getByText("Showing the last run.")).toBeInTheDocument();
    expect(within(output()).getByText("Rows out")).toBeInTheDocument();
    expect(within(output()).queryByText(/No saved data yet/)).toBeNull();
  });

  it("announces a failed load once, from the button that was pressed", async () => {
    const { api } = await open(oneBilled);
    api.samples.bq = "BigQuery refused the query.";
    await press(rows());

    // All three places show it; only the step table's, which was pressed, is an alert.
    expect(screen.getAllByText("BigQuery refused the query.")).toHaveLength(3);
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(within(rows()).getByRole("alert")).toHaveTextContent("BigQuery refused the query.");

    await press(card());
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(within(card()).getByRole("alert")).toHaveTextContent("BigQuery refused the query.");
  });

  it("keeps the rows while a refresh runs and after it fails", async () => {
    const { api } = await open(oneBilled);
    await press(rows());
    let answer: (s: ReturnType<typeof sampleOf>) => void = () => {};
    api.samples.bq = new Promise((r) => (answer = r));
    await press(card(), "Refresh sample of events");

    expect(api.sampleRequests()).toEqual([LOADED, LOADED]);
    expect(within(rows()).getByRole("cell", { name: "south" })).toBeInTheDocument();
    await act(async () => answer(sampleOf(["west"])));
    await quiet();
    expect(within(rows()).getByRole("cell", { name: "west" })).toBeInTheDocument();

    api.samples.bq = "Quota exceeded.";
    await press(card(), "Refresh sample of events");
    expect(within(rows()).getByRole("cell", { name: "west" })).toBeInTheDocument();
    expect(within(rows()).queryByRole("button", { name: READ })).toBeNull();
  });

  it("keeps the billed ids and the sample through a rename", async () => {
    // A grantee's page: the caller's own sources list does not name the billed source, only the pipeline does.
    const { api, store } = await open({ ...oneBilled, sources: [] });
    await press(rows(), READ);
    await act(async () => {
      await store.dispatch(updatePipeline({ id: "pipe-1", name: "Renamed" }) as never);
    });
    await quiet();

    expect(api.sampleRequests()).toEqual([LOADED]);
    expect(api.unaskedReads()).toEqual([]);
    expect(within(rows()).getByRole("cell", { name: "south" })).toBeInTheDocument();
  });

  it("drops the draft's rows on Discard", async () => {
    const { api } = await open(oneBilled);
    await press(rows());
    fireEvent.change(screen.getByLabelText(/row limit/i), { target: { value: "1" } });
    await quiet();
    expect(within(rows()).queryByRole("cell", { name: "south" })).toBeNull();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    });
    await quiet();

    expect(within(rows()).getByRole("cell", { name: "south" })).toBeInTheDocument();
    expect(within(rows()).getByRole("status", { name: "Preview is sample" })).toBeInTheDocument();
    expect(api.unaskedReads()).toEqual([]);
    expect(api.sampleRequests()).toEqual([LOADED]);
  });

  it("tells a viewer who can load it, with no button and no request", async () => {
    const api = installFakeApi({ ...oneBilled, sources: [], callerRole: "viewer" });
    const store = makeSpineStore({
      currentUserId: "u-2",
      pipeline: api.pipeline,
      sources: [],
      outputs: oneBilled.outputs,
    });
    await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
    await quiet();

    expect(api.sampleRequests()).toEqual([]);
    expect(api.unaskedReads()).toEqual([]);
    expect(screen.queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(
      within(rows()).getByText(/People who can edit this pipeline can load one\./),
    ).toBeInTheDocument();
    expect(within(card()).getByText("Sample not loaded")).toBeInTheDocument();
    expect(within(output()).getByText(/People who can edit this pipeline/)).toBeInTheDocument();
  });

  it("offers nothing where a root that is never sampled sits beside the billed one", async () => {
    const image: ReturnType<typeof source> = source("img", "logo", "image");
    const { api } = await open({
      roots: [rootOf("r1", BQ), rootOf("r2", image)],
      steps: [
        limitStep("s1", 10),
        limitStep("s2", 9, { rootId: "r2" }),
        {
          ...limitStep("s3", 1, { parentStepId: "s1", rootId: undefined }),
          type: "union",
          config: { secondaryInput: { kind: "lane", stepId: "s2" } },
        } as never,
      ],
      sources: [BQ, image],
    });
    fireEvent.click(screen.getByRole("button", { name: /^Step 2: .*(Union|Stack|Append)/i }));
    await quiet();

    expect(within(rows()).getByText("Rows of this step are shown only after a run.")).toBeVisible();
    expect(within(rows()).queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(within(rows()).queryByRole("alert")).toBeNull();
    expect(api.unaskedReads()).toEqual([]);
  });

  it("does not hold up an Output fed only by a CSV for a billed root nobody has asked for", async () => {
    const { api } = await open({
      roots: [rootOf("r1", CSV), rootOf("r2", BQ)],
      steps: [limitStep("s1", 10), limitStep("s2", 9, { rootId: "r2" })],
      outputs: [outputOn("o1", "free", { nodeStepId: "s1" })],
    });

    await waitFor(() =>
      expect(within(output()).getByRole("cell", { name: "east" })).toBeInTheDocument(),
    );
    expect(within(output()).queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(api.sampleRequests()).toEqual(["GET /api/data-sources/csv/sample?pipelineId=pipe-1"]);
  });
});

// The control: what a pipeline with no billed source sends, over the same walk. The expected list was measured on main's page
// code (6c2a8d73f) with this same test.
describe("a pipeline without a billed source (control)", () => {
  // Opening, selecting, the Output editor, a rename, a save and run, its Undo and a new Output.
  it("reads and previews by itself as before, under StrictMode", async () => {
    const { api, store } = await open({
      roots: [rootOf("r1", CSV)],
      steps: oneBilled.steps,
      // Its own Output id: Output rows and histories are cached per id across a test file.
      outputs: [outputOn("free-out", "shown", { nodeStepId: "s1" })],
      billedSourceIds: [],
      sources: [CSV],
    });
    // The run stream a save opens never answers.
    window.fetch = jest.fn(() => new Promise<Response>(() => {}));
    fireEvent.click(stepRow(2));
    await quiet();
    fireEvent.click(stepRow(1));
    await quiet();
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Open shown output" }));
    });
    await quiet();
    const press = async (name: string) => {
      await act(async () => {
        fireEvent.click(screen.getByRole("button", { name }));
      });
      await quiet();
    };
    await press("Cancel");
    await act(async () => {
      await store.dispatch(updatePipeline({ id: "pipe-1", name: "Renamed" }) as never);
    });
    await quiet();
    fireEvent.change(screen.getByLabelText(/row limit/i), { target: { value: "50" } });
    await quiet();
    await press("Save and run");
    const saved = (store.getState() as { toasts: { items: Toast[] } }).toasts.items;
    await act(async () => saved.find((t) => t.message === "Saved.")?.action?.onClick());
    await quiet();
    await press("New output");
    fireEvent.change(document.querySelector("#output-name") as HTMLElement, {
      target: { value: "added" },
    });
    await press("Save");

    const counts: Record<string, number> = {};
    for (const line of [...api.sent].sort()) counts[line] = (counts[line] ?? 0) + 1;
    expect(counts).toEqual(FREE_REQUESTS);
  });
});

const FREE_REQUESTS: Record<string, number> = {
  "GET /api/data-sources/csv/sample?pipelineId=pipe-1": 1,
  "GET /api/outputs/free-out/history": 4,
  "GET /api/outputs/free-out/panels": 2,
  "GET /api/outputs/free-out/rows": 2,
  "GET /api/pipelines/pipe-1": 3,
  "GET /api/pipelines/pipe-1/analyze": 1,
  "GET /api/pipelines/pipe-1/capabilities": 4,
  "GET /api/pipelines/pipe-1/outputs": 1,
  "GET /api/pipelines/pipe-1/run-history": 1,
  "GET /api/pipelines/pipe-1/schedule": 1,
  "GET /api/pipelines/pipe-1/steps": 1,
  "GET /api/pipelines/pipe-1/steps/__root__/preview": 1,
  "GET /api/pipelines/pipe-1/steps/s1/preview": 2,
  "GET /api/pipelines/pipe-1/steps/s2/preview": 1,
  "GET /api/pipelines/pipe-1?definition=true": 2,
  "PATCH /api/pipelines/pipe-1": 1,
  "POST /api/patch-sets/app-1/undo": 1,
  "POST /api/pipelines/pipe-1/draft/save": 1,
  "POST /api/pipelines/pipe-1/outputs": 1,
  "POST /api/pipelines/pipe-1/preview": 3,
};

export type { FakeApi };

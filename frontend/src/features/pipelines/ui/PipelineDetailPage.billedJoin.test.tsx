// HEL-2288 (design.md D5/D6/D7): billed joined sources, second roots, drafts that add a billed read, and the Output editor.
// The real page, store and services run under StrictMode against a fake HTTP layer whose log is the request count.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";

import { postDraftPreview } from "../services/draftPreviewClient";
import {
  BQ,
  CSV,
  installFakeApi,
  joinStep,
  limitStep,
  outputOn,
  rootOf,
  sampleOf,
  source,
  type FakeOptions,
} from "../test/billedPipelineFakeApi";
import { makeSpineStore, renderSpinePageSettled } from "./pipelineSpineTestKit";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
jest.mock("../services/draftPreviewClient", () => ({
  ...jest.requireActual("../services/draftPreviewClient"),
  postDraftPreview: jest.fn(),
}));

// Each step waits a fixed 700 ms, so a test with several outlasts jest's 5 s on a slow machine.
jest.setTimeout(30_000);

const FREE_CSV = "GET /api/data-sources/csv/sample?pipelineId=pipe-1";
const LOADED = "GET /api/data-sources/bq/sample?pipelineId=pipe-1&load=true";

const DATASET = source("ds", "targets", "dataset");

async function open(options: FakeOptions, samples: Record<string, unknown> = {}) {
  const api = installFakeApi(options);
  const store = makeSpineStore({
    currentUserId: "u-1",
    pipeline: api.pipeline,
    sources: api.sources,
    outputs: options.outputs ?? [],
    samples: samples as never,
  });
  await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
  await quiet();
  return { api, store };
}

const quiet = () => act(() => new Promise((r) => setTimeout(r, 700)));
const rows = () => screen.getByRole("region", { name: /^Rows after step/ });
const output = () => screen.getByRole("region", { name: "Live Output" });
const stepRow = (n: number) => screen.getByRole("button", { name: new RegExp(`^Step ${n}:`) });
const click = async (element: HTMLElement) => {
  await act(async () => {
    fireEvent.click(element);
  });
  await quiet();
};
const choose = async (combobox: string, option: RegExp) => {
  await click(screen.getByRole("combobox", { name: combobox }));
  await click(screen.getByRole("option", { name: option }));
};

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});
afterEach(() => jest.clearAllMocks());

/** A CSV root, a limit, then a join of the billed source. */
const billedJoin: FakeOptions = {
  roots: [rootOf("r1", CSV)],
  steps: [limitStep("s1", 10), joinStep("j", BQ.id, { parentStepId: "s1", rootId: undefined })],
  outputs: [outputOn("o1", "joined", { nodeStepId: "j" })],
};

describe("a billed joined source", () => {
  it("leaves the steps before the join alone and offers the read at the join", async () => {
    const { api } = await open(billedJoin);
    await click(stepRow(2));

    expect(api.sampleRequests()).toEqual([FREE_CSV]);
    expect(
      within(rows()).getByRole("button", { name: "Read a sample of events" }),
    ).toBeInTheDocument();
    expect(
      within(rows()).getByText(/If the joined source has more than 1,000 rows/),
    ).toBeInTheDocument();
    // The joined source has no card: its line is here, and reads "not loaded", not "unavailable".
    const line = within(rows()).getByRole("listitem");
    expect(line).toHaveTextContent("events");
    expect(line).toHaveTextContent("Sample not loaded");
  });

  it("shows the joined rows, with the sample's age and a refresh, after one read", async () => {
    const { api } = await open(billedJoin);
    await click(stepRow(2));
    await click(within(rows()).getByRole("button", { name: "Read a sample of events" }));

    expect(api.sampleRequests()).toEqual([FREE_CSV, LOADED]);
    expect(within(rows()).getByRole("cell", { name: "east" })).toBeInTheDocument();
    const line = within(rows()).getByRole("listitem");
    expect(line).toHaveTextContent(/fetched/);
    await click(within(line).getByRole("button", { name: "Refresh sample of events" }));
    expect(api.sampleRequests()).toEqual([FREE_CSV, LOADED, LOADED]);
  });

  it("says after its read that a joined source over 1,000 rows needs a run", async () => {
    const { api } = await open({ ...billedJoin, materialized: true });
    api.samples.bq = sampleOf(["north"], { truncated: true, sourceRowCount: 5000 });
    await click(stepRow(2));
    await click(within(rows()).getByRole("button", { name: "Read a sample of events" }));

    expect(within(rows()).getByText(/events has more than 1,000 rows/)).toBeInTheDocument();
    expect(within(rows()).queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(within(output()).getByText(/events has more than 1,000 rows/)).toBeInTheDocument();
    expect(within(output()).getByText("Showing the last run.")).toBeInTheDocument();
    // The step before the join is not billed: it is previewed by the server as before, the join never is.
    await click(stepRow(1));
    expect(api.sent.filter((l) => l.includes("/steps/j/preview"))).toEqual([]);
    expect(api.sampleRequests()).toEqual([FREE_CSV, LOADED]);
  });

  it("still says why on a joined Output that no run has saved rows for", async () => {
    const { api } = await open({
      ...billedJoin,
      outputs: [outputOn("unsaved", "joined", { nodeStepId: "j" })],
    });
    api.samples.bq = sampleOf(["north"], { truncated: true, sourceRowCount: 5000 });
    await click(stepRow(2));
    await click(within(rows()).getByRole("button", { name: "Read a sample of events" }));

    expect(within(output()).getByText(/No saved data yet/)).toBeInTheDocument();
    expect(within(output()).getByText(/events has more than 1,000 rows/)).toBeInTheDocument();
    expect(within(output()).queryByText("Showing the last run.")).toBeNull();
  });

  it("offers no read where a free joined source is already too large", async () => {
    const options: FakeOptions = {
      roots: [rootOf("r1", BQ)],
      steps: [joinStep("j", CSV.id)],
    };
    const api = installFakeApi(options);
    api.samples.csv = sampleOf(["north"], { truncated: true, sourceRowCount: 12000 });
    await renderSpinePageSettled(
      makeSpineStore({
        currentUserId: "u-1",
        pipeline: api.pipeline,
        sources: api.sources,
        outputs: [],
      }),
      "/pipelines/pipe-1",
      true,
    );
    await quiet();

    expect(within(rows()).getByText(/regions has more than 1,000 rows/)).toBeInTheDocument();
    expect(within(rows()).queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(api.sampleRequests()).toEqual([FREE_CSV]);
  });

  it("captures a joined dataset again on each page open, keeping the rows until it answers", async () => {
    const options: FakeOptions = {
      roots: [rootOf("r1", BQ)],
      steps: [joinStep("j", DATASET.id)],
      sources: [BQ, DATASET],
    };
    // An earlier visit left both samples in the store.
    const earlier = { bq: sampleOf(["north"]), ds: sampleOf(["north"]) };
    const api = installFakeApi(options);
    api.samples.ds = new Promise(() => {});
    const store = makeSpineStore({
      currentUserId: "u-1",
      pipeline: api.pipeline,
      sources: api.sources,
      outputs: [],
      samples: earlier,
    });
    await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
    await quiet();

    expect(api.sampleRequests()).toEqual(["GET /api/data-sources/ds/sample?pipelineId=pipe-1"]);
    expect(within(rows()).getByRole("cell", { name: "north" })).toBeInTheDocument();
  });
});

describe("a free joined source beside a billed root", () => {
  const WEST = source("csv2", "zones", "csv");
  const serverError = (message: string) => ({
    isAxiosError: true,
    response: { status: 502, data: { message } },
  });

  it("offers nothing and tells the owner nothing about viewers while a free source is still being read", async () => {
    const options: FakeOptions = {
      roots: [rootOf("r1", BQ)],
      steps: [joinStep("j", CSV.id), joinStep("k", WEST.id, { parentStepId: "j" })],
      outputs: [outputOn("o1", "joined", { nodeStepId: "k" })],
      sources: [BQ, CSV, WEST],
    };
    const api = installFakeApi(options);
    api.samples.csv = "The file could not be read.";
    api.samples.csv2 = new Promise(() => {});
    const store = makeSpineStore({
      currentUserId: "u-1",
      pipeline: api.pipeline,
      sources: api.sources,
      outputs: options.outputs ?? [],
    });
    await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
    await quiet();
    await click(stepRow(2));

    expect(screen.queryByText(/People who can edit/)).toBeNull();
    expect(screen.queryByText(/could not be read\.\s*People/)).toBeNull();
    expect(within(rows()).queryByText(/The sample of/)).toBeNull();
    expect(within(rows()).queryByRole("button", { name: /^Read/ })).toBeNull();
    expect(within(output()).queryByText(/Sample unavailable/)).toBeNull();
  });

  it("keeps the pressed button while the free source is read again, and announces a second failure", async () => {
    const options: FakeOptions = {
      roots: [rootOf("r1", BQ)],
      steps: [joinStep("j", CSV.id)],
    };
    const api = installFakeApi(options);
    api.samples.csv = "The file could not be read.";
    const store = makeSpineStore({
      currentUserId: "u-1",
      pipeline: api.pipeline,
      sources: api.sources,
      outputs: [],
      samples: { bq: sampleOf(["north"]) },
    });
    await renderSpinePageSettled(store, "/pipelines/pipe-1", true);
    await quiet();

    let fail: (reason: unknown) => void = () => {};
    api.samples.csv = new Promise((_, reject) => (fail = reject));
    const button = within(rows()).getByRole("button", { name: "Read a sample of regions" });
    button.focus();
    await click(button);

    expect(button).toBeInTheDocument();
    expect(button).toHaveTextContent("Reading regions…");
    expect(button).toHaveAttribute("aria-disabled", "true");
    expect(button).toHaveFocus();

    await act(async () => fail(serverError("Still unreadable.")));
    await quiet();
    expect(within(rows()).getByRole("alert")).toHaveTextContent("Still unreadable.");
    expect(button).toHaveFocus();
    expect(api.unaskedReads()).toEqual([]);
  });
});

describe("a draft that adds a billed read", () => {
  it("offers the read when a join is pointed at a billed source, and reads nothing", async () => {
    const { api } = await open({
      roots: [rootOf("r1", CSV)],
      steps: [joinStep("j", DATASET.id)],
      sources: [CSV, DATASET, BQ],
      billedSourceIds: [],
    });
    // The saved join reads a dataset, so it was previewed by the server; nothing more may be.
    const before = api.sent.filter((l) => l.includes("/preview")).length;
    await choose("Right source", /events/);

    expect(
      within(rows()).getByRole("button", { name: "Read a sample of events" }),
    ).toBeInTheDocument();
    expect(api.sampleRequests()).not.toContain(LOADED);
    expect(api.sampleRequests()).not.toContain("GET /api/data-sources/bq/sample?pipelineId=pipe-1");
    expect(api.sent.filter((l) => l.includes("/preview"))).toHaveLength(before);
  });

  it("offers the read on a billed source added as a root, and reads nothing", async () => {
    const { api } = await open({
      roots: [rootOf("r1", CSV)],
      steps: [limitStep("s1", 10)],
      billedSourceIds: [],
    });
    // With a draft open, adding a source is a draft entry.
    fireEvent.change(screen.getByLabelText(/row limit/i), { target: { value: "5" } });
    await quiet();
    await click(screen.getByRole("button", { name: "Add source" }));
    await choose("Data source", /events/);
    await click(within(screen.getByRole("dialog")).getByRole("button", { name: "Add source" }));

    expect(screen.getByRole("button", { name: "Read a sample of events" })).toBeInTheDocument();
    expect(api.sent.filter((l) => l.startsWith("POST /api/pipelines/pipe-1/roots"))).toEqual([]);
    expect(api.sampleRequests()).toEqual([FREE_CSV]);
  });
});

describe("the Output editor", () => {
  const twoRoots: FakeOptions = {
    roots: [rootOf("r1", CSV), rootOf("r2", BQ)],
    steps: [limitStep("s1", 10)],
    outputs: [outputOn("o2", "raw", { rootId: "r2" })],
  };
  const openEditor = () => click(screen.getByRole("button", { name: "Open raw output" }));
  const editor = () => screen.getByRole("dialog");

  it("previews an Output on the second root from that root's sample, with no preview request", async () => {
    const { api } = await open(twoRoots);
    await openEditor();
    await click(within(editor()).getByRole("button", { name: "Read a sample of events" }));

    await waitFor(() =>
      expect(within(editor()).getByRole("cell", { name: "south" })).toBeInTheDocument(),
    );
    expect(within(editor()).queryByRole("cell", { name: "east" })).toBeNull();
    // The free step on the first root is still previewed by the server; no Output preview is asked for.
    expect(api.sent.filter((l) => /^POST .*\/preview/.test(l))).toEqual([]);
    expect(api.sampleRequests()).toEqual([FREE_CSV, LOADED]);
  });

  it("still writes at once on Save without a draft", async () => {
    const { api } = await open(twoRoots);
    await openEditor();
    fireEvent.change(within(editor()).getByLabelText(/name/i), { target: { value: "renamed" } });
    await click(within(editor()).getByRole("button", { name: "Save" }));

    expect(api.sent).toContain("PATCH /api/outputs/o2");
    expect(screen.queryByRole("button", { name: "Discard draft" })).toBeNull();
    expect(api.sent.filter((l) => /^POST .*\/preview/.test(l))).toEqual([]);
  });
});

describe("a step only the server can evaluate", () => {
  const select: FakeOptions = {
    roots: [rootOf("r1", BQ)],
    steps: [limitStep("s1", 10, { type: "chunkbytokencount" as never, config: {} as never })],
  };

  it("is asked of draft-preview for an editor, only once the sample is loaded", async () => {
    jest.mocked(postDraftPreview).mockRejectedValue(new Error("down"));
    await open(select);
    expect(postDraftPreview).not.toHaveBeenCalled();
    await click(within(rows()).getByRole("button", { name: "Read a sample of events" }));

    expect(postDraftPreview).toHaveBeenCalledTimes(1);
    expect(within(rows()).getByRole("alert")).toHaveTextContent(
      "Preview unavailable. Run the pipeline to see these rows.",
    );
  });
});

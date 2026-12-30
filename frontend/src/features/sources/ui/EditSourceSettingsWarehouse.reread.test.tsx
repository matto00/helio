// HEL-2321 D6a: "Re-read columns" in the edit form of a BigQuery or Snowflake source, through the real panel, form and store.
// Only the network is mocked. The panel reads its source from the store's list, so a list fetched again reaches the open form.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Route, Routes } from "react-router-dom";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { renderWithStore } from "../../../test/renderWithStore";
import { fetchSources, refreshSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { fetchSourceSample } from "../state/sourceSamplesSlice";
import { confirm, openSettings, refusal, save, type } from "../test/editSettingsActions";
import { bqQuery, bqTable, described, references, snowflake } from "../test/warehouseFixtures";
import type { DataSource, SnowflakeSource } from "../types/dataSource";
import { SourceDetailPage } from "./SourceDetailPage";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn(),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  fetchSourceSample: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const patchMock = jest.mocked(patchSourceConfig);
const refreshMock = jest.mocked(refreshSource);
const listMock = jest.mocked(fetchSources);
const other = { ...bqTable, id: "src-other" };
const empty = { ...snowflake, inferredSchema: [] } as SnowflakeSource;
const edited = {
  ...snowflake,
  config: { ...snowflake.config, query: "SELECT 99" },
} as SnowflakeSource;

function Page({ id }: { id: string }) {
  const source = useAppSelector((s) => s.sources.items.find((item) => item.id === id));
  return source ? <SourceDetailPanel source={source} /> : null;
}

const loaded = (source: DataSource) => ({
  sources: {
    items: [source, other],
    status: "succeeded" as const,
    references: references(source.id),
    referencesStatus: "succeeded" as const,
  },
});

function show(source: DataSource) {
  listMock.mockResolvedValue([source, other]);
  const view = renderWithStore(<Page id={source.id} />, loaded(source));
  openSettings();
  return { ...view, select: (id: string) => view.rerender(<Page id={id} />) };
}

function held<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const rereadButton = () => screen.getByRole("button", { name: /^(Re-read columns|Re-reading…)$/ });
const press = () => fireEvent.click(rereadButton());
const saveButton = () => screen.getByRole("button", { name: /^(Save settings|Saving…)$/ });
const reopen = () => {
  openSettings();
  openSettings();
};

const SF_COST =
  "This reads the source again. It can start your Snowflake warehouse, which uses your credits, at least one minute each time it starts.";
const BQ_QUERY_COST = "This runs the source's query, and Google bills you for it, at most 1 GiB.";
const BQ_TABLE_COST = "This reads the table's description and first rows. It runs no query.";
const UNSAVED = " It uses the saved settings, not your unsaved changes.";
const READ = "The columns were read.";
const kept = (reason: string) => `The old columns stay. The source could not be read: ${reason}`;

beforeEach(() => {
  jest.clearAllMocks();
  patchMock.mockReset();
  refreshMock.mockReset();
  listMock.mockReset();
});

describe.each([
  ["a Snowflake source", snowflake, SF_COST],
  ["a BigQuery query source", bqQuery, BQ_QUERY_COST],
  ["a BigQuery table source", bqTable, BQ_TABLE_COST],
])("Re-read columns on %s", (_, source, cost) => {
  it("states the cost first and reads once, only after the confirmation", async () => {
    refreshMock.mockResolvedValue(source);
    const { store } = show(source);
    // A sample already loaded for the pipeline editor: a re-read changes no setting, so it stays.
    act(() => void store.dispatch(fetchSourceSample.pending("r1", { sourceId: source.id })));
    press();
    expect(screen.getByText(cost)).toBeInTheDocument();
    expect(refreshMock).not.toHaveBeenCalled();
    press();
    expect(await screen.findByText(READ)).toHaveAttribute("role", "status");
    expect(refreshMock.mock.calls).toEqual([[source.id, source.type]]);
    expect(patchMock).not.toHaveBeenCalled();
    expect(listMock).toHaveBeenCalled();
    expect(rereadButton()).toHaveFocus();
    expect(Object.keys(store.getState().sourceSamples.entries)).toEqual([source.id]);
  });
});

describe("the confirmation", () => {
  it("sends nothing on Back to editing and keeps what was typed", () => {
    show(snowflake);
    type("Query", "SELECT 9");
    press();
    expect(screen.getByText(SF_COST + UNSAVED)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to editing" }));
    expect(screen.getByLabelText("Query")).toHaveValue("SELECT 9");
    expect(refreshMock).not.toHaveBeenCalled();
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("does not call a value typed back to the stored one unsaved", () => {
    show(snowflake);
    type("Query", "SELECT 9");
    type("Query", "SELECT 2");
    press();
    expect(screen.getByText(SF_COST)).toBeInTheDocument();
  });

  it("does not call a saved value unsaved after its read failed", async () => {
    const saved = { ...snowflake, config: { ...snowflake.config, query: "SELECT 3" } };
    patchMock.mockResolvedValue({ source: saved });
    refreshMock.mockRejectedValue(refusal("busy"));
    show(snowflake);
    listMock.mockResolvedValue([saved, other]);
    type("Query", "SELECT 3");
    save();
    confirm();
    await screen.findByText("Saved, but the source could not be read: busy");
    press();
    expect(screen.getByText(SF_COST)).toBeInTheDocument();
  });

  it("ignores the second press of a double-click", () => {
    show(snowflake);
    press();
    fireEvent.click(rereadButton(), { detail: 2 });
    expect(refreshMock).not.toHaveBeenCalled();
  });
});

describe("after the read", () => {
  it("shows the query an agent saved meanwhile and keeps what was typed", async () => {
    refreshMock.mockResolvedValue(edited);
    show(snowflake);
    listMock.mockResolvedValue([edited, other]);
    type("Schema", "PUBLIC");
    press();
    press();
    await screen.findByText(READ);
    await waitFor(() => expect(screen.getByLabelText("Query")).toHaveValue("SELECT 99"));
    expect(screen.getByLabelText("Schema")).toHaveValue("PUBLIC");
    expect(patchMock).not.toHaveBeenCalled();
    expect(refreshMock).toHaveBeenCalledTimes(1);
  });

  it("says that no columns were found", async () => {
    refreshMock.mockResolvedValue(empty);
    show(snowflake);
    press();
    press();
    expect(await screen.findByText("No columns were found.")).toBeInTheDocument();
  });

  it("says why a read failed, fetches the list again and can be pressed again", async () => {
    refreshMock.mockRejectedValueOnce(refusal("The warehouse was still starting"));
    refreshMock.mockResolvedValue(snowflake);
    show(snowflake);
    press();
    press();
    expect(await screen.findByText(kept("The warehouse was still starting"))).toBeInTheDocument();
    expect(listMock).toHaveBeenCalled();
    press();
    press();
    expect(await screen.findByText(READ)).toBeInTheDocument();
    expect(refreshMock).toHaveBeenCalledTimes(2);
  });

  it("speaks of no old columns on a source that has none", async () => {
    refreshMock.mockRejectedValue(refusal("busy"));
    show(empty);
    press();
    press();
    expect(await screen.findByText("The source could not be read: busy")).toBeInTheDocument();
  });

  it("has words of its own when the server gives no reason", async () => {
    refreshMock.mockRejectedValue(new Error("Network Error"));
    show(snowflake);
    press();
    press();
    expect(
      await screen.findByText("The old columns stay. The source could not be read."),
    ).toBeInTheDocument();
  });

  it("drops the kept outcome once a control changes, or once its form was closed", async () => {
    refreshMock.mockResolvedValue(snowflake);
    show(snowflake);
    press();
    press();
    await screen.findByText(READ);
    type("Schema", "PUBLIC");
    expect(screen.queryByText(READ)).not.toBeInTheDocument();
    press();
    press();
    await screen.findByText(READ);
    reopen();
    expect(screen.queryByText(READ)).not.toBeInTheDocument();
  });
});

describe("one column read at a time", () => {
  it("holds both buttons in a form opened again, which then says how the read ended", async () => {
    const read = held<DataSource>();
    refreshMock.mockReturnValue(read.promise);
    show(snowflake);
    press();
    press();
    reopen();
    expect(rereadButton()).toHaveAttribute("aria-disabled", "true");
    expect(rereadButton()).toHaveTextContent("Re-reading…");
    expect(saveButton()).toBeDisabled();
    press();
    expect(screen.queryByText(SF_COST)).not.toBeInTheDocument();
    await act(async () => read.resolve(snowflake));
    expect(await screen.findByText(READ)).toBeInTheDocument();
    expect(saveButton()).toBeEnabled();
    expect(refreshMock).toHaveBeenCalledTimes(1);
  });

  it("covers a confirmed BigQuery save while its dry run is still out", async () => {
    const reply = held<{ source: DataSource }>();
    patchMock.mockReturnValue(reply.promise);
    show(bqQuery);
    type("Query", "SELECT 3");
    save();
    confirm();
    reopen();
    expect(saveButton()).toHaveTextContent("Saving…");
    expect(saveButton()).toBeDisabled();
    expect(rereadButton()).toHaveAttribute("aria-disabled", "true");
    press();
    expect(screen.queryByText(BQ_QUERY_COST)).not.toBeInTheDocument();
    await act(async () => reply.resolve(described(bqQuery)));
    expect(await screen.findByText(READ)).toBeInTheDocument();
    expect(refreshMock).not.toHaveBeenCalled();
  });

  it("says in a form opened again that a refused save was not saved", async () => {
    const reply = held<{ source: DataSource }>();
    patchMock.mockReturnValue(reply.promise);
    show(snowflake);
    type("Query", "DELETE FROM t");
    save();
    confirm();
    reopen();
    await act(async () => reply.reject(refusal("Only SELECT queries are read")));
    expect(
      await screen.findByText("The settings were not saved: Only SELECT queries are read"),
    ).toBeInTheDocument();
    expect(saveButton()).toBeEnabled();
    expect(refreshMock).not.toHaveBeenCalled();
    expect(listMock).not.toHaveBeenCalled();
  });

  const unavailable = new AxiosError("bad", "ERR_BAD_RESPONSE", undefined, undefined, {
    status: 503,
    data: { message: "Your edit was saved, but the columns could not be read" },
  } as AxiosResponse);
  it.each([
    ["a 5xx", unavailable, "Your edit was saved, but the columns could not be read"],
    [
      "no answer",
      new AxiosError("Network Error", "ERR_NETWORK"),
      "It is not known whether the settings were saved.",
    ],
  ])("says in a form opened again how a save with %s ended", async (_, failure, text) => {
    const reply = held<{ source: DataSource }>();
    patchMock.mockReturnValue(reply.promise);
    show(snowflake);
    // What the server holds now: the save may have gone through, so the list is read again.
    listMock.mockResolvedValue([edited, other]);
    type("Query", "SELECT 99");
    save();
    confirm();
    reopen();
    await act(async () => reply.reject(failure));
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.getByLabelText("Query")).toHaveValue("SELECT 99");
    expect(screen.queryByText(/were not saved/)).not.toBeInTheDocument();
  });

  it("leaves another source's form open when a save ends after its own form is gone", async () => {
    const read = held<DataSource>();
    patchMock.mockResolvedValue({ source: snowflake });
    refreshMock.mockReturnValue(read.promise);
    const view = show(snowflake);
    type("Query", "SELECT 3");
    save();
    confirm();
    await waitFor(() => expect(refreshMock).toHaveBeenCalled());
    view.select(other.id);
    openSettings();
    await act(async () => read.resolve(snowflake));
    expect(screen.getByRole("region", { name: "Edit settings" })).toBeInTheDocument();
    expect(screen.getByLabelText("Table")).toBeInTheDocument();
  });

  it.each([
    ["Refresh source", () => screen.getByRole("button", { name: "Refresh source" })],
    [
      "Re-read columns",
      () => {
        press();
        return rereadButton();
      },
    ],
  ])("holds the other button of a source without columns while %s reads", async (_, start) => {
    const read = held<DataSource>();
    refreshMock.mockReturnValue(read.promise);
    show(empty);
    fireEvent.click(start());
    const affordance = screen.getByRole("button", { name: /^(Refresh source|Refreshing…)$/ });
    expect(affordance).toBeDisabled();
    expect(rereadButton()).toHaveAttribute("aria-disabled", "true");
    fireEvent.click(affordance);
    press();
    expect(screen.queryByText(SF_COST)).not.toBeInTheDocument();
    expect(refreshMock).toHaveBeenCalledTimes(1);
    await act(async () => read.resolve(snowflake));
  });
});

// A lost connection takes the list with it, and the page replaces itself when the list is marked failed.
it.each([
  [
    "a confirmed save",
    () => {
      save();
      confirm();
    },
    "Network Error",
  ],
  [
    "a re-read",
    () => {
      press();
      press();
    },
    "The old columns stay. The source could not be read.",
  ],
])("keeps the page's form and typed query when %s finds no network", async (_, start, message) => {
  const gone = new AxiosError("Network Error", "ERR_NETWORK");
  patchMock.mockRejectedValue(gone);
  refreshMock.mockRejectedValue(gone);
  listMock.mockRejectedValue(gone);
  renderWithStore(
    <Routes>
      <Route path="/sources/:id" element={<SourceDetailPage />} />
    </Routes>,
    loaded(snowflake),
    `/sources/${snowflake.id}`,
  );
  openSettings();
  type("Query", "SELECT a_typed_query");
  start();
  await act(async () => {});
  expect(screen.getByLabelText("Query")).toHaveValue("SELECT a_typed_query");
  expect(screen.getByText(message)).toBeInTheDocument();
});

it("is not offered by the form of another kind", () => {
  show({
    ...snowflake,
    id: "src-sql",
    type: "sql",
    config: { dialect: "postgresql", host: "h", port: 5432, database: "d", user: "u", query: "q" },
  } as unknown as DataSource);
  expect(screen.getByRole("button", { name: "Save settings" })).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: "Re-read columns" })).not.toBeInTheDocument();
});

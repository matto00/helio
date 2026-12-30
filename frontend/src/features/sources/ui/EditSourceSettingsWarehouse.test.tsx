// HEL-2321: editing a saved BigQuery or Snowflake source on the source page, through the real panel, hook, controls and store.
// Only the network is mocked.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchSources, refreshSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import {
  closed,
  confirm,
  openSettings as open,
  refusal,
  save,
  touch,
  type,
} from "../test/editSettingsActions";
import { bqQuery, bqTable, described, references, snowflake } from "../test/warehouseFixtures";
import type { DataSource } from "../types/dataSource";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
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

function show(source: DataSource) {
  return renderWithStore(<SourceDetailPanel source={source} />, {
    sources: { references: references(source.id), referencesStatus: "succeeded" },
  });
}

const saved = (source: DataSource, extra: object = {}) => ({ source, ...extra });

beforeEach(() => {
  jest.clearAllMocks();
  patchMock.mockReset();
  refreshMock.mockReset();
});

const FIXED_HINT =
  "Fixed when the source is created, because they decide where the stored key is used and who pays. To change one, create a new source.";

describe.each([
  [
    "a BigQuery query",
    bqQuery,
    { Query: "SELECT 1", "Row cap": "100" },
    ["my-project", "EU", "sa@my-project.iam.gserviceaccount.com"],
    "Another query reads whatever the stored key can read.",
  ],
  [
    "a BigQuery table",
    bqTable,
    { Table: "events", "Row cap": "" },
    ["my-project", "ds", "sa@my-project.iam.gserviceaccount.com"],
    "Another table is read from the same dataset with the stored key.",
  ],
  [
    "a Snowflake",
    snowflake,
    { Query: "SELECT 2", Database: "SALES", Schema: "", "Row cap": "" },
    ["myorg-account1", "helio_svc", "WH", "READER", "SHA256:abc"],
    "Another query reads whatever the stored key can read.",
  ],
])("editing %s source", (_, source, editable, fixed, reach) => {
  it("prefills the settings and shows the fixed ones with the reason, not as inputs", () => {
    show(source);
    open();
    for (const [label, value] of Object.entries(editable))
      expect(screen.getByLabelText(label)).toHaveValue(value);
    for (const value of fixed) {
      expect(screen.getByText(value)).toBeInTheDocument();
      expect(screen.queryByDisplayValue(value)).not.toBeInTheDocument();
    }
    expect(screen.getByText(FIXED_HINT)).toBeInTheDocument();
    expect(screen.getByText(reach)).toBeInTheDocument();
  });

  it("saves a row cap alone without a confirmation or a refresh", async () => {
    patchMock.mockResolvedValue(saved(source));
    show(source);
    open();
    type("Row cap", "200");
    save();
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith(source.id, { rowCap: 200 }));
    await closed();
    expect(refreshMock).not.toHaveBeenCalled();
  });
});

const BQ_CONFIRM =
  "Changing this finds the source's columns again. BigQuery does not charge for that. 2 pipelines read this source and will use the new settings on the next run.";
const SF_CONFIRM =
  "Changing this re-reads the source and re-detects its column types. This can start your Snowflake warehouse, which uses your credits, at least one minute each time it starts. 2 pipelines read this source and will use the new settings on the next run.";

describe("confirming an edit", () => {
  it.each([
    ["a BigQuery query", bqQuery, "Query", "SELECT 3", { query: "SELECT 3" }],
    ["a BigQuery table", bqTable, "Table", "clicks", { table: "clicks" }],
  ])("sends %s once and asks for no refresh", async (_, source, label, value, patch) => {
    patchMock.mockResolvedValue(described(source));
    show(source);
    open();
    type(label, value);
    save();
    expect(patchMock).not.toHaveBeenCalled();
    expect(screen.getByText(BQ_CONFIRM)).toBeInTheDocument();
    confirm();
    await closed();
    expect(patchMock.mock.calls).toEqual([[source.id, patch]]);
    expect(refreshMock).not.toHaveBeenCalled();
  });

  it("saves a Snowflake edit and then refreshes it once, clearing database with null", async () => {
    const order: string[] = [];
    patchMock.mockImplementation(async () => {
      order.push("patch");
      return saved(snowflake);
    });
    refreshMock.mockImplementation(async () => {
      order.push("refresh");
      return snowflake;
    });
    show(snowflake);
    open();
    type("Query", "SELECT 3");
    type("Database", "");
    type("Schema", "PUBLIC");
    save();
    expect(screen.getByText(SF_CONFIRM)).toBeInTheDocument();
    confirm();
    await closed();
    expect(patchMock).toHaveBeenCalledWith(snowflake.id, {
      query: "SELECT 3",
      database: null,
      schema: "PUBLIC",
    });
    expect(refreshMock.mock.calls).toEqual([[snowflake.id, "snowflake"]]);
    expect(order).toEqual(["patch", "refresh"]);
    // The list is read after the refresh, so the page shows the new columns.
    expect(jest.mocked(fetchSources).mock.invocationCallOrder.at(-1)).toBeGreaterThan(
      refreshMock.mock.invocationCallOrder[0],
    );
  });

  it("sends nothing on Back to editing and keeps what was typed", () => {
    show(snowflake);
    open();
    type("Query", "SELECT 9");
    save();
    fireEvent.click(screen.getByRole("button", { name: "Back to editing" }));
    expect(screen.getByLabelText("Query")).toHaveValue("SELECT 9");
    expect(patchMock).not.toHaveBeenCalled();
    expect(refreshMock).not.toHaveBeenCalled();
  });

  it.each([
    ["Query", bqQuery, "Query is required."],
    ["Table", bqTable, "Table is required."],
  ])("refuses a blank %s before any request", (label, source, message) => {
    show(source);
    open();
    type(label, "  ");
    save();
    expect(screen.getByText(message)).toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
  });
});

const failed = (reason: string) => `Saved, but the source could not be read: ${reason}`;

describe("a column read that fails", () => {
  it("keeps the BigQuery form open, and confirming again sends the same patch again", async () => {
    patchMock.mockResolvedValueOnce(saved(bqQuery, { fetchError: "Server busy" }));
    patchMock.mockResolvedValue(described(bqQuery));
    show(bqQuery);
    open();
    type("Query", "SELECT 3");
    save();
    confirm();
    expect(await screen.findByText(failed("Server busy"))).toBeInTheDocument();
    save();
    confirm();
    await closed();
    expect(patchMock.mock.calls).toEqual([
      [bqQuery.id, { query: "SELECT 3" }],
      [bqQuery.id, { query: "SELECT 3" }],
    ]);
  });

  it("keeps the Snowflake form open when the refresh fails, and repeats both", async () => {
    patchMock.mockResolvedValue(saved(snowflake));
    refreshMock.mockRejectedValueOnce(refusal("The warehouse was still starting"));
    refreshMock.mockResolvedValue(snowflake);
    show(snowflake);
    open();
    type("Query", "SELECT 3");
    save();
    confirm();
    expect(await screen.findByText(failed("The warehouse was still starting"))).toBeInTheDocument();
    expect(screen.getByLabelText("Query")).toHaveValue("SELECT 3");
    save();
    confirm();
    await closed();
    expect(patchMock).toHaveBeenCalledTimes(2);
    expect(refreshMock).toHaveBeenCalledTimes(2);
  });

  it("shows BigQuery's answer without columns as the server words it", async () => {
    const text = "BigQuery did not return the columns. Saving again does not help";
    patchMock.mockResolvedValue(saved(bqQuery, { fetchError: text }));
    show(bqQuery);
    open();
    type("Query", "SELECT 3");
    save();
    confirm();
    expect(await screen.findByText(failed(text))).toBeInTheDocument();
  });
});

/** The stale-columns ways out (design D6a): the form is opened again with nothing changed. */
describe("reading the columns again from a reopened form", () => {
  it.each([
    ["a Snowflake source edited over the API", snowflake, "Query", { query: "SELECT 2" }, 1],
    ["a Snowflake source by its database", snowflake, "Database", { database: "SALES" }, 1],
    ["a BigQuery source", bqQuery, "Query", { query: "SELECT 1" }, 0],
  ])("works for %s", async (_, source, label, patch, refreshes) => {
    patchMock.mockResolvedValue(source === bqQuery ? described(bqQuery) : saved(source));
    refreshMock.mockResolvedValue(source);
    show(source);
    open();
    save();
    await closed();
    expect(patchMock).not.toHaveBeenCalled();
    open();
    touch(label);
    save();
    confirm();
    await closed();
    expect(patchMock.mock.calls).toEqual([[source.id, patch]]);
    expect(refreshMock).toHaveBeenCalledTimes(refreshes);
  });

  it("works after a failed Snowflake refresh and Close", async () => {
    patchMock.mockResolvedValue(saved(snowflake));
    refreshMock.mockRejectedValueOnce(refusal("busy"));
    refreshMock.mockResolvedValue(snowflake);
    show(snowflake);
    open();
    touch("Query");
    save();
    confirm();
    await screen.findByText(failed("busy"));
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    open();
    touch("Query");
    save();
    confirm();
    await closed();
    expect(refreshMock).toHaveBeenCalledTimes(2);
  });
});

// HEL-2286: the schema editor shows a failed load, and does not take an unknown row count for an empty dataset.
import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchDatasetRowsPage } from "../state/datasetRowsSlice";
import {
  appendSourceRows,
  fetchDatasetSchema,
  fetchSourceRows,
  updateDatasetSchema,
} from "../services/dataSourceService";
import { EMPTY_TEXT, deferred, httpError, page, row } from "../test/datasetRowsFixtures";
import type { DatasetSchemaResponse, RowListResponse } from "../types/dataSource";
import { DatasetRowGrid } from "./DatasetRowGrid";
import { DatasetSchemaEditor } from "./DatasetSchemaEditor";

jest.mock("../services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchSourceRows: jest.fn(),
  updateDatasetSchema: jest.fn(),
  patchSourceRow: jest.fn(),
  deleteSourceRow: jest.fn(),
  appendSourceRows: jest.fn(),
}));

const schemaMock = jest.mocked(fetchDatasetSchema);
const rowsMock = jest.mocked(fetchSourceRows);
const updateMock = jest.mocked(updateDatasetSchema);

const schema: DatasetSchemaResponse = {
  fields: [
    { name: "name", type: "string", required: false },
    { name: "note", type: "string", required: false },
  ],
};

const UNKNOWN = `This will permanently delete "note"'s data from every row. The number of rows isn't known.`;

const renderBoth = () =>
  renderWithStore(
    <>
      <DatasetRowGrid sourceId="src-1" />
      <DatasetSchemaEditor sourceId="src-1" />
    </>,
  );

const removeNote = () => fireEvent.click(screen.getByRole("button", { name: "Remove field 2" }));

beforeEach(() => {
  jest.clearAllMocks();
  rowsMock.mockReset();
  schemaMock.mockResolvedValue(schema);
});

describe("DatasetSchemaEditor: a failed load", () => {
  it("shows an error with Retry instead of loading for good, and Retry shows the fields", async () => {
    schemaMock.mockRejectedValueOnce(httpError(500));
    renderWithStore(<DatasetSchemaEditor sourceId="src-1" />);

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load this dataset's schema.",
    );
    expect(screen.queryByText("Loading schema…")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Retry" }));

    expect(await screen.findByDisplayValue("note")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("button", { name: "+ Add field" })).toHaveFocus());
  });

  it("asks before a field is removed when the rows couldn't be loaded", async () => {
    rowsMock.mockRejectedValue(httpError(500));
    renderBoth();
    await screen.findByDisplayValue("note");
    await screen.findByText("Failed to load this dataset's rows.");

    removeNote();

    expect(screen.getByText(UNKNOWN)).toBeInTheDocument();
    expect(screen.getByDisplayValue("note")).toBeInTheDocument();
    expect(updateMock).not.toHaveBeenCalled();
  });

  it("asks before a field is removed after a saved row could not be reloaded", async () => {
    rowsMock.mockResolvedValueOnce(page([]));
    rowsMock.mockRejectedValueOnce(httpError(500));
    jest.mocked(appendSourceRows).mockResolvedValue({} as never);
    renderBoth();
    await screen.findByText(EMPTY_TEXT);
    await screen.findByDisplayValue("note");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    fireEvent.click(screen.getByRole("button", { name: "Save row" }));
    await screen.findByText("The row was added, but the rows couldn't be reloaded.");

    removeNote();

    expect(screen.getByText(UNKNOWN)).toBeInTheDocument();
  });

  /** An empty dataset with both sections loaded; the next `page` answers are the caller's to arrange. */
  async function renderEmptyDataset() {
    rowsMock.mockResolvedValueOnce(page([]));
    jest.mocked(appendSourceRows).mockResolvedValue({} as never);
    const rendered = renderBoth();
    await screen.findByText(EMPTY_TEXT);
    await screen.findByDisplayValue("note");
    return rendered;
  }

  const saveARow = () => {
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    fireEvent.click(screen.getByRole("button", { name: "Save row" }));
  };

  it("still asks after a further load, sent without `during`, fails too", async () => {
    const { store } = await renderEmptyDataset();
    rowsMock.mockRejectedValue(httpError(500));
    saveARow();
    await screen.findByText("The row was added, but the rows couldn't be reloaded.");

    // What the grid's mount and the reload after a schema save send.
    await act(async () => {
      await store.dispatch(fetchDatasetRowsPage({ sourceId: "src-1" }));
    });
    removeNote();

    expect(screen.getByText(UNKNOWN)).toBeInTheDocument();
    expect(updateMock).not.toHaveBeenCalled();
  });

  it("asks when a newer failed load overtook the reload after the saved row", async () => {
    const { store } = await renderEmptyDataset();
    const reload = deferred<RowListResponse>();
    rowsMock.mockReturnValueOnce(reload.promise);
    saveARow();
    await waitFor(() => expect(rowsMock).toHaveBeenCalledTimes(2));
    // What leaving the dataset and coming back sends while the reload still runs.
    rowsMock.mockRejectedValueOnce(httpError(500));
    await act(async () => {
      await store.dispatch(fetchDatasetRowsPage({ sourceId: "src-1" }));
    });
    await act(async () => reload.reject(httpError(500)));

    removeNote();

    expect(screen.getByText(UNKNOWN)).toBeInTheDocument();
  });

  it("guard: knows the count again once a page is answered", async () => {
    await renderEmptyDataset();
    rowsMock.mockRejectedValueOnce(httpError(500));
    saveARow();
    await screen.findByText("The row was added, but the rows couldn't be reloaded.");
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await screen.findByText("one");

    removeNote();

    expect(
      screen.getByText(`This will permanently delete "note"'s data from 1 row.`),
    ).toBeInTheDocument();
  });

  it("a known count keeps its confirmation after a later failed refresh", async () => {
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    renderBoth();
    await screen.findByText("one");
    await screen.findByDisplayValue("note");
    rowsMock.mockRejectedValueOnce(httpError(500));
    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));
    await screen.findByText("Failed to load this dataset's rows.");

    removeNote();

    expect(
      screen.getByText(`This will permanently delete "note"'s data from 1 row.`),
    ).toBeInTheDocument();
  });
});

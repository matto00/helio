// HEL-2286: a failed first load is shown as an error, never as an empty dataset (design.md D3's table).
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { useState } from "react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchDatasetSchema, fetchSourceRows } from "../services/dataSourceService";
import { fetchDatasetSchemaThunk } from "../state/datasetRowsSlice";
import {
  EMPTY_TEXT,
  deferred,
  httpError,
  nameSchema,
  page,
  row,
} from "../test/datasetRowsFixtures";
import type { DatasetSchemaResponse, RowListResponse } from "../types/dataSource";
import { DatasetRowGrid } from "./DatasetRowGrid";

jest.mock("../services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchSourceRows: jest.fn(),
  patchSourceRow: jest.fn(),
  deleteSourceRow: jest.fn(),
  appendSourceRows: jest.fn(),
}));

const schemaMock = jest.mocked(fetchDatasetSchema);
const rowsMock = jest.mocked(fetchSourceRows);
const sourceId = "src-1";

const ROWS_FAILED = "Failed to load this dataset's rows.";
const retryButton = () => screen.getByRole("button", { name: "Retry" });
const grid = () => <DatasetRowGrid sourceId={sourceId} />;

beforeEach(() => {
  jest.clearAllMocks();
  schemaMock.mockResolvedValue(nameSchema);
});

describe("DatasetRowGrid: a failed first load", () => {
  it("says the rows couldn't be loaded, offers Retry, and does not claim the dataset is empty", async () => {
    rowsMock.mockRejectedValue(httpError(500, "Internal server error"));
    renderWithStore(grid());

    expect(await screen.findByRole("alert")).toHaveTextContent(ROWS_FAILED);
    expect(screen.getByRole("alert")).not.toHaveTextContent("Internal server error");
    expect(retryButton()).toBeEnabled();
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
    expect(screen.queryByRole("grid")).not.toBeInTheDocument();
  });

  it("shows the rows after a successful Retry and moves focus to the grid", async () => {
    rowsMock.mockRejectedValueOnce(httpError(500));
    rowsMock.mockResolvedValue(page([row("r1", "Alice")]));
    renderWithStore(grid());

    fireEvent.click(await screen.findByRole("button", { name: "Retry" }));

    expect(await screen.findByText("Alice")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    await waitFor(() => expect(document.activeElement?.tagName).toBe("TD"));
  });

  it("keeps the banner, marked as retrying, while a Retry runs, and keeps it when that fails too", async () => {
    const second = deferred<RowListResponse>();
    rowsMock.mockRejectedValueOnce(httpError(500));
    rowsMock.mockReturnValueOnce(second.promise);
    renderWithStore(grid());

    fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
    expect(screen.getByRole("button", { name: "Retrying…" })).toBeDisabled();
    expect(screen.getByRole("alert")).toHaveTextContent(ROWS_FAILED);
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();

    await act(async () => second.reject(httpError(500)));

    expect(await screen.findByRole("button", { name: "Retry" })).toBeEnabled();
    expect(screen.getByRole("alert")).toHaveTextContent(ROWS_FAILED);
    expect(rowsMock).toHaveBeenCalledTimes(2);
  });

  it("does not take focus from where the user moved it while the Retry ran", async () => {
    const second = deferred<RowListResponse>();
    rowsMock.mockRejectedValueOnce(httpError(500));
    rowsMock.mockReturnValueOnce(second.promise);
    renderWithStore(
      <>
        <input aria-label="elsewhere" />
        {grid()}
      </>,
    );

    fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
    screen.getByLabelText("elsewhere").focus();
    await act(async () => second.resolve(page([row("r1", "Alice")])));
    await screen.findByText("Alice");
    await act(() => new Promise<void>((resolve) => requestAnimationFrame(() => resolve())));

    expect(screen.getByLabelText("elsewhere")).toHaveFocus();
  });

  it.each([
    [403, "You don't have access to this dataset."],
    [
      404,
      "We couldn't find this dataset. It may have been deleted, or you may not have access to it.",
    ],
  ])("a %i has its own text and no Retry", async (status, text) => {
    rowsMock.mockRejectedValue(httpError(status, "Data source not found"));
    renderWithStore(grid());

    expect(await screen.findByRole("alert")).toHaveTextContent(text);
    expect(screen.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
  });

  it("guard: an empty dataset still shows the empty message and no error", async () => {
    rowsMock.mockResolvedValue(page([]));
    renderWithStore(grid());

    expect(await screen.findByText(EMPTY_TEXT)).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });
});

describe("DatasetRowGrid: a failed schema load", () => {
  it("shows an error with Retry, not a permanent loading message, and Retry shows the rows", async () => {
    schemaMock.mockRejectedValueOnce(httpError(500));
    rowsMock.mockResolvedValue(page([row("r1", "Alice")]));
    renderWithStore(grid());

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load this dataset's schema, so its rows can't be shown.",
    );
    expect(screen.queryByText("Loading…")).not.toBeInTheDocument();

    schemaMock.mockResolvedValue(nameSchema);
    fireEvent.click(retryButton());

    expect(await screen.findByText("Alice")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("guard: stays at Loading while the schema request runs, even after the rows request failed", async () => {
    schemaMock.mockReturnValue(deferred<DatasetSchemaResponse>().promise);
    rowsMock.mockRejectedValue(httpError(500));
    renderWithStore(grid());

    await act(async () => undefined);

    expect(screen.getByText("Loading…")).toBeInTheDocument();
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
  });

  it("with a schema already held, shows the schema error and Loading, never the empty message, until the rows answer", async () => {
    schemaMock.mockRejectedValue(httpError(500));
    rowsMock.mockReturnValue(deferred<RowListResponse>().promise);
    function Later() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>
            open
          </button>
          {open && grid()}
        </>
      );
    }
    const { store } = renderWithStore(<Later />);
    act(() => {
      store.dispatch(
        fetchDatasetSchemaThunk.fulfilled({ sourceId, schema: nameSchema }, "seed", { sourceId }),
      );
    });

    fireEvent.click(screen.getByRole("button", { name: "open" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load this dataset's schema.",
    );
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
  });

  it("on an empty dataset whose schema refresh fails, keeps the empty message under the schema error", async () => {
    rowsMock.mockResolvedValue(page([]));
    renderWithStore(grid());
    await screen.findByText(EMPTY_TEXT);

    schemaMock.mockRejectedValueOnce(httpError(500));
    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load this dataset's schema.",
    );
    expect(await screen.findByText(EMPTY_TEXT)).toBeInTheDocument();
  });
});

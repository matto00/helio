// HEL-2286: a failed page or refresh with rows on screen keeps the rows, and Retry repeats what failed.
import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchDatasetSchema, fetchSourceRows } from "../services/dataSourceService";
import { deferred, httpError, nameSchema, page, row } from "../test/datasetRowsFixtures";
import type { RowListResponse } from "../types/dataSource";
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

const click = (name: string) => fireEvent.click(screen.getByRole("button", { name }));
const lastCursor = () => rowsMock.mock.calls[rowsMock.mock.calls.length - 1][1]?.cursor;

async function renderOnPageOne() {
  rowsMock.mockResolvedValueOnce(page([row("r1", "one")], 1));
  renderWithStore(<DatasetRowGrid sourceId="src-1" />);
  await screen.findByText("one");
}

beforeEach(() => {
  jest.clearAllMocks();
  rowsMock.mockReset();
  schemaMock.mockResolvedValue(nameSchema);
});

describe("DatasetRowGrid: a failure with rows on screen", () => {
  it("Next fails: rows and page stay, and Retry requests the next page", async () => {
    await renderOnPageOne();
    rowsMock.mockRejectedValueOnce(httpError(500));
    click("Next");

    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to load the next page.");
    expect(screen.getByText("one")).toBeInTheDocument();
    expect(screen.getByText("Page 1")).toBeInTheDocument();
    expect(screen.getAllByRole("alert")).toHaveLength(1);

    rowsMock.mockResolvedValueOnce(page([row("r2", "two")]));
    click("Retry");

    expect(await screen.findByText("two")).toBeInTheDocument();
    expect(lastCursor()).toBe(1);
    expect(screen.getByText("Page 2")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("Prev fails: rows and page stay, and Retry requests the previous page", async () => {
    await renderOnPageOne();
    rowsMock.mockResolvedValueOnce(page([row("r2", "two")]));
    click("Next");
    await screen.findByText("two");

    rowsMock.mockRejectedValueOnce(httpError(500));
    click("Prev");

    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to load the previous page.");
    expect(screen.getByText("two")).toBeInTheDocument();
    expect(screen.getByText("Page 2")).toBeInTheDocument();

    rowsMock.mockResolvedValueOnce(page([row("r1", "one")], 1));
    click("Retry");

    expect(await screen.findByText("one")).toBeInTheDocument();
    expect(lastCursor()).toBeUndefined();
    expect(screen.getByText("Page 1")).toBeInTheDocument();
  });

  it("Refresh fails: the rows stay, the failure is said, and Retry clears it", async () => {
    await renderOnPageOne();
    rowsMock.mockRejectedValueOnce(httpError(500));
    click("Refresh");

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load this dataset's rows.",
    );
    expect(screen.getByText("one")).toBeInTheDocument();

    rowsMock.mockResolvedValueOnce(page([row("r1", "one again")], 1));
    click("Retry");

    expect(await screen.findByText("one again")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("a Refresh where only the schema request fails does not say the rows can't be shown", async () => {
    await renderOnPageOne();
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")], 1));
    schemaMock.mockRejectedValueOnce(httpError(500));
    click("Refresh");

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Failed to load this dataset's schema.");
    expect(alert).not.toHaveTextContent("can't be shown");
    expect(screen.getByText("one")).toBeInTheDocument();
  });

  it("a 4xx answer's reason is added to the text", async () => {
    await renderOnPageOne();
    rowsMock.mockRejectedValueOnce(httpError(429, "Too many requests"));
    click("Next");

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Failed to load the next page: Too many requests",
    );
  });

  it("an older request that fails after a newer one succeeded shows no error", async () => {
    await renderOnPageOne();
    const older = deferred<RowListResponse>();
    rowsMock.mockReturnValueOnce(older.promise);
    click("Next");
    rowsMock.mockResolvedValueOnce(page([row("r1", "newer")], 1));
    click("Refresh");
    await screen.findByText("newer");

    await act(async () => older.reject(httpError(500)));

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.getByText("newer")).toBeInTheDocument();
  });

  it("guard: Retry reloads the page on screen when there is no next page any more", async () => {
    await renderOnPageOne();
    const older = deferred<RowListResponse>();
    rowsMock.mockReturnValueOnce(older.promise);
    click("Refresh");
    rowsMock.mockRejectedValueOnce(httpError(500));
    click("Next");
    await screen.findByRole("alert");
    // The older refresh answers late: one page only, so there is no next page to repeat.
    await act(async () => older.resolve(page([row("r1", "only")])));
    await waitFor(() => expect(screen.getByRole("button", { name: "Next" })).toBeDisabled());

    rowsMock.mockResolvedValueOnce(page([row("r1", "reloaded")]));
    click("Retry");

    expect(await screen.findByText("reloaded")).toBeInTheDocument();
    expect(lastCursor()).toBeUndefined();
  });
});

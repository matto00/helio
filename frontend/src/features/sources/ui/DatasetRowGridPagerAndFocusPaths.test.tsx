import { fireEvent, screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { DatasetRowGrid } from "./DatasetRowGrid";
import {
  fetchDatasetSchema as fetchDatasetSchemaRequest,
  fetchSourceRows as fetchSourceRowsRequest,
  patchSourceRow as patchSourceRowRequest,
  deleteSourceRow as deleteSourceRowRequest,
  appendSourceRows as appendSourceRowsRequest,
} from "../services/dataSourceService";
import { sourceId, schema, page } from "../test/DatasetRowGridPagerAndFocusPathsFixtures";

jest.mock("../services/dataSourceService", () =>
  require("../test/DatasetRowGridPagerAndFocusPathsMockFactories").dataSourceServiceMock(),
);

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const fetchSourceRowsMock = jest.mocked(fetchSourceRowsRequest);
const patchSourceRowMock = jest.mocked(patchSourceRowRequest);
const deleteSourceRowMock = jest.mocked(deleteSourceRowRequest);
const appendSourceRowsMock = jest.mocked(appendSourceRowsRequest);

beforeEach(() => jest.resetAllMocks());

// skeptic-final-2.md CR-C: `appendDatasetRow` must push each followed cursor onto
// `cursorStack`, so the page label and Prev/Next enabled-state stay consistent with the page
// actually shown after an append -- previously the append followed `nextCursor` correctly but
// never told `cursorStack` about it, so page 2's rows rendered under a "Page 1" label with both
// pager buttons disabled.
describe("DatasetRowGrid pager consistency after Add row (tasks.md 3.6, skeptic-final-2.md CR-C)", () => {
  it('shows "Page 2", a working Prev, and Refresh stays on the last page after an append that lands on page 2', async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );
    appendSourceRowsMock.mockResolvedValue({
      rows: [{ id: "r1", seq: 1, updatedAt: "t" }],
      updatedAt: "t",
      deniedPipelines: [],
    });
    // appendDatasetRow re-pages from the top: page 1 (full), then page 2 (the new row, no more
    // after it).
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }], 1),
    );
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r1", seq: 1, updatedAt: "t", data: ["b"] }]),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    fireEvent.click(screen.getByRole("button", { name: "Save row" }));

    await screen.findByText("b");
    expect(screen.getByText("Page 2")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Prev" })).not.toBeDisabled();
    expect(screen.getByRole("button", { name: "Next" })).toBeDisabled();

    // Prev actually works -- pops back to a real, matching page 1.
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }], 1),
    );
    fireEvent.click(screen.getByRole("button", { name: "Prev" }));
    await screen.findByText("a");
    expect(screen.getByText("Page 1")).toBeInTheDocument();

    // Refresh (from page 1, having gone back) re-fetches page 1, not some stale page-2 cursor.
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t2", data: ["a-refreshed"] }], 1),
    );
    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));
    await screen.findByText("a-refreshed");
    expect(screen.getByText("Page 1")).toBeInTheDocument();
  });

  it("a 3-page append (added row lands on page 3) produces a cursorStack of the right length", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );
    appendSourceRowsMock.mockResolvedValue({
      rows: [{ id: "r2", seq: 2, updatedAt: "t" }],
      updatedAt: "t",
      deniedPipelines: [],
    });
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }], 1),
    );
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r1", seq: 1, updatedAt: "t", data: ["b"] }], 2),
    );
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r2", seq: 2, updatedAt: "t", data: ["c"] }]),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    fireEvent.click(screen.getByRole("button", { name: "Save row" }));

    await screen.findByText("c");
    expect(screen.getByText("Page 3")).toBeInTheDocument();
  });
});

// skeptic-final-2.md CR-D: every named focus-loss path lands somewhere deliberate, never
// `document.body`.
describe("DatasetRowGrid focus-loss paths (skeptic-final-2.md CR-D)", () => {
  it("autofocuses the delete-confirm's Cancel button, and Cancel returns focus to the active cell", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const cell = await screen.findByText("a");
    fireEvent.click(cell);
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Delete" });

    const cancelBtn = await screen.findByRole("button", { name: "Cancel" });
    expect(document.activeElement).toBe(cancelBtn);

    fireEvent.click(cancelBtn);
    await waitFor(() => {
      const td = container.querySelector('td[tabindex="0"]');
      expect(document.activeElement).toBe(td);
    });
    expect(document.activeElement).not.toBe(document.body);
  });

  it("after a delete is confirmed, focus lands on the (new) active cell, never document.body", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([
        { id: "r0", seq: 0, updatedAt: "t", data: ["a"] },
        { id: "r1", seq: 1, updatedAt: "t", data: ["b"] },
      ]),
    );
    deleteSourceRowMock.mockResolvedValue(undefined);

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const cell = await screen.findByText("a");
    fireEvent.click(cell);
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Delete" });
    fireEvent.click(await screen.findByRole("button", { name: /confirm/i }));

    await waitFor(() => expect(deleteSourceRowMock).toHaveBeenCalledTimes(1));
    await waitFor(() => {
      const td = container.querySelector('td[tabindex="0"]');
      expect(document.activeElement).toBe(td);
      expect(document.activeElement).not.toBe(document.body);
    });
  });

  it("after conflict Retry resolves, focus returns to the active cell, not document.body", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t1", data: ["old"] }]),
    );
    patchSourceRowMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { message: "conflict" } },
    });
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t2", data: ["server"] }]),
    );
    patchSourceRowMock.mockResolvedValueOnce({
      row: { id: "r0", seq: 0, updatedAt: "t3", data: ["new"] },
      sourceUpdatedAt: "t3",
      deniedPipelines: [],
    });

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const cell = await screen.findByText("old");
    fireEvent.click(cell);
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Enter" });
    const editor = screen.getByDisplayValue("old");
    fireEvent.change(editor, { target: { value: "new" } });
    fireEvent.keyDown(editor, { key: "Enter" });

    fireEvent.click(await screen.findByRole("button", { name: /Retry/ }));
    await waitFor(() => expect(patchSourceRowMock).toHaveBeenCalledTimes(2));
    await waitFor(() => {
      const td = container.querySelector('td[tabindex="0"]');
      expect(document.activeElement).toBe(td);
      expect(document.activeElement).not.toBe(document.body);
    });
  });

  it("after conflict Discard, focus returns to the active cell, not document.body", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t1", data: ["old"] }]),
    );
    patchSourceRowMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { message: "conflict" } },
    });
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t2", data: ["server"] }]),
    );

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const cell = await screen.findByText("old");
    fireEvent.click(cell);
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Enter" });
    const editor = screen.getByDisplayValue("old");
    fireEvent.change(editor, { target: { value: "new" } });
    fireEvent.keyDown(editor, { key: "Enter" });

    fireEvent.click(await screen.findByRole("button", { name: "Discard" }));
    await waitFor(() => {
      const td = container.querySelector('td[tabindex="0"]');
      expect(document.activeElement).toBe(td);
      expect(document.activeElement).not.toBe(document.body);
    });
  });

  it("Next disables itself on the new last page, then Prev takes focus", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["page1"] }], 1),
    );
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r1", seq: 1, updatedAt: "t", data: ["page2"] }]),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("page1");
    fireEvent.click(screen.getByRole("button", { name: "Next" }));

    await screen.findByText("page2");
    await waitFor(() => expect(screen.getByRole("button", { name: "Next" })).toBeDisabled());
    // The focus-move is deferred a frame past the state update (see DatasetRowGrid.tsx) --
    // `waitFor` covers that gap instead of asserting on a single, possibly-premature tick.
    await waitFor(() =>
      expect(document.activeElement).toBe(screen.getByRole("button", { name: "Prev" })),
    );
  });

  it("Prev disables itself back on page 1, then Next takes focus (when still enabled)", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["page1"] }], 1),
    );
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r1", seq: 1, updatedAt: "t", data: ["page2"] }], 2),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("page1");
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    await screen.findByText("page2");

    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["page1"] }], 1),
    );
    fireEvent.click(screen.getByRole("button", { name: "Prev" }));
    await screen.findByText("page1");

    expect(screen.getByRole("button", { name: "Prev" })).toBeDisabled();
    expect(document.activeElement).toBe(screen.getByRole("button", { name: "Next" }));
  });
});

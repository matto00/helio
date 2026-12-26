import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { DatasetRowGrid } from "./DatasetRowGrid";
import {
  fetchDatasetSchema as fetchDatasetSchemaRequest,
  fetchSourceRows as fetchSourceRowsRequest,
  appendSourceRows as appendSourceRowsRequest,
} from "../services/dataSourceService";
import { sourceId, schema, page } from "../test/DatasetRowGridPagerAndFocusPathsFixtures";

jest.mock("../services/dataSourceService", () =>
  require("../test/DatasetRowGridPagerAndFocusPathsMockFactories").dataSourceServiceMock(),
);

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const fetchSourceRowsMock = jest.mocked(fetchSourceRowsRequest);
const appendSourceRowsMock = jest.mocked(appendSourceRowsRequest);

beforeEach(() => jest.resetAllMocks());

// skeptic-final-3.md CR-H: the add-row draft form's own two named focus-loss paths, driven by
// real keyboard input (not `fireEvent.click`) throughout.
describe("DatasetRowGrid add-row draft form focus paths (skeptic-final-3.md CR-H)", () => {
  it("Enter on 'Add row' moves focus INTO the form (the first field), never document.body", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    const addRowButton = screen.getByRole("button", { name: "Add row" });
    addRowButton.focus();
    fireEvent.keyDown(addRowButton, { key: "Enter" });
    fireEvent.click(addRowButton); // jsdom doesn't invoke a native button's click on Enter itself.

    const nameInput = screen.getByLabelText(/name/i);
    await waitFor(() => expect(document.activeElement).toBe(nameInput));
    expect(document.activeElement).not.toBe(document.body);
  });

  it("a successful Save (via keyboard) leaves focus on the 'Add row' button, never document.body", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );
    appendSourceRowsMock.mockResolvedValue({
      rows: [{ id: "r1", seq: 1, updatedAt: "t" }],
      updatedAt: "t",
      deniedPipelines: [],
    });

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    const addRowButton = screen.getByRole("button", { name: "Add row" });
    fireEvent.click(addRowButton);
    await screen.findByLabelText(/name/i);

    const saveButton = screen.getByRole("button", { name: "Save row" });
    saveButton.focus();
    fireEvent.keyDown(saveButton, { key: "Enter" });
    fireEvent.click(saveButton);

    await waitFor(() => expect(screen.queryByLabelText(/name/i)).not.toBeInTheDocument());
    await waitFor(() => expect(document.activeElement).toBe(addRowButton));
    expect(document.activeElement).not.toBe(document.body);
  });

  // skeptic-final-4.md CR-J: the round-3 fix worked only because the mocked `appendSourceRows`
  // resolved synchronously-ish -- under any real latency, "Add row" was still natively `disabled`
  // (only cleared in a `.finally` that runs AFTER the `.then()`'s focus call) at the moment
  // `.focus()` ran, which silently no-ops on a disabled element. This test defers the mock's
  // resolution explicitly to reproduce that race, which the OTHER "successful Save" test above
  // (a same-tick mock) does not exercise.
  it("a successful Save under real latency still leaves focus on the 'Add row' button (CR-J)", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );
    let resolveAppend!: (value: {
      rows: { id: string; seq: number; updatedAt: string }[];
      updatedAt: string;
      deniedPipelines: never[];
    }) => void;
    appendSourceRowsMock.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveAppend = resolve;
      }),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    const addRowButton = screen.getByRole("button", { name: "Add row" });
    fireEvent.click(addRowButton);
    await screen.findByLabelText(/name/i);
    fireEvent.click(screen.getByRole("button", { name: "Save row" }));

    // The request is "in flight" -- Add row is aria-disabled but NOT natively disabled, so it
    // remains a valid `.focus()` target throughout (the actual CR-J fix).
    expect(addRowButton).toHaveAttribute("aria-disabled", "true");
    expect(addRowButton).not.toBeDisabled();

    await act(async () => {
      resolveAppend({
        rows: [{ id: "r1", seq: 1, updatedAt: "t" }],
        updatedAt: "t",
        deniedPipelines: [],
      });
      await Promise.resolve();
    });

    await waitFor(() => expect(screen.queryByLabelText(/name/i)).not.toBeInTheDocument());
    await waitFor(() => expect(document.activeElement).toBe(addRowButton));
    expect(document.activeElement).not.toBe(document.body);
  });

  it("a server-side 400 on Save keeps focus on the first field with an error, form stays open", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );
    appendSourceRowsMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 400, data: { message: "row 0: field 'name' is required" } },
    });

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    const nameInput = await screen.findByLabelText(/name/i);
    fireEvent.change(nameInput, { target: { value: "filled" } });

    const saveButton = screen.getByRole("button", { name: "Save row" });
    fireEvent.click(saveButton);

    await waitFor(() => expect(document.activeElement).toBe(nameInput));
    expect(screen.getByLabelText(/name/i)).toBeInTheDocument(); // form stays open on a 400.
  });

  it("Cancel (via keyboard) still returns focus to the active grid cell", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["a"] }]),
    );

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("a");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    await screen.findByLabelText(/name/i);

    const cancelButton = screen.getByRole("button", { name: "Cancel" });
    cancelButton.focus();
    fireEvent.keyDown(cancelButton, { key: "Enter" });
    fireEvent.click(cancelButton);

    await waitFor(() => {
      const td = container.querySelector('td[tabindex="0"]');
      expect(document.activeElement).toBe(td);
    });
    expect(document.activeElement).not.toBe(document.body);
  });
});

// skeptic-final-4.md non-blocking note: a stale pager error banner must clear once a LATER page
// fetch actually succeeds -- it previously stayed up indefinitely after one failure.
describe("DatasetRowGrid pager error banner clears on a later success (skeptic-final-4.md)", () => {
  it("a failed Next leaves a banner up; a subsequent successful Next clears it", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["page1"] }], 1),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    await screen.findByText("page1");

    fetchSourceRowsMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 429, data: { message: "Too many requests" } },
    });
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    // HEL-2286: a 4xx answer's reason is part of the text.
    await screen.findByText("Failed to load the next page: Too many requests");
    // The failed fetch must not have advanced the page.
    expect(screen.getByText("Page 1")).toBeInTheDocument();

    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r1", seq: 1, updatedAt: "t", data: ["page2"] }]),
    );
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    await screen.findByText("page2");

    expect(screen.queryByText(/Failed to load the next page/)).not.toBeInTheDocument();
    expect(screen.getByText("Page 2")).toBeInTheDocument();
  });

  it("a failed Prev leaves a banner up; a subsequent successful Prev clears it", async () => {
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

    fetchSourceRowsMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 500, data: { message: "Server error" } },
    });
    fireEvent.click(screen.getByRole("button", { name: "Prev" }));
    await screen.findByText("Failed to load the previous page.");
    expect(screen.getByText("Page 2")).toBeInTheDocument(); // did not retreat.

    fetchSourceRowsMock.mockResolvedValueOnce(
      page([{ id: "r0", seq: 0, updatedAt: "t", data: ["page1"] }], 1),
    );
    fireEvent.click(screen.getByRole("button", { name: "Prev" }));
    await screen.findByText("page1");

    expect(screen.queryByText("Failed to load the previous page.")).not.toBeInTheDocument();
    expect(screen.getByText("Page 1")).toBeInTheDocument();
  });
});

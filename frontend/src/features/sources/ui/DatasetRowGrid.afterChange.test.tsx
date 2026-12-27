// HEL-2286: a change that was saved is never reported as failed, and no row is started while none could be loaded.
import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import {
  appendSourceRows,
  deleteSourceRow,
  fetchDatasetSchema,
  fetchSourceRows,
  patchSourceRow,
} from "../services/dataSourceService";
import { EMPTY_TEXT, httpError, nameSchema, page, row } from "../test/datasetRowsFixtures";
import { DatasetRowGrid } from "./DatasetRowGrid";

jest.mock("../services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchSourceRows: jest.fn(),
  patchSourceRow: jest.fn(),
  deleteSourceRow: jest.fn(),
  appendSourceRows: jest.fn(),
}));

const rowsMock = jest.mocked(fetchSourceRows);
const appendMock = jest.mocked(appendSourceRows);
const patchMock = jest.mocked(patchSourceRow);
const deleteMock = jest.mocked(deleteSourceRow);

const ADDED = "The row was added, but the rows couldn't be reloaded.";
const CONFLICT =
  "This row changed since you loaded it, so your change wasn't applied. Its current value couldn't be loaded.";

const button = (name: string) => screen.getByRole("button", { name });
const click = (name: string) => fireEvent.click(button(name));
const draft = () => screen.queryByRole("group", { name: "New row" });
const render = () => renderWithStore(<DatasetRowGrid sourceId="src-1" />);

async function addRow(value: string) {
  click("Add row");
  fireEvent.change(screen.getByLabelText("name"), { target: { value } });
  click("Save row");
}

function editCell(from: string, to: string) {
  fireEvent.click(screen.getByText(from));
  fireEvent.keyDown(screen.getByRole("grid"), { key: "Enter" });
  const editor = screen.getByDisplayValue(from);
  fireEvent.change(editor, { target: { value: to } });
  fireEvent.keyDown(editor, { key: "Enter" });
}

beforeEach(() => {
  jest.clearAllMocks();
  rowsMock.mockReset();
  patchMock.mockReset();
  jest.mocked(fetchDatasetSchema).mockResolvedValue(nameSchema);
  appendMock.mockResolvedValue({} as never);
});

describe("DatasetRowGrid: the reload after a saved row fails", () => {
  it("closes the form, says the row was added, and posted it once", async () => {
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    render();
    await screen.findByText("one");
    rowsMock.mockRejectedValueOnce(httpError(500));

    await addRow("two");

    expect(await screen.findByRole("alert")).toHaveTextContent(ADDED);
    await waitFor(() => expect(draft()).not.toBeInTheDocument());
    expect(screen.queryByText("Failed to add the row.")).not.toBeInTheDocument();
    expect(appendMock).toHaveBeenCalledTimes(1);
  });

  it("keeps page one and its label when a later page of the reload fails", async () => {
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")], 1));
    rowsMock.mockResolvedValueOnce(page([row("r2", "two")]));
    render();
    await screen.findByText("one");
    click("Next");
    await screen.findByText("two");
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")], 1));
    rowsMock.mockRejectedValueOnce(httpError(500));

    await addRow("three");

    expect(await screen.findByRole("alert")).toHaveTextContent(ADDED);
    expect(screen.getByText("one")).toBeInTheDocument();
    expect(screen.getByText("Page 1")).toBeInTheDocument();
    expect(appendMock).toHaveBeenCalledTimes(1);
  });

  it("on an empty dataset, stops claiming it is empty", async () => {
    rowsMock.mockResolvedValueOnce(page([]));
    render();
    await screen.findByText(EMPTY_TEXT);
    rowsMock.mockRejectedValueOnce(httpError(500));

    await addRow("first");

    expect(await screen.findByRole("alert")).toHaveTextContent(ADDED);
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
  });

  it("a Retry that fails again still says the row was added", async () => {
    rowsMock.mockResolvedValueOnce(page([]));
    render();
    await screen.findByText(EMPTY_TEXT);
    rowsMock.mockRejectedValue(httpError(500));
    await addRow("first");
    await screen.findByRole("alert");

    click("Retry");

    await waitFor(() => expect(rowsMock).toHaveBeenCalledTimes(3));
    expect(await screen.findByRole("button", { name: "Retry" })).toBeEnabled();
    expect(screen.getByRole("alert")).toHaveTextContent(ADDED);
  });
});

describe("DatasetRowGrid: a change that is refused or fails", () => {
  it("says the change was not applied when the current value can't be loaded, until a later re-read works", async () => {
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    render();
    await screen.findByText("one");
    patchMock.mockRejectedValue(httpError(409, "stale"));
    rowsMock.mockRejectedValueOnce(httpError(500));

    editCell("one", "mine");

    expect(await screen.findByRole("alert")).toHaveTextContent(CONFLICT);
    expect(screen.getByText("one")).toBeInTheDocument();

    rowsMock.mockResolvedValueOnce(page([row("r1", "theirs")]));
    editCell("one", "mine again");

    expect(
      await screen.findByText("This row was changed concurrently. Current values:"),
    ).toBeInTheDocument();
    expect(screen.queryByText(CONFLICT)).not.toBeInTheDocument();
  });

  it("guard: a failed delete still shows its own banner", async () => {
    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    render();
    await screen.findByText("one");
    deleteMock.mockRejectedValueOnce(httpError(500, "Delete broke"));

    fireEvent.click(screen.getByText("one"));
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Delete" });
    click("Confirm");

    expect(await screen.findByRole("alert")).toHaveTextContent("Delete broke");
    expect(screen.getByText("one")).toBeInTheDocument();
  });

  it("guard: a failed add keeps the form and shows its own banner", async () => {
    rowsMock.mockResolvedValue(page([row("r1", "one")]));
    render();
    await screen.findByText("one");
    appendMock.mockRejectedValueOnce(httpError(500, "Add broke"));

    await addRow("two");

    expect(await screen.findByRole("alert")).toHaveTextContent("Add broke");
    expect(draft()).toBeInTheDocument();
    expect(screen.getByDisplayValue("two")).toBeInTheDocument();
  });
});

describe("DatasetRowGrid: adding rows while they can't be loaded", () => {
  it("marks Add row disabled and does not open the form until the rows have been loaded", async () => {
    rowsMock.mockRejectedValueOnce(httpError(500));
    render();
    await screen.findByRole("alert");

    expect(button("Add row")).toHaveAttribute("aria-disabled", "true");
    click("Add row");
    expect(draft()).not.toBeInTheDocument();

    rowsMock.mockResolvedValueOnce(page([row("r1", "one")]));
    click("Retry");
    await screen.findByText("one");
    expect(button("Add row")).toHaveAttribute("aria-disabled", "false");
    click("Add row");
    expect(draft()).toBeInTheDocument();
  });

  it("keeps an open form and its values when a refresh fails", async () => {
    rowsMock.mockResolvedValueOnce(page([]));
    render();
    await screen.findByText(EMPTY_TEXT);
    click("Add row");
    fireEvent.change(screen.getByLabelText("name"), { target: { value: "typed" } });

    rowsMock.mockRejectedValueOnce(httpError(500));
    click("Refresh");

    await screen.findByRole("alert");
    expect(draft()).toBeInTheDocument();
    expect(screen.getByDisplayValue("typed")).toBeInTheDocument();
    expect(screen.queryByText(EMPTY_TEXT)).not.toBeInTheDocument();
  });
});

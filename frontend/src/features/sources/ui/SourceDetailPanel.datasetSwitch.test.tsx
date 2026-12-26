// HEL-2286: opening another dataset starts a fresh grid and schema editor.
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { useState } from "react";

import { renderWithStore } from "../../../test/renderWithStore";
import {
  fetchDatasetSchema,
  fetchSourceRows,
  updateDatasetSchema,
} from "../services/dataSourceService";
import { deferred, httpError, page, row } from "../test/datasetRowsFixtures";
import type { DataSource, DatasetSchemaResponse, RowListResponse } from "../types/dataSource";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
  fetchSourceRows: jest.fn(),
  updateDatasetSchema: jest.fn(),
  patchSourceRow: jest.fn(),
  deleteSourceRow: jest.fn(),
  appendSourceRows: jest.fn(),
  refreshSource: jest.fn(),
  updateSource: jest.fn(),
  fetchSourceReferences: jest.fn(() => Promise.resolve([])),
}));

const schemaMock = jest.mocked(fetchDatasetSchema);
const rowsMock = jest.mocked(fetchSourceRows);
const updateMock = jest.mocked(updateDatasetSchema);

const schemaOf = (name: string): DatasetSchemaResponse => ({
  fields: [{ name, type: "string", required: false }],
});

const source = (id: string): DataSource =>
  ({
    id,
    name: id,
    type: "dataset",
    config: {},
    inferredSchema: [],
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
  }) as unknown as DataSource;

function Switcher() {
  const [id, setId] = useState("ds-a");
  return (
    <>
      <button type="button" onClick={() => setId("ds-b")}>
        open b
      </button>
      <SourceDetailPanel source={source(id)} />
    </>
  );
}

beforeEach(() => {
  jest.clearAllMocks();
  schemaMock.mockImplementation((id) =>
    Promise.resolve(schemaOf(id === "ds-a" ? "alpha" : "beta")),
  );
  rowsMock.mockImplementation((id) => Promise.resolve(page([row(`${id}-r`, `row of ${id}`)])));
});

describe("SourceDetailPanel: from one dataset to another", () => {
  it("shows and saves the fields of the dataset that is open", async () => {
    updateMock.mockResolvedValue({ fields: schemaOf("beta").fields, rowsMigrated: 0 });
    renderWithStore(<Switcher />);
    await screen.findByDisplayValue("alpha");

    fireEvent.click(screen.getByRole("button", { name: "open b" }));

    expect(await screen.findByDisplayValue("beta")).toBeInTheDocument();
    expect(screen.queryByDisplayValue("alpha")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Save schema" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    expect(updateMock.mock.calls[0][0]).toBe("ds-b");
    expect(updateMock.mock.calls[0][1].fields.map((f) => f.name)).toEqual(["beta"]);
  });

  it("carries no open form over", async () => {
    renderWithStore(<Switcher />);
    await screen.findByText("row of ds-a");
    fireEvent.click(screen.getByRole("button", { name: "Add row" }));
    expect(screen.getByRole("group", { name: "New row" })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "open b" }));

    expect(await screen.findByText("row of ds-b")).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "New row" })).not.toBeInTheDocument();
  });

  it("guard: a request of the first dataset that fails late shows no error on the second", async () => {
    const late = deferred<RowListResponse>();
    rowsMock.mockImplementation((id) =>
      id === "ds-a" ? late.promise : Promise.resolve(page([row("b-r", "row of ds-b")])),
    );
    renderWithStore(<Switcher />);
    fireEvent.click(screen.getByRole("button", { name: "open b" }));
    await screen.findByText("row of ds-b");

    await act(async () => late.reject(httpError(500)));

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.getByText("row of ds-b")).toBeInTheDocument();
  });
});

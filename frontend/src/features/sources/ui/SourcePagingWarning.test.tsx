import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

import { renderWithStore } from "../../../test/renderWithStore";
import { SourceDetailPanel } from "./SourceDetailPanel";
import { SourceListTable } from "./SourceListTable";
import type { DataSource } from "../types/dataSource";

jest.mock("../services/dataSourceService", () => ({
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));
// HEL-2293: a REST source's page reads the Connector list, to know whether it is a Google Sheets one.
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));

// HEL-1901: the source list body the REAL backend writes (`PagingSeamSpec` asserts these files byte for byte).
const items = (name: string): DataSource[] =>
  (
    JSON.parse(
      readFileSync(resolve(__dirname, "../../../../../shared-test-fixtures/paging", name), "utf-8"),
    ) as { items: DataSource[] }
  ).items;

const warned = items("source-list-warning.json")[0];
const clean = items("source-list-clean.json")[0];

function renderList(sources: DataSource[]) {
  render(
    <MemoryRouter>
      <SourceListTable sources={sources} references={{}} referencesLoaded />
    </MemoryRouter>,
  );
}

describe("source list (HEL-1901)", () => {
  it("marks a source whose last paged read stopped early, with the server's message as the badge label", () => {
    renderList([warned]);
    const badge = screen.getByRole("img", {
      name: /Paging stopped after page 1: the server returned 2 rows/,
    });
    expect(badge).toHaveTextContent("⚠ Stopped early");
  });

  it("shows nothing for a source with no warning", () => {
    renderList([clean]);
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });

  it("shows nothing for a non-REST source", () => {
    renderList([{ ...warned, type: "csv", config: { path: "p" } } as unknown as DataSource]);
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });
});

describe("source detail panel (HEL-1901)", () => {
  it("shows the full message and when it was observed", () => {
    renderWithStore(<SourceDetailPanel source={warned} />);
    const status = screen.getByRole("status");
    expect(status).toHaveTextContent("⚠ Stopped early");
    expect(status).toHaveTextContent("set pageSize (or limit) to 2 or lower.");
    expect(status).toHaveTextContent(/Checked /);
  });

  it("shows no warning for a source without one", () => {
    renderWithStore(<SourceDetailPanel source={clean} />);
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    expect(screen.queryByText("⚠ Stopped early")).not.toBeInTheDocument();
  });
});

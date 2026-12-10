import { readFileSync } from "fs";
import { resolve } from "path";
import { render, screen, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

import { SourceListTable } from "./SourceListTable";
import type { DataSource } from "../types/dataSource";

const fixture = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../../../../shared-test-fixtures/sql-tls/warning.json"),
    "utf8",
  ),
) as { warning: string };

function sqlSource(id: string, name: string, tlsMode?: "verify" | "insecure"): DataSource {
  return {
    id,
    name,
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    inferredSchema: [],
    type: "sql",
    config: {
      dialect: "postgresql",
      host: "db.example.com",
      port: 5432,
      database: "app",
      user: "reader",
      password: "***",
      query: "SELECT 1",
      ...(tlsMode ? { tlsMode } : {}),
    },
  } as DataSource;
}

function otherSource(id: string, name: string, type: "dataset" | "csv" | "rest_api"): DataSource {
  const config =
    type === "dataset"
      ? { rows: [] }
      : type === "csv"
        ? { path: "/x.csv", delimiter: ",", hasHeader: true }
        : { url: "https://api.example.com/x", method: "GET" };
  return {
    id,
    name,
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    inferredSchema: [],
    type,
    config,
  } as unknown as DataSource;
}

function renderTable(sources: DataSource[]) {
  render(
    <MemoryRouter initialEntries={["/sources"]}>
      <SourceListTable sources={sources} references={{}} referencesLoaded />
    </MemoryRouter>,
  );
}

function rowFor(name: string): HTMLElement {
  return screen.getByRole("link", { name }).closest("tr") as HTMLElement;
}

describe("SourceListTable — HEL-2012 insecure SQL TLS badge", () => {
  const sources = [
    sqlSource("s-insecure", "Insecure DB", "insecure"),
    sqlSource("s-verify", "Verified DB", "verify"),
    sqlSource("s-absent", "Unstored DB"),
    otherSource("s-ds", "A dataset", "dataset"),
    otherSource("s-csv", "A csv", "csv"),
    otherSource("s-rest", "A rest", "rest_api"),
  ];

  it("labels the badge with the seam-pinned warning sentence", () => {
    renderTable(sources);
    const badge = screen.getByRole("img", { name: fixture.warning });
    expect(badge).toHaveAttribute("title", fixture.warning);
    expect(badge).toHaveTextContent("TLS off");
  });

  it("shows exactly one badge, on the insecure SQL row", () => {
    renderTable(sources);
    expect(screen.getAllByRole("img", { name: fixture.warning })).toHaveLength(1);
    expect(within(rowFor("Insecure DB")).getByRole("img", { name: fixture.warning })).toBeTruthy();
  });

  it.each(["Verified DB", "Unstored DB", "A dataset", "A csv", "A rest"])(
    "shows no TLS badge on %s",
    (name) => {
      renderTable(sources);
      expect(within(rowFor(name)).queryByRole("img", { name: fixture.warning })).toBeNull();
    },
  );

  it("renders no credential field in the row", () => {
    renderTable([sqlSource("s-insecure", "Insecure DB", "insecure")]);
    expect(rowFor("Insecure DB").textContent).not.toMatch(/reader|\*\*\*/);
  });
});

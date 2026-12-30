// HEL-2329: a `null` item in a REST reply. `httpClient` is mocked, not the service, so the real service and hook run.

import { fireEvent, screen, within } from "@testing-library/react";

import { httpClient } from "../../../services/httpClient";
import { renderWithStore } from "../../../test/renderWithStore";
import { SourceDetailPanel } from "./SourceDetailPanel";
import type { DataSource } from "../types/dataSource";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

const mockedGet = jest.mocked(httpClient.get);

const source = {
  id: "src-rest",
  name: "Orders API",
  type: "rest_api",
  config: { url: "https://api.example.com/orders", method: "GET" },
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  inferredSchema: [],
} as unknown as DataSource;

async function previewOf(rows: unknown[]) {
  mockedGet.mockImplementation(async (url: string) => ({
    data: url.endsWith("/preview") ? { rows } : { items: [] },
  }));
  renderWithStore(<SourceDetailPanel source={source} />);
  fireEvent.click(screen.getByRole("button", { name: "Preview" }));
  await screen.findByRole("button", { name: "Reload" });
  return within(screen.getByRole("region", { name: "Preview" }));
}

describe("previewing a REST reply with a null item", () => {
  it("shows the other rows, the null item as a row of empty cells", async () => {
    const section = await previewOf([{ id: 1 }, null, { id: 3 }]);
    await section.findByRole("columnheader", { name: /id/ });
    expect(section.getAllByRole("columnheader").map((h) => h.textContent)).toEqual(["id"]);
    expect(section.getAllByRole("cell").map((c) => c.textContent)).toEqual(["1", "—", "3"]);
  });

  it("stays usable when every item is null", async () => {
    await previewOf([null, null]);
    expect(screen.getByRole("button", { name: "Reload" })).toBeEnabled();
  });
});

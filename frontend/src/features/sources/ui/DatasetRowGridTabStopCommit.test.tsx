import { screen } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { DatasetRowGrid } from "./DatasetRowGrid";
import {
  fetchDatasetSchema as fetchDatasetSchemaRequest,
  fetchSourceRows as fetchSourceRowsRequest,
} from "../services/dataSourceService";
import { sourceId, schema, onePage } from "../test/DatasetRowGridFocusAndConflictFixtures";

jest.mock("../services/dataSourceService", () =>
  require("../test/DatasetRowGridFocusAndConflictMockFactories").dataSourceServiceMock(),
);

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const fetchSourceRowsMock = jest.mocked(fetchSourceRowsRequest);

beforeEach(() => jest.resetAllMocks());

// HEL-2133 root-cause probe: every DOM state that shows data rows must already carry exactly one roving
// tab stop. A MutationObserver callback runs as a microtask right after React's synchronous DOM commit and
// BEFORE React's scheduled passive-effect task, so it sees each committed state a slow worker can expose to
// a `findByText` read.
describe("DatasetRowGrid tab stop is present in every commit that shows rows (HEL-2133)", () => {
  it("never commits rows without exactly one tabindex=0 cell, and does not steal page focus", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      onePage([
        { id: "r0", seq: 0, updatedAt: "2026-01-01T00:00:00Z", data: ["row-0"] },
        { id: "r1", seq: 1, updatedAt: "2026-01-01T00:00:00Z", data: ["row-1"] },
      ]),
    );

    const { container } = renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const snapshots: { rows: number; tabStops: number }[] = [];
    const observer = new MutationObserver(() => {
      snapshots.push({
        rows: container.querySelectorAll("tbody tr").length,
        tabStops: container.querySelectorAll('td[tabindex="0"]').length,
      });
    });
    observer.observe(container, { childList: true, subtree: true, attributes: true });

    await screen.findByText("row-0");
    // Let any scheduled passive effect and its re-render land, then drain observer records.
    await new Promise((resolve) => setTimeout(resolve, 50));
    observer.disconnect();

    const withRows = snapshots.filter((s) => s.rows > 0);
    expect(withRows.length).toBeGreaterThan(0);
    expect(withRows.filter((s) => s.tabStops !== 1)).toEqual([]);

    // The grid must not steal page focus on first load.
    expect(container.contains(document.activeElement)).toBe(false);
  });
});

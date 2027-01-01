// HEL-2279: the "Stored rows" group of an incremental SQL source on its page, and "start over".

import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { fetchSqlSyncState, startSqlSourceOver } from "../../services/sqlSyncService";
import type { SqlSource } from "../../types/dataSource";
import type { SqlSyncState } from "../../types/sqlSync";
import { SourceDetailPanel } from "../SourceDetailPanel";

jest.mock("../../services/sqlSyncService", () => ({
  fetchSqlSyncState: jest.fn(),
  startSqlSourceOver: jest.fn(),
}));
jest.mock("../../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
}));

const stateMock = jest.mocked(fetchSqlSyncState);
const startOverMock = jest.mocked(startSqlSourceOver);

const source = (sync: object = { syncMode: "incremental", cursorColumn: "id" }) =>
  ({
    id: "src-2",
    name: "Orders",
    type: "sql",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    inferredSchema: [{ name: "id", displayName: "Id", dataType: "integer", nullable: false }],
    config: {
      dialect: "postgresql",
      host: "db.internal",
      port: 5432,
      database: "d",
      user: "u",
      password: "***",
      query: "SELECT * FROM t",
      ...sync,
    },
  }) as unknown as SqlSource;

const synced = (over: Partial<SqlSyncState> = {}): SqlSyncState => ({
  syncMode: "incremental",
  cursorColumn: "id",
  storedRows: 40,
  droppedRows: 0,
  lastValue: "1041",
  lastSyncedAt: "2026-12-31T10:00:00Z",
  moreRowsWaiting: false,
  olderRowsUnread: false,
  ...over,
});

const NOTHING = "Nothing is stored yet. The next run reads the newest rows.";
const group = () => screen.getByRole("region", { name: "Stored rows" });
const startOver = () => screen.findByRole("button", { name: "Start over" });

beforeEach(() => {
  jest.clearAllMocks();
  stateMock.mockResolvedValue(synced());
  startOverMock.mockResolvedValue(undefined);
});

describe("the stored rows of an incremental SQL source", () => {
  it("shows what is stored, the last value and when it was read", async () => {
    renderWithStore(<SourceDetailPanel source={source()} />);
    await startOver();
    expect(group()).toHaveTextContent("Only new rows · Rows stored: 40");
    expect(group()).toHaveTextContent('New rows are found by "id". Last value: 1041.');
    expect(group()).toHaveTextContent(
      `Last read: ${new Date("2026-12-31T10:00:00Z").toLocaleString()}`,
    );
    expect(group()).not.toHaveTextContent(/waiting|Older rows were not read|been dropped/);
    expect(group()).not.toHaveTextContent(NOTHING);
  });

  it("says what waits, what was never read and what was dropped", async () => {
    stateMock.mockResolvedValue(
      synced({
        moreRowsWaiting: true,
        olderRowsUnread: true,
        droppedRows: 3,
        lastDroppedAt: "2026-12-30T10:00:00Z",
      }),
    );
    renderWithStore(<SourceDetailPanel source={source()} />);
    await startOver();
    expect(group()).toHaveTextContent("More new rows are waiting. The next run reads them.");
    expect(group()).toHaveTextContent("Older rows were not read.");
    expect(group()).toHaveTextContent("3 older rows have been dropped");
  });

  it("says nothing is stored yet, and offers no start over, before the first read", async () => {
    stateMock.mockResolvedValue(
      synced({ storedRows: 0, lastValue: undefined, lastSyncedAt: undefined }),
    );
    renderWithStore(<SourceDetailPanel source={source()} />);
    await screen.findByText(NOTHING);
    expect(screen.queryByRole("button", { name: "Start over" })).not.toBeInTheDocument();
    expect(group()).not.toHaveTextContent(/Last read|Last value/);
  });

  it("asks with the number stored now before starting over, then reads the state again", async () => {
    renderWithStore(<SourceDetailPanel source={source()} />);
    const button = await startOver();
    stateMock.mockResolvedValue(synced({ storedRows: 41 }));
    fireEvent.click(button);
    await screen.findByText(
      "Start over? The 41 stored rows are removed, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back.",
    );
    const cancel = within(group()).getByRole("button", { name: /cancel/i });
    await waitFor(() => expect(cancel).toHaveFocus());
    fireEvent.click(cancel);
    await waitFor(async () => expect(await startOver()).toHaveFocus());
    expect(startOverMock).not.toHaveBeenCalled();

    fireEvent.click(await startOver());
    await screen.findByText(/^Start over\?/);
    stateMock.mockResolvedValue(
      synced({ storedRows: 0, lastValue: undefined, lastSyncedAt: undefined }),
    );
    fireEvent.click(within(group()).getByRole("button", { name: "Confirm start over" }));
    await screen.findByText(NOTHING);
    expect(startOverMock).toHaveBeenCalledWith("src-2");
    await waitFor(() => expect(group()).toHaveFocus());
  });

  it("asks about one stored row in the singular", async () => {
    stateMock.mockResolvedValue(synced({ storedRows: 1 }));
    renderWithStore(<SourceDetailPanel source={source()} />);
    fireEvent.click(await startOver());
    await screen.findByText(
      "Start over? The 1 stored row is removed, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back.",
    );
  });

  it("says when starting over failed, and keeps the button", async () => {
    startOverMock.mockRejectedValue(new Error("down"));
    renderWithStore(<SourceDetailPanel source={source()} />);
    fireEvent.click(await startOver());
    fireEvent.click(await screen.findByRole("button", { name: "Confirm start over" }));
    await screen.findByText("Failed to start over.");
    await waitFor(async () => expect(await startOver()).toHaveFocus());
  });

  it("reads the state again when the source was read again", async () => {
    const view = renderWithStore(<SourceDetailPanel source={source()} />);
    await startOver();
    stateMock.mockResolvedValue(synced({ storedRows: 44 }));
    view.rerender(<SourceDetailPanel source={source()} />);
    await waitFor(() => expect(group()).toHaveTextContent("Rows stored: 44"));
  });

  it("says when the state cannot be read", async () => {
    stateMock.mockRejectedValue(new Error("down"));
    renderWithStore(<SourceDetailPanel source={source()} />);
    await screen.findByText("Failed to read the stored rows.");
  });

  // The panel and the form are keyed siblings: one key for both makes React keep stale copies of the form.
  it("keeps one edit form beside it, however often the page renders again", async () => {
    const view = renderWithStore(<SourceDetailPanel source={source()} />);
    await startOver();
    fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
    view.rerender(<SourceDetailPanel source={source()} />);
    view.rerender(<SourceDetailPanel source={source()} />);
    await waitFor(() => expect(stateMock.mock.calls.length).toBeGreaterThan(1));
    expect(screen.getAllByRole("region", { name: "Edit settings" })).toHaveLength(1);
    expect(screen.getAllByRole("region", { name: "Stored rows" })).toHaveLength(1);
  });

  it("is not there for a source that reads all rows", () => {
    renderWithStore(<SourceDetailPanel source={source({})} />);
    expect(screen.queryByRole("region", { name: "Stored rows" })).not.toBeInTheDocument();
    expect(stateMock).not.toHaveBeenCalled();
  });
});

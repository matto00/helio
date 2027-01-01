// HEL-2279: the sync settings in the edit form of a SQL source, and what it asks before stored rows are removed. Only the network is
// mocked, so what is asserted is the PATCH the form really sends.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { fetchSqlSyncState } from "../services/sqlSyncService";
import { confirm, save, type } from "../test/editSettingsActions";
import type { SqlSource } from "../types/dataSource";
import { EditSourceSettings } from "./EditSourceSettings";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../services/sqlSyncService", () => ({ fetchSqlSyncState: jest.fn() }));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
}));

const patchMock = jest.mocked(patchSourceConfig);
const stateMock = jest.mocked(fetchSqlSyncState);

const source = (sync: object = {}) =>
  ({
    id: "src-2",
    name: "Orders",
    type: "sql",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    inferredSchema: [
      { name: "id", displayName: "Id", dataType: "integer", nullable: false },
      { name: "updated_at", displayName: "Updated At", dataType: "timestamp", nullable: false },
    ],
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

const incremental = () => source({ syncMode: "incremental", cursorColumn: "id" });

const stored = (storedRows: number) => ({
  syncMode: "incremental" as const,
  cursorColumn: "id",
  storedRows,
  droppedRows: 0,
  moreRowsWaiting: false,
  olderRowsUnread: false,
});

const show = (edited: SqlSource) =>
  renderWithStore(<EditSourceSettings source={edited} onClose={jest.fn()} />);
const radio = (name: string) => screen.getByRole("radio", { name });
const chooseColumn = (name: string) => {
  fireEvent.click(screen.getByRole("combobox", { name: "Column that shows which rows are new" }));
  fireEvent.click(screen.getByRole("option", { name }));
};
const question = () => screen.queryByRole("radiogroup", { name: /stored rows\?$/ });
/** A changed query is saved only after the state is read again, so the confirmation comes a moment later. */
const confirmWhenAsked = async () => {
  await screen.findByRole("button", { name: "Save and re-read" });
  confirm();
};
const sent = async () => {
  await waitFor(() => expect(patchMock).toHaveBeenCalled());
  return patchMock.mock.calls[0];
};

beforeEach(() => {
  jest.clearAllMocks();
  stateMock.mockResolvedValue(stored(5));
  patchMock.mockResolvedValue({ source: incremental() });
});

describe("the sync settings of a SQL source", () => {
  it("switches to new rows only with its column, asking for the column first", async () => {
    show(source());
    fireEvent.click(radio("Only new rows"));
    save();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Choose the column that shows which rows are new",
    );
    chooseColumn("updated_at");
    save();
    confirm();
    expect(await sent()).toEqual([
      "src-2",
      { syncMode: "incremental", cursorColumn: "updated_at" },
    ]);
    expect(stateMock).not.toHaveBeenCalled();
  });

  it("asks what happens to stored rows when the query changed, keeping them unless told", async () => {
    show(incremental());
    await waitFor(() => expect(stateMock).toHaveBeenCalled());
    expect(question()).not.toBeInTheDocument();
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 5 stored rows?");
    expect(radio("Keep them and go on from the last value")).toBeChecked();
    save();
    await confirmWhenAsked();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM u" }]);
  });

  it("removes the rows with the new query when chosen", async () => {
    show(incremental());
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 5 stored rows?");
    fireEvent.click(radio("Remove them and start over"));
    save();
    await confirmWhenAsked();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM u" }, true]);
  });

  it("asks no such question while nothing is stored", async () => {
    stateMock.mockResolvedValue(stored(0));
    show(incremental());
    type("Query", "SELECT * FROM u");
    await waitFor(() => expect(stateMock).toHaveBeenCalled());
    await Promise.resolve();
    expect(question()).not.toBeInTheDocument();
  });

  it("confirms another column with the number of rows stored now, then removes them", async () => {
    show(incremental());
    await waitFor(() => expect(stateMock).toHaveBeenCalled());
    stateMock.mockResolvedValue(stored(7));
    chooseColumn("updated_at");
    save();
    await screen.findByText(
      "Track another column? The 7 stored rows are removed, and the next run starts over with the newest rows.",
    );
    expect(patchMock).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Remove and save" }));
    expect(await sent()).toEqual(["src-2", { cursorColumn: "updated_at" }, true]);
  });

  it("confirms reading all rows again", async () => {
    show(incremental());
    fireEvent.click(radio("All rows"));
    save();
    await screen.findByText(
      "Read all rows again? The 5 stored rows are removed. Rows that no longer exist in your database can't be brought back.",
    );
    fireEvent.click(screen.getByRole("button", { name: "Remove and save" }));
    expect(await sent()).toEqual(["src-2", { syncMode: "replace", cursorColumn: null }, true]);
  });

  it("asks only about the re-read when a column change removes nothing", async () => {
    stateMock.mockResolvedValue(stored(0));
    show(incremental());
    chooseColumn("updated_at");
    save();
    await screen.findByRole("button", { name: "Save and re-read" });
    confirm();
    expect(await sent()).toEqual(["src-2", { cursorColumn: "updated_at" }]);
  });

  it("speaks of one stored row in the singular", async () => {
    stateMock.mockResolvedValue(stored(1));
    show(incremental());
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 1 stored row?");
    chooseColumn("updated_at");
    save();
    await screen.findByText(
      "Track another column? The 1 stored row is removed, and the next run starts over with the newest rows.",
    );
    fireEvent.click(screen.getByRole("button", { name: "Back to editing" }));
    fireEvent.click(radio("All rows"));
    save();
    await screen.findByText(
      "Read all rows again? The 1 stored row is removed. Rows that no longer exist in your database can't be brought back.",
    );
  });

  it("states the row cap's limit for the chosen rows", () => {
    show(source());
    expect(
      screen.getByText(
        "Most rows a run reads from this source (1 to 25000). Leave empty for the default.",
      ),
    ).toBeInTheDocument();
    fireEvent.click(radio("Only new rows"));
    expect(
      screen.getByText(
        "Most rows one run reads from your database, at most 10,000. Leave empty for the default.",
      ),
    ).toBeInTheDocument();
  });

  it("points to the refresh when no column is known", () => {
    show({ ...source(), inferredSchema: [] });
    fireEvent.click(radio("Only new rows"));
    expect(
      screen.getByRole("combobox", { name: "Column that shows which rows are new" }),
    ).toHaveTextContent("Refresh the source first");
  });

  it("says columns are added when the query changes and the rows are kept", async () => {
    show(incremental());
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 5 stored rows?");
    save();
    expect(
      await screen.findByText(
        "Changing this re-reads the source and adds new columns to its list.",
      ),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to editing" }));
    fireEvent.click(radio("Remove them and start over"));
    save();
    expect(
      await screen.findByText("Changing this re-reads the source and re-detects its column types."),
    ).toBeInTheDocument();
  });

  it("asks on Save about rows stored after the form opened, then goes on with the choice", async () => {
    stateMock.mockResolvedValue(stored(0));
    show(incremental());
    await waitFor(() => expect(stateMock).toHaveBeenCalled());
    type("Query", "SELECT * FROM u");
    stateMock.mockResolvedValue(stored(3));
    save();
    await screen.findByText("What should happen to the 3 stored rows?");
    const keep = radio("Keep them and go on from the last value");
    expect(keep).toBeChecked();
    await waitFor(() => expect(keep).toHaveFocus());
    expect(screen.queryByRole("button", { name: "Save and re-read" })).not.toBeInTheDocument();
    stateMock.mockResolvedValue(stored(4));
    save();
    await screen.findByText("Changing this re-reads the source and adds new columns to its list.");
    confirm();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM u" }]);
  });

  it("does not save a new query while the stored rows cannot be read", async () => {
    stateMock.mockRejectedValue(new Error("down"));
    show(incremental());
    type("Query", "SELECT * FROM u");
    save();
    await screen.findByText("Failed to read the stored rows.");
    expect(screen.queryByRole("button", { name: "Save and re-read" })).not.toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
  });

  // What is sent is what the form shows: a change under an open confirmation, or during the read, ends that save.
  const confirmation = () => screen.queryByRole("button", { name: "Save and re-read" });
  const chooseRemove = async () => {
    show(incremental());
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 5 stored rows?");
    fireEvent.click(radio("Remove them and start over"));
  };

  it("closes the confirmation when the choice goes back to keep, and then removes nothing", async () => {
    await chooseRemove();
    save();
    await screen.findByRole("button", { name: "Save and re-read" });
    fireEvent.click(radio("Keep them and go on from the last value"));
    expect(confirmation()).not.toBeInTheDocument();
    save();
    await confirmWhenAsked();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM u" }]);
  });

  it("ends the save when the choice changes while the rows are being counted", async () => {
    await chooseRemove();
    let answer: (state: ReturnType<typeof stored>) => void = () => {};
    stateMock.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)));
    save();
    fireEvent.click(radio("Keep them and go on from the last value"));
    answer(stored(5));
    await screen.findByRole("button", { name: "Save settings" });
    expect(confirmation()).not.toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
    save();
    await confirmWhenAsked();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM u" }]);
  });

  it("closes the confirmation when the query is edited", async () => {
    show(incremental());
    type("Query", "SELECT * FROM u");
    await screen.findByText("What should happen to the 5 stored rows?");
    save();
    await screen.findByRole("button", { name: "Save and re-read" });
    type("Query", "SELECT * FROM v");
    expect(confirmation()).not.toBeInTheDocument();
    save();
    await confirmWhenAsked();
    expect(await sent()).toEqual(["src-2", { query: "SELECT * FROM v" }]);
  });

  it("closes the removal confirmation when the column is put back", async () => {
    show(incremental());
    chooseColumn("updated_at");
    save();
    await screen.findByRole("button", { name: "Remove and save" });
    chooseColumn("id");
    expect(screen.queryByRole("button", { name: "Remove and save" })).not.toBeInTheDocument();
    expect(patchMock).not.toHaveBeenCalled();
  });

  it("sends nothing when the stored rows cannot be read", async () => {
    show(incremental());
    await waitFor(() => expect(stateMock).toHaveBeenCalled());
    stateMock.mockRejectedValue(new Error("down"));
    chooseColumn("updated_at");
    save();
    await screen.findByText("Failed to read the stored rows.");
    expect(patchMock).not.toHaveBeenCalled();
  });
});

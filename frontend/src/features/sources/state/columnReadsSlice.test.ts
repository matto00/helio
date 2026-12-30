// HEL-2321 D6a: what the loaded source list holds after a column read whose list fetch fails, or ends after sign-out. The real store and
// config-edit service; only the network is mocked.

import { httpClient } from "../../../services/httpClient";
import { store } from "../../../store/store";
import { clearAuth } from "../../auth/state/authSlice";
import { fetchSources as listRequest, refreshSource } from "../services/dataSourceService";
import { bqQuery, bqTable, snowflake } from "../test/warehouseFixtures";
import type { DataSource } from "../types/dataSource";
import { readColumns, saveAndReadColumns } from "./columnReadsSlice";
import { deleteSource, fetchSources } from "./sourcesSlice";

jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn(),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  refreshSource: jest.fn(),
}));

const listMock = jest.mocked(listRequest);
const refreshMock = jest.mocked(refreshSource);
const patch = jest.spyOn(httpClient, "patch");

const other = bqTable;
const field = (name: string) => ({ name, displayName: name, dataType: "string", nullable: true });
const withColumns = <T extends DataSource>(source: T, name: string): T => ({
  ...source,
  inferredSchema: [field(name)],
});

const list = () => store.getState().sources;
function load(source: DataSource) {
  store.dispatch(fetchSources.fulfilled([source, other], "seed"));
}

beforeEach(() => {
  store.dispatch(clearAuth());
  listMock.mockReset().mockRejectedValue(new Error("Network Error"));
  refreshMock.mockReset();
  patch.mockReset();
});

describe("a column read whose list fetch fails", () => {
  it("puts the refresh's answer into the list after a re-read", async () => {
    const read = withColumns(snowflake, "read");
    refreshMock.mockResolvedValue(read);
    load(snowflake);
    await store.dispatch(readColumns(snowflake, "reread"));
    expect(list().items).toEqual([read, other]);
    expect(list().status).toBe("succeeded");
  });

  it("puts the refresh's columns in after a Snowflake save", async () => {
    const read = withColumns(snowflake, "read");
    patch.mockResolvedValue({ data: { source: snowflake } });
    refreshMock.mockResolvedValue(read);
    load(snowflake);
    await store.dispatch(saveAndReadColumns(snowflake, { query: "SELECT 3" }));
    expect(list().items).toEqual([read, other]);
  });

  it("puts in the columns a BigQuery save answers beside its source", async () => {
    const saved = { ...bqQuery, inferredSchema: [], config: { ...bqQuery.config, query: "S" } };
    patch.mockResolvedValue({
      data: { source: saved, inferredSchema: { fields: [field("new")] } },
    });
    load(bqQuery);
    await store.dispatch(saveAndReadColumns(bqQuery, { query: "S" }));
    expect(list().items).toEqual([withColumns(saved, "new"), other]);
    // What a form opened again says: the columns were found, though the source in the answer itself holds none.
    expect(store.getState().columnReads.entries[bqQuery.id]?.outcome).toEqual({ kind: "read" });
  });

  it("puts in the saved source when the read after the save failed", async () => {
    const saved = { ...snowflake, config: { ...snowflake.config, query: "SELECT 3" } };
    patch.mockResolvedValue({ data: { source: saved } });
    refreshMock.mockRejectedValue(new Error("busy"));
    load(snowflake);
    await store.dispatch(saveAndReadColumns(snowflake, { query: "SELECT 3" }));
    expect(list().items).toEqual([saved, other]);
  });

  it("GUARD: writes nothing without a successful answer", async () => {
    refreshMock.mockRejectedValue(new Error("busy"));
    patch.mockRejectedValue(new Error("Network Error"));
    load(snowflake);
    const before = list().items;
    await store.dispatch(readColumns(snowflake, "reread"));
    await expect(store.dispatch(saveAndReadColumns(snowflake, { query: "S" }))).rejects.toThrow();
    expect(list().items).toBe(before);
  });

  it("GUARD: does not bring back a source that left the list", async () => {
    refreshMock.mockImplementation(async () => {
      store.dispatch(deleteSource.fulfilled(snowflake.id, "gone", snowflake.id));
      return snowflake;
    });
    load(snowflake);
    await store.dispatch(readColumns(snowflake, "reread"));
    expect(list().items).toEqual([other]);
  });
});

it("GUARD: a list that arrives after sign-out is not written", async () => {
  refreshMock.mockResolvedValue(snowflake);
  listMock.mockImplementation(async () => {
    store.dispatch(clearAuth());
    return [snowflake, other];
  });
  load(snowflake);
  await store.dispatch(readColumns(snowflake, "reread"));
  expect(list().items).toEqual([]);
});

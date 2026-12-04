// Per-thunk reducer + thunk sub-suites — matches
// `pipelinesSlice.test.ts`'s structure.

import {
  clearAgentMemoryThunk,
  deleteAgentMemoryEntryThunk,
  fetchAgentMemory,
  fetchPreferences,
  savePreferences,
} from "./settingsSlice";
import * as settingsService from "../services/settingsService";
import { testEntry, testPreferences } from "../test/settingsSliceFixtures";

jest.mock("../services/settingsService", () =>
  require("../test/settingsSliceMockFactories").settingsServiceMock(),
);

jest.mock("../services/apiTokenService", () =>
  require("../test/settingsSliceMockFactories").apiTokenServiceMock(),
);

const getPreferencesMock = jest.mocked(settingsService.getPreferences);
const putPreferencesMock = jest.mocked(settingsService.putPreferences);
const listAgentMemoryMock = jest.mocked(settingsService.listAgentMemory);
const deleteAgentMemoryEntryMock = jest.mocked(settingsService.deleteAgentMemoryEntry);
const clearAgentMemoryMock = jest.mocked(settingsService.clearAgentMemory);

beforeEach(() => {
  jest.resetAllMocks();
});

describe("fetchPreferences thunk", () => {
  it("dispatches fulfilled with preferences on success", async () => {
    getPreferencesMock.mockResolvedValueOnce(testPreferences);

    const dispatch = jest.fn();
    const thunk = fetchPreferences();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "settings/fetchPreferences/fulfilled",
    );
    expect(fulfilledCall?.[0].payload).toEqual(testPreferences);
  });

  it("dispatches rejected on service error", async () => {
    getPreferencesMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = fetchPreferences();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(calls.some(([action]) => action.type === "settings/fetchPreferences/rejected")).toBe(
      true,
    );
  });
});

describe("savePreferences thunk", () => {
  it("calls settingsService.putPreferences with the request payload", async () => {
    putPreferencesMock.mockResolvedValueOnce(testPreferences);

    const dispatch = jest.fn();
    const request = {
      defaultSeriesColors: ["#ff0000"],
      defaultPanelStyle: { background: "#111111" },
      namingConventions: { titleCase: true },
      extras: { favoriteChart: "bar" },
    };
    const thunk = savePreferences(request);
    await thunk(dispatch, jest.fn(), undefined);

    expect(putPreferencesMock).toHaveBeenCalledWith(request);
  });

  it("dispatches rejected on service error", async () => {
    putPreferencesMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = savePreferences({
      defaultSeriesColors: null,
      defaultPanelStyle: null,
      namingConventions: null,
      extras: null,
    });
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(calls.some(([action]) => action.type === "settings/savePreferences/rejected")).toBe(
      true,
    );
  });
});

describe("fetchAgentMemory thunk", () => {
  it("dispatches fulfilled with the entry list on success", async () => {
    listAgentMemoryMock.mockResolvedValueOnce([testEntry]);

    const dispatch = jest.fn();
    const thunk = fetchAgentMemory();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "settings/fetchAgentMemory/fulfilled",
    );
    expect(fulfilledCall?.[0].payload).toEqual([testEntry]);
  });

  it("dispatches rejected on service error", async () => {
    listAgentMemoryMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = fetchAgentMemory();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(calls.some(([action]) => action.type === "settings/fetchAgentMemory/rejected")).toBe(
      true,
    );
  });
});

describe("deleteAgentMemoryEntryThunk", () => {
  it("calls settingsService.deleteAgentMemoryEntry and resolves with the deleted id", async () => {
    deleteAgentMemoryEntryMock.mockResolvedValueOnce(undefined);

    const dispatch = jest.fn();
    const thunk = deleteAgentMemoryEntryThunk("mem-1");
    await thunk(dispatch, jest.fn(), undefined);

    expect(deleteAgentMemoryEntryMock).toHaveBeenCalledWith("mem-1");
    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "settings/deleteAgentMemoryEntry/fulfilled",
    );
    expect(fulfilledCall?.[0].payload).toBe("mem-1");
  });

  it("dispatches rejected on service error", async () => {
    deleteAgentMemoryEntryMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = deleteAgentMemoryEntryThunk("mem-1");
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(
      calls.some(([action]) => action.type === "settings/deleteAgentMemoryEntry/rejected"),
    ).toBe(true);
  });
});

describe("clearAgentMemoryThunk", () => {
  it("calls settingsService.clearAgentMemory on success", async () => {
    clearAgentMemoryMock.mockResolvedValueOnce(undefined);

    const dispatch = jest.fn();
    const thunk = clearAgentMemoryThunk();
    await thunk(dispatch, jest.fn(), undefined);

    expect(clearAgentMemoryMock).toHaveBeenCalledTimes(1);
    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(calls.some(([action]) => action.type === "settings/clearAgentMemory/fulfilled")).toBe(
      true,
    );
  });

  it("dispatches rejected on service error", async () => {
    clearAgentMemoryMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = clearAgentMemoryThunk();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(calls.some(([action]) => action.type === "settings/clearAgentMemory/rejected")).toBe(
      true,
    );
  });
});

import { configureStore, type Middleware, type UnknownAction } from "@reduxjs/toolkit";

import { fetchPanels as fetchPanelsRequest } from "../services/panelService";
import { fetchPanels } from "./panelThunks";
import { panelsReducer } from "./panelsSlice";

// HEL-2135 D2: `fetchPanels` refuses a missing dashboard id before any request, dispatches no pending/rejected action (so
// the panels already held are untouched) and reports it once on the console naming the id. The original sighting was never
// reproduced; this proves only that a missing id cannot leave through this thunk.

jest.mock("../services/panelService", () => ({ fetchPanels: jest.fn() }));
const fetchRequest = jest.mocked(fetchPanelsRequest);

function makeStore() {
  const seen: string[] = [];
  const recorder = () => (next: (a: unknown) => unknown) => (action: unknown) => {
    seen.push((action as UnknownAction).type);
    return next(action);
  };
  const store = configureStore({
    reducer: { panels: panelsReducer } as never,
    middleware: (getDefault) =>
      getDefault({ serializableCheck: false, immutableCheck: false }).concat(
        recorder as unknown as Middleware,
      ),
  });
  return { store, seen };
}

const MISSING: Array<[string, unknown]> = [
  ["undefined", undefined],
  ["null", null],
  ["an empty string", ""],
  ['the string "undefined"', "undefined"],
  ['the string "null"', "null"],
];

describe("fetchPanels with a missing dashboard id", () => {
  let consoleError: jest.SpyInstance;
  beforeEach(() => {
    fetchRequest.mockReset();
    consoleError = jest.spyOn(console, "error").mockImplementation(() => undefined);
  });
  afterEach(() => consoleError.mockRestore());

  it.each(MISSING)(
    "sends no request, fires no lifecycle action and logs once for %s",
    async (_label, value) => {
      const { store, seen } = makeStore();
      const before = (store.getState() as { panels: unknown }).panels;
      await (store.dispatch as (a: unknown) => Promise<unknown>)(fetchPanels(value as string));
      expect(fetchRequest).not.toHaveBeenCalled();
      expect(seen.filter((t) => t.startsWith("panels/fetchPanels/"))).toEqual([]);
      expect((store.getState() as { panels: unknown }).panels).toBe(before);
      expect(consoleError).toHaveBeenCalledTimes(1);
      expect(String(consoleError.mock.calls[0][0])).toMatch(/missing dashboard id/i);
    },
  );

  it("still fetches for a real id", async () => {
    fetchRequest.mockResolvedValue([]);
    const { store } = makeStore();
    await (store.dispatch as (a: unknown) => Promise<unknown>)(fetchPanels("d1"));
    expect(fetchRequest).toHaveBeenCalledWith("d1");
    expect(consoleError).not.toHaveBeenCalled();
  });
});

// HEL-514 D6: the reopen state resets on sign-out like the rest of the `sources` slice (the real root reducer), and the shared open
// rule is derived from the open flag OR a reopen saved for the current pathname.

import { clearAuth } from "../../auth/state/authSlice";
import { store } from "../../../store/store";
import { reopenFor, selectAddSourceOpen, type AddSourceReopen } from "./addSourceReopen";
import { setAddSourceReopen } from "./sourcesSlice";

const reopen: AddSourceReopen = {
  brandId: "google_sheets",
  values: { name: "B", connectorId: null, spreadsheet: "abc", tab: "T", range: "A1:B2" },
  returnPath: "/sources?x=1",
  nested: false,
  savedAt: 1,
};
const state = (
  over: Partial<{ addModalOpen: boolean; addSourceReopen: AddSourceReopen | null }>,
) => ({
  sources: { addModalOpen: false, addSourceReopen: null, ...over },
});

describe("addSourceReopen", () => {
  it("a sign-out (clearAuth) clears it through the real root reducer", () => {
    store.dispatch(setAddSourceReopen(reopen));
    expect(store.getState().sources.addSourceReopen).not.toBeNull();
    store.dispatch(clearAuth());
    expect(store.getState().sources.addSourceReopen).toBeNull();
  });

  it("selectAddSourceOpen: the open flag, or a reopen whose PATHNAME is the current one (the search is ignored)", () => {
    expect(selectAddSourceOpen(state({}), "/sources")).toBe(false);
    expect(selectAddSourceOpen(state({ addModalOpen: true }), "/anywhere")).toBe(true);
    expect(selectAddSourceOpen(state({ addSourceReopen: reopen }), "/sources")).toBe(true);
    expect(selectAddSourceOpen(state({ addSourceReopen: reopen }), "/pipelines")).toBe(false);
  });

  it("reopenFor returns the reopen only on its route", () => {
    expect(reopenFor(reopen, "/sources")).toBe(reopen);
    expect(reopenFor(reopen, "/sources/abc")).toBeNull();
    expect(reopenFor(null, "/sources")).toBeNull();
  });
});

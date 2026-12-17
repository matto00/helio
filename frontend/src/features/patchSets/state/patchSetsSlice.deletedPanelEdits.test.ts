import { waitFor } from "@testing-library/react";

import { store } from "../../../store/store";
import { fetchPanels as fetchPanelsRequest } from "../../panels/services/panelService";
import { accumulatePanelUpdate, fetchPanels } from "../../panels/state/panelsSlice";
import { makeTextPanel } from "../../../test/panelFixtures";
import { applyPatchSet as applyPatchSetRequest } from "../services/patchSetService";
import type { PatchSet } from "../types/patchSet";
import { applyPatchSet } from "./patchSetsSlice";

// HEL-2171 AC2: a change set applied from the review page deletes panel A while A and B have staged title edits. The real
// `applyPatchSet` thunk refreshes the loaded dashboard's panels (mark stale, then a panel-list read without A), and that
// read drops A's staged edit, so the next batch no longer names a deleted panel. B's edit stays.

jest.mock("../services/patchSetService", () => ({
  ...jest.requireActual("../services/patchSetService"),
  applyPatchSet: jest.fn(),
}));
jest.mock("../../panels/services/panelService", () => ({
  ...jest.requireActual("../../panels/services/panelService"),
  fetchPanels: jest.fn(),
}));

const dispatch = store.dispatch as unknown as (a: unknown) => Promise<unknown>;
const panelA = makeTextPanel({ id: "A", dashboardId: "d1", title: "Alpha" });
const panelB = makeTextPanel({ id: "B", dashboardId: "d1", title: "Beta" });

describe("applyPatchSet that deletes a panel with a staged edit", () => {
  beforeEach(() => jest.resetAllMocks());

  it("drops that panel's staged edit and keeps the other panel's", async () => {
    jest.mocked(fetchPanelsRequest).mockResolvedValueOnce([panelA, panelB]);
    await dispatch(fetchPanels("d1"));
    store.dispatch(accumulatePanelUpdate({ panelId: "A", fields: { title: "A2" } }));
    store.dispatch(accumulatePanelUpdate({ panelId: "B", fields: { title: "B2" } }));
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);

    jest.mocked(fetchPanelsRequest).mockResolvedValueOnce([panelB]);
    jest.mocked(applyPatchSetRequest).mockResolvedValue({
      edits: [
        {
          index: 0,
          status: "applied",
          priorState: { id: "A", dashboardId: "d1" },
          resultingState: null,
        },
      ],
      applicationId: "app-1",
    } as never);
    const patchSet = {
      edits: [{ target: { kind: "panel", id: "A" }, op: "delete" }],
    } as unknown as PatchSet;
    await dispatch(applyPatchSet(patchSet));

    await waitFor(() => expect(fetchPanelsRequest).toHaveBeenCalledTimes(2));
    await waitFor(() =>
      expect(Object.keys(store.getState().panels.pendingPanelUpdates)).toEqual(["B"]),
    );
  });
});

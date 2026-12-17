// HEL-2043 (evaluation-5 survey): the assistant refetches the open dashboard's panels after an apply or an Undo. A title or
// appearance the reader staged (Enter in the title field, Save panel settings) is still in `pendingPanelUpdates` and is sent
// by the next flush, so the list read must show it again: replacing the items with the server copy alone made the screen
// show the applied (or undone) state while the flush later wrote the staged one over it.

import { accumulatePanelUpdate, fetchPanels, panelsReducer } from "./panelsSlice";
import { makeOutputPanel } from "../../../test/panelFixtures";

const stored = makeOutputPanel({ id: "panel-1", dashboardId: "dashboard-1", title: "Orders" });
const other = makeOutputPanel({ id: "panel-2", dashboardId: "dashboard-1", title: "Total" });

function stagedThenRefetched(serverTitle: string) {
  const loaded = panelsReducer(
    undefined,
    fetchPanels.fulfilled([stored, other], "r1", "dashboard-1"),
  );
  const staged = panelsReducer(
    loaded,
    accumulatePanelUpdate({ panelId: "panel-1", fields: { title: "Typed title" } }),
  );
  return panelsReducer(
    staged,
    fetchPanels.fulfilled([{ ...stored, title: serverTitle }, other], "r2", "dashboard-1"),
  );
}

describe("a panel list read while a staged edit is pending", () => {
  it("keeps showing the staged title, so the flush writes what the screen shows", () => {
    const state = stagedThenRefetched("Renamed by the assistant");
    expect(state.items.find((p) => p.id === "panel-1")?.title).toBe("Typed title");
    expect(state.pendingPanelUpdates["panel-1"]?.title).toBe("Typed title");
  });

  it("leaves a panel with nothing staged exactly as the server sent it", () => {
    const state = stagedThenRefetched("Renamed by the assistant");
    expect(state.items.find((p) => p.id === "panel-2")?.title).toBe("Total");
  });

  it("takes the server copy when nothing is staged", () => {
    const loaded = panelsReducer(undefined, fetchPanels.fulfilled([stored], "r1", "dashboard-1"));
    const next = panelsReducer(
      loaded,
      fetchPanels.fulfilled([{ ...stored, title: "Server title" }], "r2", "dashboard-1"),
    );
    expect(next.items[0].title).toBe("Server title");
  });
});

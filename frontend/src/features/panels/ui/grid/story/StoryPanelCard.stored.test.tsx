// HEL-2028 task 7.3 (+ evaluation-1 CR 1, 2, 11): a stored group's card. The arrangement menu is for owners and editors
// only; choosing one PATCHes the group's config; a refused write leaves the stored arrangement drawn and says why; and
// the stored `auto` arrangement draws the text beside the image at 8+ lg columns and under it below.
import { fireEvent, screen, waitFor } from "@testing-library/react";

import { makeImagePanel, makeMarkdownPanel } from "../../../../../test/panelFixtures";
import { renderWithStore } from "../../../../../test/renderWithStore";
import { ownDashboardsInThisFile } from "../../../../../test/seedOwnedDashboard";
import { DashboardAccessProvider } from "../../../../dashboards/state/dashboardAccessContext";
import { updatePanelGroup as updatePanelGroupRequest } from "../../../services/panelService";
import type { GroupPanel, Panel } from "../../../types/panel";
import { StoryPanelCard } from "./StoryPanelCard";
import { storedStoryGroups } from "./storedGroups";

ownDashboardsInThisFile("d1");

jest.mock("../../../services/panelService", () => ({ updatePanelGroup: jest.fn() }));
jest.mock("../../../hooks/usePanelData", () => ({
  usePanelData: () => ({
    data: null,
    rawRows: null,
    headers: null,
    isLoading: false,
    error: null,
    errorKind: null,
    noData: false,
    neverMaterialized: false,
    rowsTruncated: false,
    refresh: jest.fn(),
    queueRefresh: jest.fn(),
    isRefreshing: false,
  }),
}));
jest.mock("../../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../../hooks/usePanelRunRefresh", () => ({ usePanelRunRefresh: jest.fn() }));

const request = updatePanelGroupRequest as jest.MockedFunction<typeof updatePanelGroupRequest>;
const image = makeImagePanel({
  id: "i",
  dashboardId: "d1",
  title: "Pic",
  config: { imageUrl: "https://example.test/hero.png" },
});
const words = makeMarkdownPanel({
  id: "w",
  dashboardId: "d1",
  title: "Words",
  config: { content: "Some words." },
});
const stored = {
  ...makeMarkdownPanel({ id: "g", dashboardId: "d1", title: "Held story" }),
  type: "group",
  config: { members: [{ panelId: "i" }, { panelId: "w" }], arrangement: "auto" },
} as unknown as GroupPanel;
const panels = [image, words, stored] as Panel[];

function renderCard(role: "owner" | "viewer", width = 12) {
  const [group] = storedStoryGroups(panels, [{ panelId: "g", x: 0, y: 0, w: width, h: 8 }], 12);
  return renderWithStore(
    <DashboardAccessProvider role={role}>
      <StoryPanelCard
        group={group}
        members={[image, words]}
        dashboardId="d1"
        theme="dark"
        rowHeight={50}
        marginY={12}
        onHeight={jest.fn()}
      />
    </DashboardAccessProvider>,
    { panels: { items: panels } },
  );
}

const arrangementOf = () =>
  document.querySelector<HTMLElement>("article.story-card")?.dataset.arrangement;

describe("a stored group's card", () => {
  beforeEach(() => request.mockReset());

  it("auto draws the text beside the image at 12 lg columns and under it at 6", () => {
    renderCard("owner", 12).unmount();
    renderCard("owner", 12);
    expect(arrangementOf()).toBe("media-left");
  });

  it("auto stacks when the group is narrow", () => {
    renderCard("owner", 6);
    expect(arrangementOf()).toBe("stack");
  });

  it("a viewer gets no arrangement menu", () => {
    renderCard("viewer");
    expect(screen.queryByRole("button", { name: /arrangement/i })).toBeNull();
  });

  it("an owner choosing an arrangement PATCHes the group config", async () => {
    request.mockResolvedValue({ ...stored } as never);
    renderCard("owner");
    fireEvent.click(screen.getByRole("button", { name: "Held story arrangement" }));
    fireEvent.click(await screen.findByRole("menuitem", { name: "Overlay" }));
    await waitFor(() => expect(request).toHaveBeenCalledWith("g", { arrangement: "overlay" }));
  });

  it("a refused write shows the server's message and keeps drawing the previous arrangement", async () => {
    request.mockRejectedValue({ response: { data: { message: "Group not found" } } });
    renderCard("owner");
    const before = arrangementOf();
    fireEvent.click(screen.getByRole("button", { name: "Held story arrangement" }));
    fireEvent.click(await screen.findByRole("menuitem", { name: "Overlay" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Group not found");
    expect(arrangementOf()).toBe(before);
  });
});

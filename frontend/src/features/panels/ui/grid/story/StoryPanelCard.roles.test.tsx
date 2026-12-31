// HEL-2028 skeptic-final-1: a stored group places its members by ROLE, whatever the config order (config order only
// breaks ties inside a role): headline strip first, then the hero and body, then the supporting row, then the detail.
// A supporting member is sized by its kind, never a fixed chart-sized slot.
import { screen } from "@testing-library/react";

import {
  makeImagePanel,
  makeMarkdownPanel,
  makeOutputPanel,
} from "../../../../../test/panelFixtures";
import { getOutputById } from "../../../../pipelines/services/outputService";
import { renderWithStore } from "../../../../../test/renderWithStore";
import { ownDashboardsInThisFile } from "../../../../../test/seedOwnedDashboard";
import { DashboardAccessProvider } from "../../../../dashboards/state/dashboardAccessContext";
import type { GroupPanel, Panel } from "../../../types/panel";
import type { GroupRole } from "../../../types/panelConfigs";
import { StoryPanelCard } from "./StoryPanelCard";
import { storedStoryGroups } from "./storedGroups";

ownDashboardsInThisFile("d1");

jest.mock("../../../services/panelService", () => ({ updatePanelGroup: jest.fn() }));
jest.mock("../../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../../pipelines/services/outputService"),
  getOutputById: jest.fn(),
}));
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

const text = (id: string) =>
  makeMarkdownPanel({ id, dashboardId: "d1", title: id, config: { content: `${id} words` } });

function renderGroup(
  members: Panel[],
  roles: Record<string, GroupRole | undefined>,
  width = 12,
): Element[] {
  const group = {
    ...makeMarkdownPanel({ id: "g", dashboardId: "d1", title: "Held" }),
    type: "group",
    config: {
      members: members.map((m) => ({ panelId: m.id, role: roles[m.id] })),
      arrangement: "auto",
    },
  } as unknown as GroupPanel;
  const [story] = storedStoryGroups(
    [...members, group],
    [{ panelId: "g", x: 0, y: 0, w: width, h: 8 }],
    12,
  );
  renderWithStore(
    <DashboardAccessProvider role="owner">
      <StoryPanelCard
        group={story}
        members={members}
        dashboardId="d1"
        theme="dark"
        rowHeight={50}
        marginY={12}
        onHeight={jest.fn()}
      />
    </DashboardAccessProvider>,
    { panels: { items: [...members, group] } },
  );
  return Array.from(document.querySelectorAll("[data-story-member], [data-story-media]"));
}
const idOf = (el: Element) =>
  (el as HTMLElement).dataset.storyMember ?? (el as HTMLElement).dataset.storyMedia;

describe("a stored group's live members (HEL-2258)", () => {
  it("shows Live on the member whose Output is live, and only there", async () => {
    jest.mocked(getOutputById).mockImplementation((id) =>
      Promise.resolve({
        id,
        pipelineId: "pipe-1",
        ownerId: "u1",
        name: id,
        kind: "table",
        config: {},
        schema: [],
        createdAt: "",
        updatedAt: "",
        live: id === "story-live",
      }),
    );
    const out = (id: string, outputId: string) =>
      makeOutputPanel({ id, dashboardId: "d1", title: id, config: { outputId } });
    renderGroup([out("fast", "story-live"), out("slow", "story-slow")], {});

    const badge = await screen.findByText("Live");
    expect(badge.closest("[data-story-member]")).toHaveAttribute("data-story-member", "fast");
    expect(screen.getAllByText("Live")).toHaveLength(1);
  });
});

describe("a stored group places members by role", () => {
  it("config order detail, supporting, supporting, headline draws headline, supporting row, detail", () => {
    const drawn = renderGroup([text("detail"), text("supA"), text("supB"), text("head")], {
      detail: "detail",
      supA: "supporting",
      supB: "supporting",
      head: "headline",
    });
    expect(drawn.map(idOf)).toEqual(["head", "supA", "supB", "detail"]);
  });

  it("the supporting members share one row, and each is sized by its kind (text), not a chart-sized slot", () => {
    const drawn = renderGroup([text("detail"), text("supA"), text("supB"), text("head")], {
      detail: "detail",
      supA: "supporting",
      supB: "supporting",
      head: "headline",
    });
    const [supA, supB] = drawn.filter((el) => idOf(el)?.startsWith("sup"));
    expect(supA.parentElement).toBe(supB.parentElement);
    expect(supA.parentElement).toHaveClass("story-card__supporting");
    expect((supA as HTMLElement).dataset.role).toBe("text");
    expect((supB as HTMLElement).dataset.role).toBe("text");
  });

  it("image + markdown + headline draws the headline above the hero and the body", () => {
    const img = makeImagePanel({
      id: "img",
      dashboardId: "d1",
      title: "img",
      config: { imageUrl: "https://example.test/hero.png" },
    });
    const drawn = renderGroup([img, text("body"), text("head")], {
      img: "hero",
      body: "body",
      head: "headline",
    });
    expect(drawn.map(idOf)).toEqual(["head", "img", "body"]);
  });
});

// POC story panels: a story opens in the same fullscreen dialog a single panel uses (`Modal size="full"`,
// `.panel-fullscreen-overlay`), from its Fullscreen button or a click on the card; it closes on Escape/close and returns
// focus to the story card; and its members' full-size views come from the members' existing data instances (the rule
// `PanelFullscreenOverlay` is built around: opening fullscreen never starts a second fetch for the same panel).
import { fireEvent, screen, within } from "@testing-library/react";

import { makeImagePanel, makeMarkdownPanel } from "../../../../../test/panelFixtures";
import { renderWithStore } from "../../../../../test/renderWithStore";
import { ownDashboardsInThisFile } from "../../../../../test/seedOwnedDashboard";
import type { Panel } from "../../../types/panel";
import { StoryPanelCard } from "./StoryPanelCard";
import type { StoryGroup } from "./storyGroups";

ownDashboardsInThisFile("d1");

// Counts mounted data instances per panel: each `usePanelData` call site that mounts adds one.
const mounts = new Map<string, number>();
jest.mock("../../../hooks/usePanelData", () => ({
  usePanelData: (panel: { id: string }) => {
    const ReactActual = jest.requireActual<typeof import("react")>("react");
    ReactActual.useEffect(() => {
      mounts.set(panel.id, (mounts.get(panel.id) ?? 0) + 1);
      return () => {
        mounts.set(panel.id, (mounts.get(panel.id) ?? 0) - 1);
      };
    }, [panel.id]);
    return {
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
    };
  },
}));
jest.mock("../../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../../hooks/usePanelRunRefresh", () => ({ usePanelRunRefresh: jest.fn() }));

const TITLE = "Rate cut ahead";
const textA = makeMarkdownPanel({
  id: "a",
  dashboardId: "d1",
  title: TITLE,
  config: { content: "First take." },
});
const textB = makeMarkdownPanel({
  id: "b",
  dashboardId: "d1",
  title: TITLE,
  config: { content: "Second take." },
});
const hero = makeImagePanel({
  id: "h",
  dashboardId: "d1",
  title: TITLE,
  config: { imageUrl: "https://example.test/hero.png" },
});

function group(members: Panel[]): StoryGroup {
  const ids = members.map((m) => m.id);
  return {
    key: `story:${ids[0]}`,
    normalizedTitle: "rate cut ahead",
    title: TITLE,
    memberIds: ids,
    readingOrderIds: ids,
    box: { x: 0, y: 0, w: 12, h: 8 },
  } as StoryGroup;
}

function renderStory(members: Panel[]) {
  return renderWithStore(
    <StoryPanelCard
      group={group(members)}
      members={members}
      dashboardId="d1"
      theme="dark"
      rowHeight={50}
      marginY={12}
      onHeight={jest.fn()}
    />,
    { panels: { items: members } },
  );
}

const storyDialog = () =>
  document.querySelector<HTMLDialogElement>("dialog.panel-fullscreen-overlay.story-fullscreen");

beforeEach(() => {
  mounts.clear();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

describe("story fullscreen (POC)", () => {
  it("opens from the story's Fullscreen button in the single-panel fullscreen dialog, title once, members laid out", async () => {
    renderStory([textA, textB]);
    expect(storyDialog()?.hasAttribute("open")).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: `Fullscreen ${TITLE}` }));
    const dialog = storyDialog() as HTMLDialogElement;
    expect(dialog.hasAttribute("open")).toBe(true);
    expect(dialog).toHaveAttribute("aria-label", `${TITLE} fullscreen`);
    // The title once: the dialog heading, no second heading inside the story.
    expect(within(dialog).getAllByRole("heading", { name: TITLE })).toHaveLength(1);
    const slots = dialog.querySelectorAll(".story-card__member .story-full__slot");
    expect(slots).toHaveLength(2);
    expect(await within(dialog).findByText("First take.")).toBeInTheDocument();
    expect(await within(dialog).findByText("Second take.")).toBeInTheDocument();
    // Each member keeps its own actions, and can be opened on its own.
    expect(
      within(dialog).getAllByRole("button", { name: `Open ${TITLE} text on its own` }),
    ).toHaveLength(2);
  });

  it("closes on Escape (the dialog's cancel) and returns focus to the story's Fullscreen button", () => {
    renderStory([textA, textB]);
    const trigger = screen.getByRole("button", { name: `Fullscreen ${TITLE}` });
    trigger.focus();
    fireEvent.click(trigger);
    const dialog = storyDialog() as HTMLDialogElement;
    fireEvent(dialog, new Event("cancel", { cancelable: true }));
    expect(dialog.hasAttribute("open")).toBe(false);
    expect(document.activeElement).toBe(trigger);
    // The full-size views are gone with it.
    expect(dialog.querySelector(".story-full__slot")).toBeNull();
  });

  it("opens from a click on the card, focusing the Fullscreen button first so closing returns to the card", () => {
    renderStory([textA, textB]);
    const card = document.querySelector(".story-card[data-story-key]") as HTMLElement;
    fireEvent.click(card.querySelector(".panel-grid-card__footer") as HTMLElement);
    const dialog = storyDialog() as HTMLDialogElement;
    expect(dialog.hasAttribute("open")).toBe(true);
    fireEvent.click(within(dialog).getByRole("button", { name: /close/i }));
    expect(dialog.hasAttribute("open")).toBe(false);
    expect(document.activeElement).toBe(
      screen.getByRole("button", { name: `Fullscreen ${TITLE}` }),
    );
  });

  it("a click on a control in the card (the arrangement menu) does not open it", () => {
    renderStory([hero, textA]);
    fireEvent.click(screen.getByRole("button", { name: `${TITLE} arrangement` }));
    expect(storyDialog()?.hasAttribute("open")).toBe(false);
  });

  it("opening it starts no second data instance for any member (the members' grid bodies feed it)", () => {
    renderStory([hero, textA, textB]);
    const before = Object.fromEntries(mounts);
    expect(before).toEqual({ a: 1, b: 1 });
    fireEvent.click(screen.getByRole("button", { name: `Fullscreen ${TITLE}` }));
    expect(Object.fromEntries(mounts)).toEqual(before);
    const dialog = storyDialog() as HTMLDialogElement;
    // A story with an image: the hero is laid out in the view, and the title is still only the dialog heading.
    expect(
      dialog.querySelector(".story-card__figure img, .story-card__figure .image-panel"),
    ).not.toBeNull();
    expect(within(dialog).getAllByRole("heading", { name: TITLE })).toHaveLength(1);
  });

  it("a click inside the open view (it is a DOM child of the card) does not reach the card's open-on-click", async () => {
    renderStory([textA, textB]);
    fireEvent.click(screen.getByRole("button", { name: `Fullscreen ${TITLE}` }));
    const dialog = storyDialog() as HTMLDialogElement;
    const inside = within(dialog).getAllByRole("toolbar")[0];
    inside.focus();
    fireEvent.click(await within(dialog).findByText("First take."));
    expect(document.activeElement).not.toBe(
      screen.getByRole("button", { name: `Fullscreen ${TITLE}` }),
    );
  });

  it("respects the story's chosen arrangement", () => {
    window.localStorage.setItem("helio.storyArrangement.d1.rate cut ahead", "media-left");
    try {
      renderStory([hero, textA]);
      fireEvent.click(screen.getByRole("button", { name: `Fullscreen ${TITLE}` }));
      const full = storyDialog()?.querySelector(".story-card--full") as HTMLElement;
      const card = document.querySelector(".story-card[data-story-key]") as HTMLElement;
      expect(card.dataset.arrangement).toBe("media-left");
      expect(full.dataset.arrangement).toBe("media-left");
    } finally {
      window.localStorage.removeItem("helio.storyArrangement.d1.rate cut ahead");
    }
  });

  it("opening a member on its own opens the single-panel fullscreen for that member", async () => {
    renderStory([textA, textB]);
    fireEvent.click(screen.getByRole("button", { name: `Fullscreen ${TITLE}` }));
    const dialog = storyDialog() as HTMLDialogElement;
    const [first] = within(dialog).getAllByRole("button", {
      name: `Open ${TITLE} text on its own`,
    });
    fireEvent.click(first);
    const open = [...document.querySelectorAll("dialog[open]")];
    expect(open).toHaveLength(2);
    const alone = open.find((d) => !d.classList.contains("story-fullscreen")) as HTMLElement;
    expect(alone.classList.contains("panel-fullscreen-overlay")).toBe(true);
    expect(await within(alone).findByText("First take.")).toBeInTheDocument();
    expect(Object.fromEntries(mounts)).toEqual({ a: 1, b: 1 });
  });
});

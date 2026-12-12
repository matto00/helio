import { fireEvent, render, screen, within } from "@testing-library/react";

import { MobileNavSheet, type MobileNavSheetItem } from "./MobileNavSheet";
import { OverlayProvider } from "./OverlayProvider";
import type { MobileNavSheetFolderModel, MobileNavSheetProps } from "./mobileNavSheetTypes";
import { emptyState } from "../test/MobileNavSheetFixtures";

// HEL-2078: the phone sheet groups items by the caller's folders. The grouped branch keeps today's row behaviour (active
// marking, Shared subtitle, Share, select-then-close, the footer row), reveals the active item's folder on every open
// without touching the saved state, saves a toggle and keeps the sheet open, and shows a failed save inline.

const item = (
  id: string,
  name: string,
  isActive = false,
  subtitle?: string,
): MobileNavSheetItem => ({ id, name, isActive, subtitle });

const ITEMS = [
  item("a1", "Alpha", false),
  item("a2", "Beta", false),
  item("a3", "Gamma", false, "Shared"),
  item("a4", "Delta", false),
];

function model(overrides: Partial<MobileNavSheetFolderModel> = {}): MobileNavSheetFolderModel {
  return {
    folders: [
      { id: "f1", name: "Finance", collapsed: false, itemIds: ["a1", "a2"] },
      { id: "f2", name: "Ops", collapsed: true, itemIds: ["a3"] },
    ],
    unfiledItemIds: ["a4"],
    activeFolderId: null,
    onToggle: jest.fn(),
    error: null,
    ...overrides,
  };
}

function props(overrides: Partial<MobileNavSheetProps> = {}): MobileNavSheetProps {
  return {
    open: true,
    onClose: jest.fn(),
    title: "Dashboards",
    items: ITEMS,
    onSelect: jest.fn(),
    emptyState,
    createAction: null,
    emptyCreateAction: null,
    folders: model(),
    ...overrides,
  };
}

function renderSheet(initial: MobileNavSheetProps) {
  const utils = render(
    <OverlayProvider>
      <MobileNavSheet {...initial} />
    </OverlayProvider>,
  );
  const rerenderWith = (next: Partial<MobileNavSheetProps>) =>
    utils.rerender(
      <OverlayProvider>
        <MobileNavSheet {...initial} {...next} />
      </OverlayProvider>,
    );
  return { ...utils, rerenderWith };
}

const region = (name: string) => screen.getByRole("region", { name });
const header = (name: string) => within(region(`Folder ${name}`)).getAllByRole("button")[0];

describe("MobileNavSheet folders: grouping", () => {
  it("groups items under each folder in order with a count, then Unfiled", () => {
    renderSheet(props());
    const regions = screen.getAllByRole("region").map((r) => r.getAttribute("aria-label"));
    expect(regions).toEqual(["Folder Finance", "Folder Ops", "Unfiled"]);
    expect(header("Finance")).toHaveTextContent("Finance");
    expect(header("Finance")).toHaveTextContent("2");
    expect(within(region("Folder Finance")).getByText("Alpha")).toBeInTheDocument();
    expect(within(region("Unfiled")).getByText("Delta")).toBeInTheDocument();
  });

  it("an empty folder still shows its header with count 0, and Unfiled is omitted when it has no items", () => {
    renderSheet(
      props({
        folders: model({
          folders: [{ id: "f1", name: "Empty", collapsed: false, itemIds: [] }],
          unfiledItemIds: [],
        }),
        items: [item("a1", "Alpha")],
      }),
    );
    expect(header("Empty")).toHaveTextContent("0");
    expect(screen.queryByRole("region", { name: "Unfiled" })).toBeNull();
  });

  it("lists items flat, with the old DOM, when there is no folder model or no folder", () => {
    const { unmount } = renderSheet(props({ folders: undefined }));
    expect(screen.queryAllByRole("region")).toHaveLength(0);
    expect(screen.getByRole("button", { name: /Alpha/ })).toBeInTheDocument();
    unmount();
    renderSheet(props({ folders: model({ folders: [], unfiledItemIds: ["a1"] }) }));
    expect(screen.queryAllByRole("region")).toHaveLength(0);
  });

  it("renders the section's EmptyState, not empty folder headers, when there are no items", () => {
    renderSheet(props({ items: [], folders: model({ unfiledItemIds: [] }) }));
    expect(screen.getByText(emptyState.title)).toBeInTheDocument();
    expect(screen.queryAllByRole("region")).toHaveLength(0);
  });

  it("each folder header is a disclosure button that is not an item", () => {
    renderSheet(props());
    expect(header("Finance")).toHaveAttribute("aria-expanded", "true");
    expect(header("Ops")).toHaveAttribute("aria-expanded", "false");
    expect(header("Finance")).not.toHaveAttribute("aria-pressed");
    expect(header("Finance").className).not.toContain("mobile-nav-sheet__item ");
  });
});

describe("MobileNavSheet folders: collapse state and toggling", () => {
  it("shows a saved-collapsed folder without its items", () => {
    renderSheet(props());
    expect(within(region("Folder Ops")).queryByText("Gamma")).toBeNull();
  });

  it("tapping a header saves the new state, keeps the sheet open and selects nothing", () => {
    const onToggle = jest.fn();
    const onClose = jest.fn();
    const onSelect = jest.fn();
    renderSheet(props({ folders: model({ onToggle }), onClose, onSelect }));
    fireEvent.click(header("Ops"));
    expect(onToggle).toHaveBeenCalledWith("f2", false);
    fireEvent.click(header("Finance"));
    expect(onToggle).toHaveBeenCalledWith("f1", true);
    expect(onClose).not.toHaveBeenCalled();
    expect(onSelect).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("shows a failed save's message inline in the sheet", () => {
    renderSheet(props({ folders: model({ error: "Failed to save folder state." }) }));
    expect(screen.getByText("Failed to save folder state.")).toBeInTheDocument();
  });
});

describe("MobileNavSheet folders: reveal of the active item's folder", () => {
  it("shows the active item's folder expanded though it is saved collapsed, and the user can still collapse it", () => {
    const onToggle = jest.fn();
    renderSheet(
      props({
        items: ITEMS.map((i) => ({ ...i, isActive: i.id === "a3" })),
        folders: model({ activeFolderId: "f2", onToggle }),
      }),
    );
    expect(header("Ops")).toHaveAttribute("aria-expanded", "true");
    expect(within(region("Folder Ops")).getByText("Gamma")).toBeInTheDocument();
    fireEvent.click(header("Ops"));
    expect(onToggle).toHaveBeenCalledWith("f2", true);
    expect(header("Ops")).toHaveAttribute("aria-expanded", "false");
    expect(within(region("Folder Ops")).queryByText("Gamma")).toBeNull();
  });

  it("reveals on every open: collapse, close, reopen shows it expanded again", () => {
    const base = props({
      items: ITEMS.map((i) => ({ ...i, isActive: i.id === "a3" })),
      folders: model({ activeFolderId: "f2" }),
    });
    const { rerenderWith } = renderSheet(base);
    fireEvent.click(header("Ops"));
    expect(header("Ops")).toHaveAttribute("aria-expanded", "false");
    rerenderWith({ open: false });
    expect(screen.queryByRole("dialog")).toBeNull();
    rerenderWith({ open: true });
    expect(header("Ops")).toHaveAttribute("aria-expanded", "true");
  });

  it("A then B: open on A in collapsed F, pick B in collapsed G, reopen: F collapsed, G expanded", () => {
    const collapsedBoth = (activeFolderId: string): MobileNavSheetFolderModel =>
      model({
        folders: [
          { id: "f", name: "F", collapsed: true, itemIds: ["a1"] },
          { id: "g", name: "G", collapsed: true, itemIds: ["a2"] },
        ],
        unfiledItemIds: [],
        activeFolderId,
      });
    const withActive = (id: string) => [
      item("a1", "Alpha", id === "a1"),
      item("a2", "Beta", id === "a2"),
    ];
    const { rerenderWith } = renderSheet(
      props({ items: withActive("a1"), folders: collapsedBoth("f") }),
    );
    expect(header("F")).toHaveAttribute("aria-expanded", "true");
    expect(header("G")).toHaveAttribute("aria-expanded", "false");
    rerenderWith({ open: false, items: withActive("a2"), folders: collapsedBoth("g") });
    rerenderWith({ open: true, items: withActive("a2"), folders: collapsedBoth("g") });
    expect(header("F")).toHaveAttribute("aria-expanded", "false");
    expect(header("G")).toHaveAttribute("aria-expanded", "true");
  });

  it("reveals the folder when the folder data arrives after the sheet opened", () => {
    const items = ITEMS.map((i) => ({ ...i, isActive: i.id === "a3" }));
    const { rerenderWith } = renderSheet(props({ items, folders: undefined }));
    expect(screen.queryAllByRole("region")).toHaveLength(0);
    rerenderWith({ items, folders: model({ activeFolderId: "f2" }) });
    expect(header("Ops")).toHaveAttribute("aria-expanded", "true");
  });

  it("does not write the reveal to the saved state", () => {
    const onToggle = jest.fn();
    renderSheet(
      props({
        items: ITEMS.map((i) => ({ ...i, isActive: i.id === "a3" })),
        folders: model({ activeFolderId: "f2", onToggle }),
      }),
    );
    expect(onToggle).not.toHaveBeenCalled();
  });
});

describe("MobileNavSheet folders: rows keep today's behaviour", () => {
  it("marks the active row, shows the Shared subtitle, and select closes the sheet", () => {
    const onSelect = jest.fn();
    const onClose = jest.fn();
    renderSheet(
      props({
        items: ITEMS.map((i) => ({ ...i, isActive: i.id === "a1" })),
        onSelect,
        onClose,
      }),
    );
    const alpha = within(region("Folder Finance")).getByRole("button", { name: /Alpha/ });
    expect(alpha).toHaveAttribute("aria-pressed", "true");
    expect(alpha.className).toContain("mobile-nav-sheet__item--active");
    fireEvent.click(alpha);
    expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: "a1" }));
    expect(onClose).toHaveBeenCalled();
  });

  it("keeps a Shared subtitle on a row inside an expanded folder", () => {
    renderSheet(
      props({
        folders: model({ activeFolderId: "f2" }),
        items: ITEMS.map((i) => ({ ...i, isActive: i.id === "a3" })),
      }),
    );
    expect(within(region("Folder Ops")).getByText("Shared")).toBeInTheDocument();
  });

  it("keeps the Share secondary action on a grouped row without selecting it", () => {
    const onShare = jest.fn();
    const onSelect = jest.fn();
    renderSheet(
      props({
        onSelect,
        secondaryAction: (i) => (i.id === "a1" ? { label: "Share", onClick: onShare } : null),
      }),
    );
    fireEvent.click(screen.getByRole("button", { name: "Share Alpha" }));
    expect(onShare).toHaveBeenCalledTimes(1);
    expect(onSelect).not.toHaveBeenCalled();
  });

  it("renders the footer action once, after every group, and running it closes the sheet", () => {
    const run = jest.fn();
    const onClose = jest.fn();
    renderSheet(props({ footerAction: { label: "Build your own dashboard", run }, onClose }));
    const footers = screen.getAllByRole("button", { name: /Build your own dashboard/ });
    expect(footers).toHaveLength(1);
    const lastGroup = region("Unfiled");
    expect(
      lastGroup.compareDocumentPosition(footers[0]) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    fireEvent.click(footers[0]);
    expect(run).toHaveBeenCalled();
    expect(onClose).toHaveBeenCalled();
  });
});

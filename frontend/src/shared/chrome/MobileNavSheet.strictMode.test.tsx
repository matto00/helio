import { fireEvent, render, screen } from "@testing-library/react";
import { LayoutDashboard } from "lucide-react";
import { StrictMode } from "react";

import type { CreateActionResult } from "../../features/dashboards/hooks/useCreateDashboardAction";
import { MobileNavSheet, type MobileNavSheetItem } from "./MobileNavSheet";
import { OverlayProvider } from "./OverlayProvider";

// HEL-787 under React StrictMode (the app's real root, `main.tsx`): the sheet's drag gesture, focus trap and
// create-session flag share refs and effects whose order matters (HEL-773's two defects). StrictMode double-invokes
// renders and mounts effects twice, so every behaviour that depends on that interlock is asserted here under it.

const items: MobileNavSheetItem[] = [
  { id: "dash-1", name: "Ops Overview", isActive: true },
  { id: "dash-2", name: "Growth", isActive: false },
];

const emptyState = {
  icon: <LayoutDashboard />,
  title: "No dashboards yet",
  description: "Create your first dashboard to start visualizing data.",
};

function makeCreateAction(onClick: () => void): CreateActionResult {
  return { cta: { label: "New dashboard", onClick }, error: null, isPending: false };
}

function renderSheet(open: boolean, onClose: () => void, createAction: CreateActionResult | null) {
  const tree = (isOpen: boolean) => (
    <StrictMode>
      <OverlayProvider>
        <MobileNavSheet
          open={isOpen}
          onClose={onClose}
          title="Dashboards"
          items={items}
          onSelect={jest.fn()}
          emptyState={emptyState}
          createAction={createAction}
          emptyCreateAction={createAction}
        />
      </OverlayProvider>
    </StrictMode>
  );
  const utils = render(tree(open));
  return { ...utils, setOpen: (isOpen: boolean) => utils.rerender(tree(isOpen)) };
}

describe("MobileNavSheet under StrictMode (HEL-787 interlock)", () => {
  it("focuses the active item on open and returns focus to the opener on close", () => {
    const opener = document.createElement("button");
    document.body.appendChild(opener);
    opener.focus();
    const { setOpen } = renderSheet(false, jest.fn(), null);

    setOpen(true);
    expect(screen.getByRole("button", { name: /Ops Overview/ })).toHaveFocus();

    setOpen(false);
    expect(opener).toHaveFocus();
    opener.remove();
  });

  it("dismisses on an upward drag past the threshold and not before it", () => {
    const onClose = jest.fn();
    renderSheet(true, onClose, null);
    const strip = document.querySelector(".mobile-nav-sheet__drag-strip") as HTMLElement;

    fireEvent.pointerDown(strip, { clientY: 300 });
    fireEvent.pointerMove(strip, { clientY: 300 - 30 });
    fireEvent.pointerUp(strip);
    expect(onClose).not.toHaveBeenCalled();

    fireEvent.pointerDown(strip, { clientY: 300 });
    fireEvent.pointerMove(strip, { clientY: 300 - 120 });
    fireEvent.pointerUp(strip);
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("wraps Tab from the last focusable element to the first and Shift+Tab back", () => {
    renderSheet(true, jest.fn(), makeCreateAction(jest.fn()));
    const panel = screen.getByRole("dialog");
    const focusable = Array.from(
      panel.querySelectorAll<HTMLElement>(
        "button:not([disabled]), [tabindex]:not([tabindex='-1'])",
      ),
    );
    const first = focusable[0];
    const last = focusable[focusable.length - 1];

    last.focus();
    fireEvent.keyDown(panel, { key: "Tab" });
    expect(first).toHaveFocus();

    fireEvent.keyDown(panel, { key: "Tab", shiftKey: true });
    expect(last).toHaveFocus();
  });

  it("closes once after a create click and does not re-close a reopened session", () => {
    const onClose = jest.fn();
    const onCreate = jest.fn();
    const { setOpen } = renderSheet(true, onClose, makeCreateAction(onCreate));

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
    expect(onCreate).toHaveBeenCalledTimes(1);
    expect(onClose).toHaveBeenCalledTimes(1);

    setOpen(false);
    setOpen(true);
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });
});

import { act, fireEvent, render, screen } from "@testing-library/react";
import { useEffect, useState } from "react";
import type { CreateActionResult } from "../../features/dashboards/hooks/useCreateDashboardAction";
import { MobileNavSheet, type MobileNavSheetItem } from "./MobileNavSheet";
import { OverlayProvider } from "./OverlayProvider";
import { items, emptyState } from "../test/MobileNavSheetFixtures";
import type { HarnessPhase } from "../test/MobileNavSheetFixtures";

function makeCreateAction(overrides: Partial<CreateActionResult> = {}): CreateActionResult {
  return {
    cta: {
      label: "New dashboard",
      icon: <span data-testid="create-icon" />,
      onClick: jest.fn(),
    },
    error: null,
    isPending: false,
    ...overrides,
  };
}

function renderSheet(overrides: Partial<Parameters<typeof MobileNavSheet>[0]> = {}) {
  const onClose = jest.fn();
  const onSelect = jest.fn();
  const baseProps: Parameters<typeof MobileNavSheet>[0] = {
    open: true,
    onClose,
    title: "Dashboards",
    items,
    onSelect,
    emptyState,
    createAction: null,
    emptyCreateAction: null,
    ...overrides,
  };
  const utils = render(
    <OverlayProvider>
      <MobileNavSheet {...baseProps} />
    </OverlayProvider>,
  );
  // Re-renders with a shallow-merged prop set, keeping the same onClose/
  // onSelect unless the caller overrides them — used to simulate a create
  // hook's state settling across renders (idle -> pending -> settled),
  // mirroring how `usePickerSelection` would flow a real hook's state down.
  function rerenderWith(nextOverrides: Partial<Parameters<typeof MobileNavSheet>[0]>) {
    const nextProps = { ...baseProps, ...nextOverrides };
    utils.rerender(
      <OverlayProvider>
        <MobileNavSheet {...nextProps} />
      </OverlayProvider>,
    );
  }
  return { ...utils, onClose, onSelect, rerenderWith };
}

/**
 * A real, self-updating create-action hook stand-in — unlike `renderSheet`'s
 * plain-prop `createAction`, this owns its OWN `useState` and flips it
 * inside the SAME synchronous click handler `handleCreateClick` calls,
 * mirroring `useCreateDashboardAction`'s real shape
 * (`setIsPending(true)`/`setError(null)` as the first two lines of
 * `handleCreate`, both batched into the SAME React commit as
 * `MobileNavSheet`'s own `setAttemptFired(true)`). A plain manually-`
 * rerender`ed prop object (as `renderSheet` uses elsewhere in this file)
 * cannot reproduce that same-tick batching — the mock `onClick` it passes
 * never touches the prop itself, so a naive test would observe a stale
 * "still idle" read on the very next effect pass and dismiss the sheet
 * immediately even for the one hook that's supposed to stay open while
 * pending (design.md D9). `settle()` (exposed via a ref) simulates the
 * async operation resolving, wrapped in `act()` like awaiting a real
 * promise would be.
 */
function renderPendingCapableHarness({
  items: harnessItems = items,
  shouldFail = false,
}: { items?: MobileNavSheetItem[]; shouldFail?: boolean } = {}) {
  const onClose = jest.fn();
  const settleRef: { current: () => void } = { current: () => {} };

  function Harness() {
    const [phase, setPhase] = useState<HarnessPhase>("idle");
    // Published in an effect, not during render — mutating a captured
    // closure variable belongs among the side effects React's purity rules
    // ("components should be pure" — the same rule this component group's
    // hand-rolled trap/portal effects already respect) allow there.
    useEffect(() => {
      settleRef.current = () => setPhase("settled");
    }, []);

    function handleClick() {
      setPhase("pending");
    }

    const action: CreateActionResult =
      phase === "pending"
        ? { cta: { label: "Creating...", onClick: handleClick }, error: null, isPending: true }
        : {
            cta: { label: "New dashboard", onClick: handleClick },
            error: phase === "settled" && shouldFail ? "Failed to create dashboard." : null,
            isPending: false,
          };

    return (
      <MobileNavSheet
        open
        onClose={onClose}
        title="Dashboards"
        items={harnessItems}
        onSelect={jest.fn()}
        emptyState={emptyState}
        createAction={action}
        emptyCreateAction={action}
      />
    );
  }

  const utils = render(
    <OverlayProvider>
      <Harness />
    </OverlayProvider>,
  );

  return { ...utils, onClose, settle: () => act(() => settleRef.current()) };
}

describe("MobileNavSheet", () => {
  it("stays open and shows an error-intent EmptyState in the empty branch when a create action fails", async () => {
    const { onClose, settle } = renderPendingCapableHarness({ items: [], shouldFail: true });

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
    settle();

    expect(await screen.findByText("Failed to create dashboard.")).toBeInTheDocument();
    expect(screen.getByRole("alert")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("shows the shared inline-error primitive beside the header action in the list branch when a create fails", async () => {
    const { onClose, settle } = renderPendingCapableHarness({ shouldFail: true });

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
    settle();

    expect(await screen.findByText("Failed to create dashboard.")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("does not resurface a stale failure when the sheet is reopened", () => {
    const onClick = jest.fn();
    const idleAction = makeCreateAction({ cta: { label: "New dashboard", onClick } });
    const { rerenderWith } = renderSheet({
      createAction: idleAction,
      emptyCreateAction: idleAction,
    });

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));

    const failedAction = makeCreateAction({
      cta: { label: "New dashboard", onClick },
      error: "Failed to create dashboard.",
    });
    rerenderWith({ open: false, createAction: failedAction, emptyCreateAction: failedAction });

    // Reopen with the SAME (still-failed) action reference — the hook's
    // state genuinely persists across opens (`MobileShell` never unmounts).
    rerenderWith({ open: true, createAction: failedAction, emptyCreateAction: failedAction });

    expect(screen.queryByText("Failed to create dashboard.")).not.toBeInTheDocument();
  });

  // CR1/CR2 (evaluation-1.md cycle 2) — a stale `attemptFired` surviving a
  // close used to self-close the very next open again (a ~14ms flash
  // requiring a second tap). The stable `jest.fn()` every other test in
  // this file passes as `onClose` cannot observe this: `App.tsx` recreates
  // its `onClose` closure on every `AppShell` render (an inline arrow, not
  // memoized), and that identity churn is what makes the dismissal effect
  // re-evaluate on the reopen render in the first place — a fixed mock
  // reference across `rerenderWith` calls never exercises that path. This
  // test passes a genuinely NEW `onClose` on every rerender, mirroring
  // `App.tsx:199`, and was confirmed red against the pre-fix code (the
  // reopened session's own fresh `onClose` fired immediately) before this
  // fix landed.
  it("does not call the reopened session's onClose after a create action fired in a prior session, even with a fresh onClose identity every render", () => {
    const onCloseSession1 = jest.fn();
    const flagFlipAction = makeCreateAction({ cta: { label: "Add source", onClick: jest.fn() } });
    const { rerenderWith } = renderSheet({
      onClose: onCloseSession1,
      createAction: flagFlipAction,
      emptyCreateAction: flagFlipAction,
    });

    fireEvent.click(screen.getByRole("button", { name: "Add source" }));
    expect(onCloseSession1).toHaveBeenCalledTimes(1);

    // Mirrors AppShell reacting to onCloseSession1 by setting
    // isMobileNavSheetOpen(false) and re-rendering with a fresh closure.
    const onCloseAfterClose = jest.fn();
    rerenderWith({ open: false, onClose: onCloseAfterClose });

    // Mirrors the user tapping the trigger again — AppShell re-renders with
    // open:true and yet another fresh onClose closure.
    const onCloseReopen = jest.fn();
    rerenderWith({ open: true, onClose: onCloseReopen });

    expect(onCloseReopen).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  // HEL-1003 D5 triage (the 6 `toHaveFocus` assertions in this describe
  // block): kept as-is, genuinely falsifiable under jsdom. `MobileNavSheet`
  // is out of scope for this change (design.md D2 — its focus trap is
  // correct and untouched), and none of these assertions focus a
  // `display:none`/`clip`/0x0 element — they move focus among the sheet's
  // own always-rendered items (list buttons, the dialog panel, the trigger).
  // D0a's "jsdom will happily focus a hidden element" failure mode does not
  // apply: nothing under test here is hidden.
  it("focuses the active item on open, never the create action", () => {
    renderSheet({ createAction: makeCreateAction() });

    expect(screen.getByRole("button", { name: /Ops Overview/ })).toHaveFocus();
  });

  it("focuses the first item on open when none is active", () => {
    renderSheet({
      items: [
        { id: "dash-1", name: "Ops Overview", isActive: false },
        { id: "dash-2", name: "Growth", isActive: false },
      ],
      createAction: makeCreateAction(),
    });

    expect(screen.getByRole("button", { name: /Ops Overview/ })).toHaveFocus();
  });

  it("focuses the panel itself on open when the list is empty, never the empty-branch CTA", () => {
    renderSheet({
      items: [],
      createAction: makeCreateAction(),
      emptyCreateAction: makeCreateAction(),
    });

    expect(screen.getByRole("dialog")).toHaveFocus();
  });

  it("restores focus to the trigger on close", () => {
    const trigger = document.createElement("button");
    trigger.textContent = "Open";
    document.body.appendChild(trigger);
    trigger.focus();
    expect(trigger).toHaveFocus();

    const { rerender } = render(
      <OverlayProvider>
        <MobileNavSheet
          open
          onClose={jest.fn()}
          title="Dashboards"
          items={items}
          onSelect={jest.fn()}
          emptyState={emptyState}
          createAction={null}
          emptyCreateAction={null}
        />
      </OverlayProvider>,
    );
    expect(trigger).not.toHaveFocus();

    rerender(
      <OverlayProvider>
        <MobileNavSheet
          open={false}
          onClose={jest.fn()}
          title="Dashboards"
          items={items}
          onSelect={jest.fn()}
          emptyState={emptyState}
          createAction={null}
          emptyCreateAction={null}
        />
      </OverlayProvider>,
    );

    expect(trigger).toHaveFocus();
    trigger.remove();
  });

  it("dismisses on an upward drag past the threshold", () => {
    const { onClose } = renderSheet();

    const dragStrip = document.querySelector(".mobile-nav-sheet__drag-strip") as HTMLElement;
    fireEvent.pointerDown(dragStrip, { clientY: 300 });
    fireEvent.pointerMove(dragStrip, { clientY: 300 - 120 });
    fireEvent.pointerUp(dragStrip);

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("does not dismiss on an upward drag under the threshold", () => {
    const { onClose } = renderSheet();

    const dragStrip = document.querySelector(".mobile-nav-sheet__drag-strip") as HTMLElement;
    fireEvent.pointerDown(dragStrip, { clientY: 300 });
    fireEvent.pointerMove(dragStrip, { clientY: 300 - 30 });
    fireEvent.pointerUp(dragStrip);

    expect(onClose).not.toHaveBeenCalled();
  });

  it("does not dismiss on a downward drag (clamped to upward-only)", () => {
    const { onClose } = renderSheet();

    const dragStrip = document.querySelector(".mobile-nav-sheet__drag-strip") as HTMLElement;
    fireEvent.pointerDown(dragStrip, { clientY: 300 });
    fireEvent.pointerMove(dragStrip, { clientY: 300 + 200 });
    fireEvent.pointerUp(dragStrip);

    expect(onClose).not.toHaveBeenCalled();
  });

  it("renders the provenance subtitle for an item that sets one", () => {
    renderSheet({
      items: [
        { id: "type-1", name: "RevenueRow", isActive: false, subtitle: "Pipeline: Revenue ETL" },
      ],
    });

    const item = screen.getByRole("button", { name: /RevenueRow/ });
    expect(item.querySelector(".mobile-nav-sheet__item-subtitle")).toHaveTextContent(
      "Pipeline: Revenue ETL",
    );
  });

  it("renders no subtitle element for an item that omits one", () => {
    renderSheet({ items: [{ id: "type-1", name: "RevenueRow", isActive: false }] });

    const item = screen.getByRole("button", { name: /RevenueRow/ });
    expect(item.querySelector(".mobile-nav-sheet__item-subtitle")).not.toBeInTheDocument();
  });
});

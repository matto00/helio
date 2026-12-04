import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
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
  it("renders nothing when closed", () => {
    render(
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

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("opens from the title and lists items from the store-derived props, active item marked", () => {
    renderSheet();

    const dialog = screen.getByRole("dialog", { name: "Dashboards" });
    expect(dialog).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Ops Overview/ })).toHaveClass(
      "mobile-nav-sheet__item--active",
    );
    expect(screen.getByRole("button", { name: /Growth/ })).not.toHaveClass(
      "mobile-nav-sheet__item--active",
    );
  });

  it("dispatches selection and dismisses on pick", () => {
    const { onSelect, onClose } = renderSheet();

    fireEvent.click(screen.getByRole("button", { name: /Growth/ }));

    expect(onSelect).toHaveBeenCalledWith(items[1]);
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("dismisses on backdrop tap", () => {
    const { onClose } = renderSheet();

    fireEvent.click(screen.getByRole("button", { name: "Close" }));

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("dismisses on Escape via the shared overlay registry", () => {
    const { onClose } = renderSheet();

    fireEvent.keyDown(window, { key: "Escape" });

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  // HEL-773 design.md D13/task 5.2 — narrowed, not deleted: the sheet now
  // permits exactly one section-appropriate create action (AC3), so a blind
  // "no /add/i button" assertion would fail against "Add source" — this
  // scopes the guard to the affordances that are STILL prohibited
  // (rename/delete/duplicate/import/export/actions-menu) and separately
  // locks "at most one create action".
  it("renders no CRUD affordances beyond a single create action — no rename, delete, duplicate, import, export, or actions-menu controls", () => {
    renderSheet({ createAction: makeCreateAction() });

    expect(screen.queryByRole("button", { name: /rename/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /delete/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /duplicate/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /import/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /export/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /actions/i })).not.toBeInTheDocument();
  });

  it("never renders two create affordances at once, whether or not the section has items", () => {
    const createAction = makeCreateAction();
    const { rerenderWith } = renderSheet({ createAction, emptyCreateAction: createAction });

    expect(screen.getAllByRole("button", { name: "New dashboard" })).toHaveLength(1);

    rerenderWith({ items: [] });

    expect(screen.getAllByRole("button", { name: "New dashboard" })).toHaveLength(1);
  });

  it("shows the shared EmptyState primitive (not a bare paragraph) when there are no items", () => {
    renderSheet({ items: [] });

    expect(screen.getByText("No dashboards yet")).toBeInTheDocument();
    expect(
      screen.getByText("Create your first dashboard to start visualizing data."),
    ).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Ops Overview/ })).not.toBeInTheDocument();
    expect(document.querySelector(".mobile-nav-sheet__empty")).not.toBeInTheDocument();
  });

  it("renders the empty branch message-only (no CTA) when the section has no create action", () => {
    renderSheet({ items: [], createAction: null, emptyCreateAction: null });

    expect(screen.queryByRole("button", { name: "New dashboard" })).not.toBeInTheDocument();
  });

  it("renders the empty branch's CTA from emptyCreateAction, not createAction", () => {
    const headerAction = makeCreateAction({ cta: { label: "Header action", onClick: jest.fn() } });
    const emptyAction = makeCreateAction({ cta: { label: "Empty action", onClick: jest.fn() } });
    renderSheet({ items: [], createAction: headerAction, emptyCreateAction: emptyAction });

    expect(screen.getByRole("button", { name: "Empty action" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Header action" })).not.toBeInTheDocument();
  });

  it("takes the header create action's label and icon from the hook's cta, authoring no local strings", () => {
    renderSheet({
      createAction: makeCreateAction({
        cta: {
          label: "New dashboard",
          icon: <span data-testid="create-icon" />,
          onClick: jest.fn(),
        },
      }),
    });

    const button = screen.getByRole("button", { name: "New dashboard" });
    expect(button).toHaveTextContent("New dashboard");
    expect(button.querySelector('[data-testid="create-icon"]')).toBeInTheDocument();
    expect(button.textContent).not.toMatch(/\+/);
  });

  it("gives the header create action a 44px min-height at the mobile breakpoint (CSS lock covers computed value)", () => {
    renderSheet({ createAction: makeCreateAction() });

    expect(screen.getByRole("button", { name: "New dashboard" })).toHaveClass(
      "mobile-nav-sheet__create-action",
    );
  });

  it("clicking the create action runs the hook's onClick", () => {
    const onClick = jest.fn();
    renderSheet({ createAction: makeCreateAction({ cta: { label: "New dashboard", onClick } }) });

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));

    expect(onClick).toHaveBeenCalledTimes(1);
  });

  // design.md D9 — flag-flip actions (sources/pipelines) dismiss the sheet
  // as soon as they fire, since `isPending`/`error` never change.
  it("dismisses immediately when a create action that cannot fail (isPending always false) is fired", async () => {
    const onClick = jest.fn();
    const { onClose } = renderSheet({
      createAction: makeCreateAction({ cta: { label: "Add source", onClick } }),
    });

    fireEvent.click(screen.getByRole("button", { name: "Add source" }));

    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1));
  });

  // design.md D9 — dashboards' create action can go pending; the sheet must
  // stay open while pending, and only its own true -> false transition
  // (with error === null) should dismiss it. Uses `renderPendingCapableHarness`
  // (a real `useState`-backed stand-in), not a manually-rerendered prop —
  // see that helper's docblock for why a plain prop swap can't reproduce the
  // real hook's same-tick pending flip.
  it("keeps the sheet open while a pending create action is in flight, then dismisses on success", async () => {
    const { onClose, settle } = renderPendingCapableHarness();

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
    expect(onClose).not.toHaveBeenCalled();
    // Pending state is not disabled (design.md D9/task 3.8).
    expect(screen.getByRole("button", { name: "Creating..." })).not.toBeDisabled();

    settle();

    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1));
  });
});

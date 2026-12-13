import { act, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";

import { PHONE_SHELL_QUERY } from "../../app/shell/useIsPhoneShell";
import { MovePicker } from "./MovePicker";

// HEL-2097: at the phone shell width the picker is a bottom sheet titled "Move <item> to". jsdom cannot prove where
// focus lands when the dialog opens (a closed dialog is `display: none` in a browser, not here): first-option focus in
// the sheet is proven by e2e/hel2097-move-picker-sheet.spec.ts, not by this file.
const FOLDERS = [
  { id: "f1", name: "Raw" },
  { id: "f2", name: "Finance" },
];

function mockPhone(matches: boolean) {
  window.matchMedia = jest.fn((query: string) => ({
    matches: matches && query === PHONE_SHELL_QUERY,
    media: query,
    addEventListener: jest.fn(),
    removeEventListener: jest.fn(),
  })) as unknown as typeof window.matchMedia;
}

function Harness({
  onPick,
  onCancel,
}: {
  onPick: (id: string | null) => void;
  onCancel: () => void;
}) {
  const [moving, setMoving] = useState(false);
  return (
    <section data-move-scope="">
      <button type="button" data-move-opener="a" onClick={() => setMoving(true)}>
        Move a
      </button>
      {moving && (
        <MovePicker
          folders={FOLDERS}
          currentFolderId={null}
          itemId="a"
          itemName="Orders"
          label="Move Orders to folder"
          onPick={(id) => {
            setMoving(false);
            onPick(id);
          }}
          onCancel={() => {
            setMoving(false);
            onCancel();
          }}
        />
      )}
    </section>
  );
}

beforeEach(() => {
  jest.useFakeTimers();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

afterEach(() => {
  jest.useRealTimers();
});

function settle() {
  act(() => {
    jest.advanceTimersByTime(2000);
  });
}

describe("MovePicker sheet mode (HEL-2097)", () => {
  it("is a dialog named for the item at the phone width, holding the same group", () => {
    mockPhone(true);
    render(<Harness onPick={jest.fn()} onCancel={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Move a" }));
    const dialog = screen.getByRole("dialog", { name: "Move Orders to", hidden: true });
    expect(dialog).toContainElement(screen.getByRole("group", { name: "Move Orders to folder" }));
  });

  it("is not a dialog above the phone width", () => {
    mockPhone(false);
    render(<Harness onPick={jest.fn()} onCancel={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Move a" }));
    expect(screen.queryByRole("dialog", { hidden: true })).toBeNull();
    expect(screen.getByRole("group", { name: "Move Orders to folder" })).toBeInTheDocument();
  });

  it("Cancel closes the sheet after its exit, calls onCancel and focuses the opener", () => {
    mockPhone(true);
    const onCancel = jest.fn();
    render(<Harness onPick={jest.fn()} onCancel={onCancel} />);
    fireEvent.click(screen.getByRole("button", { name: "Move a" }));
    fireEvent.click(screen.getByRole("button", { name: "Cancel", hidden: true }));
    settle();
    expect(onCancel).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Move a" })).toHaveFocus();
  });

  it("Escape inside the group cancels like Cancel", () => {
    mockPhone(true);
    const onCancel = jest.fn();
    render(<Harness onPick={jest.fn()} onCancel={onCancel} />);
    fireEvent.click(screen.getByRole("button", { name: "Move a" }));
    fireEvent.keyDown(screen.getByRole("group", { name: "Move Orders to folder", hidden: true }), {
      key: "Escape",
    });
    settle();
    expect(onCancel).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Move a" })).toHaveFocus();
  });

  it("a pick calls onPick once, even when a second option is tapped during the exit", () => {
    mockPhone(true);
    const onPick = jest.fn();
    render(<Harness onPick={onPick} onCancel={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Move a" }));
    const finance = screen.getByRole("button", { name: "Finance", hidden: true });
    const raw = screen.getByRole("button", { name: "Raw", hidden: true });
    fireEvent.click(finance);
    fireEvent.click(raw);
    settle();
    expect(onPick).toHaveBeenCalledTimes(1);
    expect(onPick).toHaveBeenCalledWith("f2");
  });
});

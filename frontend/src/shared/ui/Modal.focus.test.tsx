import { type ReactElement, StrictMode } from "react";
import { render, screen } from "@testing-library/react";
import { Modal } from "./Modal";
import { DIALOG_FOCUSABLE_SELECTOR } from "../test/ModalFixtures";

beforeEach(() => {
  // jsdom does not implement showModal/close natively; stub them.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
    const first = this.querySelector<HTMLElement>(DIALOG_FOCUSABLE_SELECTOR);
    first?.focus();
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("Modal", () => {
  // HEL-520 AC4: restore-on-close was implemented (HEL-590) but never had a
  // unit assertion in this file — the trap above is covered in three cases,
  // restore had zero. Covers Modal's own restore heuristic: capture
  // `document.activeElement` at open, refocus it at close.
  describe("focus restore on close", () => {
    it("restores focus to the element that was focused before the modal opened", () => {
      render(
        <div>
          <button>Trigger</button>
        </div>,
      );
      const trigger = screen.getByRole("button", { name: "Trigger" });
      trigger.focus();
      expect(document.activeElement).toBe(trigger);

      const onClose = jest.fn();
      const { rerender } = render(
        <Modal open title="T" onClose={onClose}>
          <button>Inner</button>
        </Modal>,
      );

      // skeptic-final-1.md CR1 — this assertion is what makes the closing
      // assertion below meaningful: focus must actually have LEFT the
      // trigger while the modal is open (the stubbed `showModal()` now
      // moves it to the dialog's first focusable descendant, matching real
      // `<dialog>` behaviour). Without this, "focus is back on the trigger
      // after close" is true whether or not Modal's restore effect ran —
      // proven by mutation: deleting `previouslyFocusedRef.current?.
      // focus()` in Modal.tsx left every test in this file green before
      // this fix (see files-modified.md for the red/green transcript).
      expect(document.activeElement).not.toBe(trigger);
      expect(document.activeElement).toBe(screen.getByRole("button", { name: "Close" }));

      rerender(
        <Modal open={false} title="T" onClose={onClose}>
          <button>Inner</button>
        </Modal>,
      );

      expect(document.activeElement).toBe(trigger);
    });

    it("leaves focus exactly where it was, without throwing, when the previously-focused element has been removed from the document", () => {
      render(
        <div>
          <button>Ephemeral trigger</button>
        </div>,
      );
      const trigger = screen.getByRole("button", { name: "Ephemeral trigger" });
      trigger.focus();
      trigger.remove();

      const onClose = jest.fn();
      const { rerender } = render(
        <Modal open title="T" onClose={onClose}>
          <button>Inner</button>
        </Modal>,
      );
      const closeButton = screen.getByRole("button", { name: "Close" });
      expect(document.activeElement).toBe(closeButton);

      expect(() => {
        rerender(
          <Modal open={false} title="T" onClose={onClose}>
            <button>Inner</button>
          </Modal>,
        );
      }).not.toThrow();

      // skeptic-final-1.md CR1 — `?.focus()` on a captured-but-now-
      // detached element can never throw (optional chaining alone made
      // the old `.not.toThrow()`-only assertion vacuous: it could not
      // fail regardless of what Modal.tsx does here, so it wasn't real
      // coverage). Calling `.focus()` on a disconnected element is a
      // documented no-op in both real browsers and jsdom — it does NOT
      // move focus anywhere, including to `<body>` — so the actually
      // testable, meaningful behaviour is that focus is left completely
      // undisturbed: still on the same element it was on right before
      // `previouslyFocusedRef.current?.focus()` ran. This DOES have a
      // real failure mode: it catches a regression where restore-on-close
      // was changed to unconditionally move focus (e.g. a `?? document.
      // body.focus()` fallback), which would move focus even when the
      // captured element can no longer receive it.
      expect(document.activeElement).toBe(closeButton);
    });
  });

  // HEL-1359 -- focus return when the modal is closed by UNMOUNTING it while `open` is still true
  // (the conditional-mount pattern, e.g. PipelineDetailPage's History view) and under
  // React.StrictMode (dev double-invoke of the `[open]` effect, constraint C1). The file's
  // `showModal()` stub moves focus into the dialog like real Chromium, which is what makes the
  // StrictMode cases meaningful: without it, a re-capture would see the trigger again and pass
  // vacuously.
  describe("focus return on unmount and under StrictMode (HEL-1359)", () => {
    function setup(wrap: (node: ReactElement) => ReactElement) {
      render(<button>Trigger</button>);
      const trigger = screen.getByRole("button", { name: "Trigger" });
      trigger.focus();
      const onClose = jest.fn();
      const modal = (open: boolean) =>
        wrap(
          <Modal open={open} title="T" onClose={onClose}>
            <button>Inner</button>
          </Modal>,
        );
      const view = render(modal(true));
      // Focus really left the trigger while open.
      expect(document.activeElement).not.toBe(trigger);
      return { trigger, view, modal };
    }
    const plain = (n: ReactElement) => n;
    const strict = (n: ReactElement) => <StrictMode>{n}</StrictMode>;

    it("(i) restores focus to the trigger when unmounted while open", () => {
      const { trigger, view } = setup(plain);
      view.unmount();
      expect(document.activeElement).toBe(trigger);
    });

    it("(ii) restores focus to the trigger when unmounted while open under StrictMode", () => {
      const { trigger, view } = setup(strict);
      view.unmount();
      expect(document.activeElement).toBe(trigger);
    });

    it("(iii) restores focus to the trigger on open -> false under StrictMode", () => {
      const { trigger, view, modal } = setup(strict);
      view.rerender(modal(false));
      expect(document.activeElement).toBe(trigger);
    });

    it("(iv) does not restore twice, or steal focus moved elsewhere afterwards", () => {
      const { trigger, view, modal } = setup(plain);
      view.rerender(modal(false));
      expect(document.activeElement).toBe(trigger);
      render(<button>Elsewhere</button>);
      const elsewhere = screen.getByRole("button", { name: "Elsewhere" });
      elsewhere.focus();
      view.unmount();
      expect(document.activeElement).toBe(elsewhere);
    });
  });
});

import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";

import { PaneSizeStore } from "./PaneSizeStore";
import { SpinePaneHandle } from "./SpinePaneHandle";

// HEL-2033: a handle that unmounts mid-drag (layout flip, step deselected, Output section closed) must not leave the store
// "previewing": that would freeze the window-resize clamp and leave the painted size on the page.

function pointer(type: string, x: number) {
  const event = new MouseEvent(type, { clientX: x, bubbles: true, button: 0 });
  Object.defineProperty(event, "pointerId", { value: 1 });
  return event;
}

let frames: FrameRequestCallback[] = [];
beforeEach(() => {
  frames = [];
  jest.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
    frames.push(cb);
    return frames.length;
  });
  jest.spyOn(window, "cancelAnimationFrame").mockImplementation(() => undefined);
});
afterEach(() => {
  cleanup();
  jest.restoreAllMocks();
});

function mount() {
  const body = document.createElement("div");
  document.body.appendChild(body);
  const store = new PaneSizeStore();
  const detach = store.attach(body, null, "column");
  const handle = (
    <SpinePaneHandle
      store={store}
      pane="spine"
      orientation="vertical"
      label="Resize steps list"
      controlsId="pane"
      direction={1}
      className="x"
    />
  );
  const view = render(handle);
  return { body, store, view, detach };
}

describe("SpinePaneHandle", () => {
  it("repaints from the stored sizes when it unmounts mid-drag", () => {
    const { body, view } = mount();
    const separator = screen.getByRole("separator", { name: "Resize steps list" });
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 160));
    act(() => frames.splice(0).forEach((cb) => cb(0)));
    expect(body.style.getPropertyValue("--pipeline-spine-size")).not.toBe("");
    view.unmount();
    expect(body.style.getPropertyValue("--pipeline-spine-size")).toBe("");
  });

  it("lets a later refresh run after an unmount mid-drag (the clamp is not frozen)", () => {
    const { store, view, body } = mount();
    const separator = screen.getByRole("separator", { name: "Resize steps list" });
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 160));
    act(() => frames.splice(0).forEach((cb) => cb(0)));
    view.unmount();
    body.style.setProperty("--pipeline-spine-size", "999px");
    store.refresh();
    expect(body.style.getPropertyValue("--pipeline-spine-size")).toBe("");
  });
});

import { cleanup, fireEvent, render, screen } from "@testing-library/react";

import { PaneSeparator } from "./PaneSeparator";

// HEL-2033 (design.md D1): the shared window splitter. The pane size is `getStartValue() + direction * handleDelta`,
// clamped into [min, max] (min wins when max < min).

function setup(over: Partial<React.ComponentProps<typeof PaneSeparator>> = {}) {
  const props = {
    orientation: "vertical" as const,
    label: "Resize steps list",
    controlsId: "pane",
    value: 240,
    min: 180,
    max: 480,
    direction: 1 as const,
    getStartValue: jest.fn(() => 240),
    onPreview: jest.fn(),
    onCommit: jest.fn(),
    onCancel: jest.fn(),
    onReset: jest.fn(),
    ...over,
  };
  render(<PaneSeparator {...props} />);
  return { props, separator: screen.getByRole("separator", { name: props.label }) };
}

/** jsdom's `fireEvent.pointer*` drops clientX/Y, so build the events explicitly. */
function pointer(type: string, x: number, y = 0, extra: Record<string, unknown> = {}) {
  const event = new MouseEvent(type, {
    clientX: x,
    clientY: y,
    bubbles: true,
    button: 0,
    ...extra,
  });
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
afterEach(() => jest.restoreAllMocks());
const flushFrame = () => {
  const run = frames;
  frames = [];
  run.forEach((cb) => cb(0));
};

describe("PaneSeparator", () => {
  it("is a focusable ARIA window splitter with rounded pixel values", () => {
    const { separator } = setup({ value: 240.4 });
    expect(separator).toHaveAttribute("aria-orientation", "vertical");
    expect(separator).toHaveAttribute("aria-controls", "pane");
    expect(separator).toHaveAttribute("aria-valuenow", "240");
    expect(separator).toHaveAttribute("aria-valuemin", "180");
    expect(separator).toHaveAttribute("aria-valuemax", "480");
    expect(separator).toHaveAttribute("tabindex", "0");
  });

  it("steps 16px along its axis (64px with Shift) and commits each key", () => {
    const { props, separator } = setup();
    fireEvent.keyDown(separator, { key: "ArrowRight" });
    expect(props.onCommit).toHaveBeenLastCalledWith(256);
    fireEvent.keyDown(separator, { key: "ArrowLeft" });
    expect(props.onCommit).toHaveBeenLastCalledWith(224);
    fireEvent.keyDown(separator, { key: "ArrowRight", shiftKey: true });
    expect(props.onCommit).toHaveBeenLastCalledWith(304);
    fireEvent.keyDown(separator, { key: "ArrowUp" });
    expect(props.onCommit).toHaveBeenCalledTimes(3);
  });

  it("uses Up/Down on a horizontal bar and inverts with direction -1", () => {
    const { props, separator } = setup({ orientation: "horizontal", direction: -1 });
    fireEvent.keyDown(separator, { key: "ArrowDown" });
    expect(props.onCommit).toHaveBeenLastCalledWith(224);
    fireEvent.keyDown(separator, { key: "ArrowUp" });
    expect(props.onCommit).toHaveBeenLastCalledWith(256);
    fireEvent.keyDown(separator, { key: "ArrowLeft" });
    expect(props.onCommit).toHaveBeenCalledTimes(2);
  });

  it("stores nothing for a key that cannot change the size (already at a limit)", () => {
    const atMax = setup({ getStartValue: jest.fn(() => 480) });
    fireEvent.keyDown(atMax.separator, { key: "ArrowRight" });
    fireEvent.keyDown(atMax.separator, { key: "End" });
    expect(atMax.props.onCommit).not.toHaveBeenCalled();
    cleanup();
    const atMin = setup({ getStartValue: jest.fn(() => 180) });
    fireEvent.keyDown(atMin.separator, { key: "ArrowLeft" });
    fireEvent.keyDown(atMin.separator, { key: "Home" });
    expect(atMin.props.onCommit).not.toHaveBeenCalled();
  });

  it("never moves the handle against its arrow when the pane sits above its maximum", () => {
    // A pane painted larger than the range allows (a CSS floor): ArrowRight/ArrowDown must not shrink it.
    const { props, separator } = setup({
      min: 96,
      max: 285,
      value: 290,
      getStartValue: jest.fn(() => 290),
    });
    fireEvent.keyDown(separator, { key: "ArrowRight" });
    expect(props.onCommit).not.toHaveBeenCalled();
    fireEvent.keyDown(separator, { key: "ArrowLeft" });
    expect(props.onCommit).toHaveBeenCalledWith(274);
  });

  it("treats a lost pointer capture mid-drag as a cancel", () => {
    const { props, separator } = setup();
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 160));
    flushFrame();
    fireEvent(separator, new Event("lostpointercapture", { bubbles: true }));
    expect(props.onPreview).toHaveBeenLastCalledWith(240);
    expect(props.onCancel).toHaveBeenCalledTimes(1);
    expect(props.onCommit).not.toHaveBeenCalled();
  });

  it("sets min/max with Home/End and clamps at the limits", () => {
    const { props, separator } = setup({ getStartValue: jest.fn(() => 476) });
    fireEvent.keyDown(separator, { key: "ArrowRight" });
    expect(props.onCommit).toHaveBeenLastCalledWith(480);
    fireEvent.keyDown(separator, { key: "Home" });
    expect(props.onCommit).toHaveBeenLastCalledWith(180);
    fireEvent.keyDown(separator, { key: "End" });
    expect(props.onCommit).toHaveBeenLastCalledWith(480);
  });

  it("lets min win when max is below min", () => {
    const { props, separator } = setup({ min: 180, max: 150, getStartValue: jest.fn(() => 170) });
    fireEvent.keyDown(separator, { key: "End" });
    expect(props.onCommit).toHaveBeenLastCalledWith(180);
  });

  it("previews at most once per frame while dragging and commits once on release", () => {
    const { props, separator } = setup();
    fireEvent(separator, pointer("pointerdown", 100));
    for (let x = 101; x <= 150; x += 1) fireEvent(separator, pointer("pointermove", x));
    expect(props.onPreview).not.toHaveBeenCalled();
    flushFrame();
    expect(props.onPreview).toHaveBeenCalledTimes(1);
    expect(props.onPreview).toHaveBeenLastCalledWith(290);
    fireEvent(separator, pointer("pointerup", 150));
    expect(props.onCommit).toHaveBeenCalledTimes(1);
    expect(props.onCommit).toHaveBeenCalledWith(290);
  });

  it("clamps a drag past the limits", () => {
    const { props, separator } = setup();
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 5000));
    fireEvent(separator, pointer("pointerup", 5000));
    expect(props.onCommit).toHaveBeenCalledWith(480);
  });

  it("commits nothing for a press and release without movement", () => {
    const { props, separator } = setup();
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointerup", 100));
    expect(props.onCommit).not.toHaveBeenCalled();
  });

  it("restores the start size and commits nothing on pointercancel", () => {
    const { props, separator } = setup();
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 160));
    flushFrame();
    fireEvent(separator, pointer("pointercancel", 160));
    expect(props.onPreview).toHaveBeenLastCalledWith(240);
    expect(props.onCommit).not.toHaveBeenCalled();
  });

  it("follows clientY on a horizontal bar", () => {
    const { props, separator } = setup({ orientation: "horizontal" });
    fireEvent(separator, pointer("pointerdown", 0, 300));
    fireEvent(separator, pointer("pointermove", 0, 340));
    fireEvent(separator, pointer("pointerup", 0, 340));
    expect(props.onCommit).toHaveBeenCalledWith(280);
  });

  it("a pane painted above its range never grows, and its first shrinking key lands on the range maximum", () => {
    const { props, separator } = setup({
      value: 281,
      max: 281,
      rangeMax: 185,
      min: 96,
      getStartValue: jest.fn(() => 281),
    });
    fireEvent.keyDown(separator, { key: "ArrowRight" });
    expect(props.onCommit).not.toHaveBeenCalled();
    fireEvent.keyDown(separator, { key: "ArrowLeft" });
    expect(props.onCommit).toHaveBeenLastCalledWith(185);
    fireEvent.keyDown(separator, { key: "End" });
    expect(props.onCommit).toHaveBeenLastCalledWith(185);
  });

  it("a pane painted above its range paints the range maximum on the first shrinking pixel", () => {
    const { props, separator } = setup({
      value: 281,
      max: 281,
      rangeMax: 185,
      min: 96,
      getStartValue: jest.fn(() => 281),
    });
    fireEvent(separator, pointer("pointerdown", 100));
    fireEvent(separator, pointer("pointermove", 99));
    frames.splice(0).forEach((cb) => cb(0));
    expect(props.onPreview).toHaveBeenLastCalledWith(185);
    fireEvent(separator, pointer("pointermove", 140));
    frames.splice(0).forEach((cb) => cb(0));
    expect(props.onPreview).toHaveBeenLastCalledWith(281);
    fireEvent(separator, pointer("pointerup", 140));
    expect(props.onCommit).not.toHaveBeenCalled();
  });

  it("resets on double-click", () => {
    const { props, separator } = setup();
    fireEvent.doubleClick(separator);
    expect(props.onReset).toHaveBeenCalledTimes(1);
  });
});

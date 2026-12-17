import { act, render } from "@testing-library/react";
import { Profiler, useRef } from "react";

import { useMeasuredChartWidthStep } from "./useChartCompact";

// HEL-1566 D3 -- the bar chart's label fit needs the canvas width only to 32px, and only a bar chart asks for it, so a
// panel-edge drag rebuilds the option once per step, not once per frame, and other chart types never rebuild.

let callback: (() => void) | null = null;
let observed = 0;
let currentWidth = 0;
let rectScale = 1;

class FakeResizeObserver {
  constructor(cb: () => void) {
    callback = cb;
  }
  observe() {
    observed += 1;
  }
  disconnect() {}
}

function Probe({ enabled }: { enabled: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  const step = useMeasuredChartWidthStep(ref, enabled);
  return (
    <div
      data-step={step}
      ref={(el) => {
        ref.current = el;
        if (el) {
          // The dashboard zoom is a CSS scale: the rect is the scaled box, clientWidth the layout width the canvas uses.
          Object.defineProperty(el, "clientWidth", { configurable: true, get: () => currentWidth });
          el.getBoundingClientRect = () => ({ width: currentWidth * rectScale }) as DOMRect;
        }
      }}
    />
  );
}

function mount(enabled: boolean, width: number) {
  currentWidth = width;
  let commits = 0;
  const view = render(
    <Profiler id="probe" onRender={() => (commits += 1)}>
      <Probe enabled={enabled} />
    </Profiler>,
  );
  const step = () => Number(view.container.firstElementChild!.getAttribute("data-step"));
  return { step, commits: () => commits };
}

const resize = (width: number) =>
  act(() => {
    currentWidth = width;
    callback?.();
  });

describe("useMeasuredChartWidthStep", () => {
  const original = globalThis.ResizeObserver;
  beforeEach(() => {
    observed = 0;
    rectScale = 1;
    callback = null;
    globalThis.ResizeObserver = FakeResizeObserver as unknown as typeof ResizeObserver;
  });
  afterEach(() => {
    globalThis.ResizeObserver = original;
  });

  it("reads the first width before paint, rounded down to a 32px step", () => {
    expect(mount(true, 496).step()).toBe(480);
  });

  it("a resize inside one step does not render again; crossing a step does", () => {
    const probe = mount(true, 496);
    const before = probe.commits();
    resize(490);
    resize(481);
    resize(511);
    expect(probe.commits()).toBe(before);
    resize(512);
    expect(probe.commits()).toBe(before + 1);
    expect(probe.step()).toBe(512);
  });

  it.each([0.5, 2])(
    "reads the layout width, not the scaled rect, under a %s dashboard zoom",
    (scale) => {
      rectScale = scale;
      expect(mount(true, 496).step()).toBe(480);
    },
  );

  it("an exact multiple of the step stays on its own step", () => {
    const probe = mount(true, 512);
    expect(probe.step()).toBe(512);
    resize(511);
    expect(probe.step()).toBe(480);
  });

  it("a chart that does not ask for the width never observes or re-renders", () => {
    const probe = mount(false, 496);
    expect(probe.step()).toBe(0);
    expect(observed).toBe(0);
    const before = probe.commits();
    resize(900);
    expect(probe.commits()).toBe(before);
  });
});

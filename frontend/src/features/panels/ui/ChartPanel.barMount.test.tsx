import { StrictMode, useEffect } from "react";
import { act, render, screen } from "@testing-library/react";

import { ThemeProvider } from "../../../theme/ThemeProvider";
import type { PanelAppearance } from "../types/panel";
import { ChartPanel } from "./ChartPanel";
import { baseAppearance, baseChartConfig, renderChart } from "./chartPanelTestHelpers";
import { ENDPOINTS } from "./defaultChartRendering.testSupport";

// What the chart component was given, in order, and how often it was mounted.
const seen: Array<Record<string, unknown>> = [];
const lifecycle = { mounts: 0, unmounts: 0 };
// The instance the mocked chart hands to `onChartReady`, and the call that reports it ready.
const instance: { ready: unknown; report: () => void } = { ready: null, report: () => undefined };

jest.mock("echarts-for-react/lib/core", () => ({
  __esModule: true,
  default: function MockChart({
    option,
    onChartReady,
  }: {
    option: Record<string, unknown>;
    onChartReady?: (chart: unknown) => void;
  }) {
    seen.push(option);
    // echarts-for-react reports ready some time after mount (once its temporary instance is gone): the test decides when.
    instance.report = () => onChartReady?.(instance.ready);
    useEffect(() => {
      lifecycle.mounts += 1;
      return () => {
        lifecycle.unmounts += 1;
      };
    }, []);
    return <div data-testid="echarts" />;
  },
}));
jest.mock("./echartsCore", () => ({ __esModule: true, default: {} }));

// HEL-1566 -- a bar chart's option depends on the wrapper's width, which exists only once the wrapper is in the DOM.
// Mounting the chart first and rebuilding it after makes echarts-for-react draw the entrance twice, so a bar chart is
// mounted one commit later, with the width already in its first option. Every other chart type mounts at once.

const rows = ENDPOINTS.map((n, i) => [n, String((i + 1) * 100)]);
const baseProps = {
  rawRows: rows,
  headers: ["x", "y"],
  fieldMapping: { xAxis: "x", yAxis: "y" },
};
const appearanceOf = (chartType: "bar" | "line"): PanelAppearance => ({
  ...baseAppearance,
  chart: { ...baseChartConfig, chartType },
});

const formatterOf = (option: Record<string, unknown>) =>
  (option.xAxis as { axisLabel?: { formatter?: unknown } }).axisLabel?.formatter;

let widthSpy: jest.SpyInstance | undefined;
const layoutWidth = (px: number) => {
  widthSpy = jest.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(px);
};

beforeEach(() => {
  seen.length = 0;
  lifecycle.mounts = 0;
  lifecycle.unmounts = 0;
  instance.ready = null;
});
afterEach(() => {
  widthSpy?.mockRestore();
  delete (globalThis as { ResizeObserver?: unknown }).ResizeObserver;
});

/** An ECharts instance whose canvas is `canvas` px wide inside a container `container` px wide. */
function fakeInstance(canvas: number, container: number) {
  const resize = jest.fn();
  instance.ready = {
    getDom: () => ({ clientWidth: container, clientHeight: 300 }),
    isDisposed: () => false,
    getWidth: () => canvas,
    getHeight: () => 300,
    resize,
    getZr: () => ({ setCursorStyle: () => undefined, on: () => undefined, off: () => undefined }),
    on: () => undefined,
    off: () => undefined,
  };
  return resize;
}

/** Replaces ResizeObserver with one the test fires by hand; the wrapper's width is whatever `width.px` says. */
function controllableLayout(initial: number) {
  const callbacks: Array<(entries: unknown[]) => void> = [];
  const width = { px: initial };
  class FakeObserver {
    constructor(cb: (entries: unknown[]) => void) {
      callbacks.push(cb);
    }
    observe() {}
    disconnect() {}
    unobserve() {}
  }
  (globalThis as { ResizeObserver?: unknown }).ResizeObserver = FakeObserver;
  widthSpy = jest
    .spyOn(HTMLElement.prototype, "clientWidth", "get")
    .mockImplementation(() => width.px);
  return {
    resizeTo(px: number) {
      width.px = px;
      act(() => callbacks.forEach((cb) => cb([])));
    },
  };
}

describe("ChartPanel mounting (bar chart width)", () => {
  it("builds a bar chart's first option with the measured width already in it", () => {
    layoutWidth(500);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(seen.length).toBeGreaterThan(0);
    expect(typeof formatterOf(seen[0])).toBe("function");
    expect(lifecycle.mounts).toBe(1);
  });

  it("still renders a bar chart where the width is always 0 (jsdom, a hidden panel)", () => {
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(formatterOf(seen[0])).toBeUndefined();
    expect(lifecycle.mounts).toBe(1);
  });

  it("still renders a bar chart whose canvas is under one 32px step (width steps to 0)", () => {
    layoutWidth(20);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
  });

  it("mounts a line chart in its first commit, as before", () => {
    layoutWidth(500);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("line")} />);
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(lifecycle.mounts).toBe(1);
    expect(seen).toHaveLength(1);
  });

  it("keeps the chart mounted when the type changes to bar and back", () => {
    layoutWidth(500);
    const view = renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("line")} />);
    const rerenderAs = (chartType: "bar" | "line") =>
      view.rerender(
        <ThemeProvider>
          <ChartPanel {...baseProps} appearance={appearanceOf(chartType)} />
        </ThemeProvider>,
      );
    rerenderAs("bar");
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    rerenderAs("line");
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(lifecycle.mounts).toBe(1);
    expect(lifecycle.unmounts).toBe(0);
  });

  it("renders a bar chart under StrictMode", () => {
    layoutWidth(500);
    render(
      <StrictMode>
        <ThemeProvider>
          <ChartPanel {...baseProps} appearance={appearanceOf("bar")} />
        </ThemeProvider>
      </StrictMode>,
    );
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(typeof formatterOf(seen[0])).toBe("function");
  });

  it("fits the labels, without remounting, when a panel laid out at width 0 is shown later", () => {
    const layout = controllableLayout(0);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    expect(screen.getByTestId("echarts")).toBeInTheDocument();
    expect(formatterOf(seen[seen.length - 1])).toBeUndefined();
    layout.resizeTo(500);
    expect(typeof formatterOf(seen[seen.length - 1])).toBe("function");
    expect(lifecycle.mounts).toBe(1);
    expect(lifecycle.unmounts).toBe(0);
  });
});

describe("ChartPanel canvas size when the chart reports ready", () => {
  const ready = () => act(() => instance.report());

  it("resizes a canvas whose panel was resized before the chart reported ready", () => {
    const layout = controllableLayout(500);
    const resize = fakeInstance(496, 1040);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    layout.resizeTo(1040); // the width step moves while no instance is reported yet
    expect(resize).not.toHaveBeenCalled();
    ready();
    expect(resize).toHaveBeenCalledWith({ width: "auto", height: "auto" });
  });

  it("resizes by under one 32px step too (no width-step change at all)", () => {
    layoutWidth(500);
    const resize = fakeInstance(496, 510);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("line")} />);
    ready();
    expect(resize).toHaveBeenCalledTimes(1);
  });

  it("does not touch a canvas that fits (a resize would cancel the entrance)", () => {
    layoutWidth(500);
    const resize = fakeInstance(496, 496);
    renderChart(<ChartPanel {...baseProps} appearance={appearanceOf("bar")} />);
    ready();
    expect(resize).not.toHaveBeenCalled();
  });
});

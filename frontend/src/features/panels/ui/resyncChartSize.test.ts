import { resyncChartSize, type SizedChart } from "./useChartCompact";

// HEL-1566 -- a panel resized while its chart was being created keeps the first canvas size, because echarts-for-react's
// own resize watcher starts late; a bar chart's width-step change resizes the canvas through this.

function chart(
  domSize: { w: number; h: number },
  size: { w: number; h: number },
  disposed = false,
) {
  const resize = jest.fn();
  const c: SizedChart = {
    getDom: () => ({ clientWidth: domSize.w, clientHeight: domSize.h }) as HTMLElement,
    isDisposed: () => disposed,
    getWidth: () => size.w,
    getHeight: () => size.h,
    resize,
  };
  return { c, resize };
}

describe("resyncChartSize", () => {
  it("resizes a canvas narrower than its container", () => {
    const { c, resize } = chart({ w: 1040, h: 300 }, { w: 496, h: 300 });
    resyncChartSize(c);
    expect(resize).toHaveBeenCalledWith({ width: "auto", height: "auto" });
  });

  it("resizes a canvas shorter than its container", () => {
    const { c, resize } = chart({ w: 496, h: 400 }, { w: 496, h: 300 });
    resyncChartSize(c);
    expect(resize).toHaveBeenCalledTimes(1);
  });

  it("leaves a canvas that already fits its container alone", () => {
    const { c, resize } = chart({ w: 496, h: 300 }, { w: 496, h: 300 });
    resyncChartSize(c);
    expect(resize).not.toHaveBeenCalled();
  });

  it("does nothing to a disposed chart", () => {
    const { c, resize } = chart({ w: 1040, h: 300 }, { w: 496, h: 300 }, true);
    resyncChartSize(c);
    expect(resize).not.toHaveBeenCalled();
  });

  it("does nothing for an instance that cannot report its container", () => {
    const { resize, c } = chart({ w: 1040, h: 300 }, { w: 496, h: 300 });
    resyncChartSize({ ...c, getDom: undefined });
    expect(resize).not.toHaveBeenCalled();
  });
});

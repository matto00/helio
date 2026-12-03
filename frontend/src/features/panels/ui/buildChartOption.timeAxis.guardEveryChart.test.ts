import {
  build,
  SERIES_HEADERS,
  SERIES_MAPPING,
  seriesOf,
  TIMESTAMP_X,
  xAxisOf,
} from "./timeAxisTestSupport";
import { DAYS } from "../test/buildChartOptionTimeAxisHelpers";

beforeAll(() => {
  jest
    .spyOn(HTMLCanvasElement.prototype, "getContext")
    .mockImplementation(
      () => ({ measureText: (t: string) => ({ width: t.length * 6 }), font: "" }) as never,
    );
});

describe("GUARD: every chart that is not a timestamp-x line/scatter/vertical bar is unchanged", () => {
  const mapping = { xAxis: "day", yAxis: "amount" };
  const categories = ["2026-10-09", "2026-10-01", "2026-10-02"];

  it.each(["line", "bar", "scatter"] as const)(
    "%s with a string-typed or absent-typed x keeps the category axis in row order",
    (chartType) => {
      for (const fieldTypes of [{ day: "string" }, null, undefined]) {
        const option = build(chartType, {
          rows: DAYS,
          headers: SERIES_HEADERS,
          fieldMapping: mapping,
          fieldTypes,
        });
        expect(option.useUTC).toBeUndefined();
        expect(xAxisOf(option)).toMatchObject({ type: "category" });
        if (chartType === "scatter") {
          expect(seriesOf(option)[0].data).toEqual([
            [2026, 9],
            [2026, 1],
            [2026, 2],
          ]);
        } else {
          expect(xAxisOf(option).data).toEqual(categories);
          expect(seriesOf(option)[0].data).toEqual([9, 1, 2]);
        }
      }
    },
  );

  it("a horizontal bar with a timestamp x keeps its category axis (on y)", () => {
    const option = build("bar", {
      rows: DAYS,
      headers: SERIES_HEADERS,
      fieldMapping: mapping,
      fieldTypes: TIMESTAMP_X,
      chartOptions: { bar: { orientation: "horizontal" } },
    });
    expect(option.useUTC).toBeUndefined();
    expect(option.yAxis).toMatchObject({ type: "category", data: categories });
    expect(seriesOf(option)[0].data).toEqual([9, 1, 2]);
  });

  it("a pie with a timestamp x is unchanged", () => {
    const option = build("pie", {
      rows: DAYS,
      headers: SERIES_HEADERS,
      fieldMapping: mapping,
      fieldTypes: TIMESTAMP_X,
    });
    expect(option.useUTC).toBeUndefined();
    expect(seriesOf(option)[0].data).toEqual([
      { name: "2026-10-09", value: 9 },
      { name: "2026-10-01", value: 1 },
      { name: "2026-10-02", value: 2 },
    ]);
  });

  it("a single-series category chart plots a non-numeric y as a gap (HEL-1508: gap-everywhere)", () => {
    const option = build("line", {
      rows: [
        ["Mon", "n/a", "x"],
        ["Tue", "2", "x"],
      ],
      headers: SERIES_HEADERS,
      fieldMapping: mapping,
    });
    expect(seriesOf(option)[0].data).toEqual([null, 2]);
  });

  it("a string-typed x multi-series chart keeps first-seen row order", () => {
    const option = build("line", {
      rows: [
        ["b", "1", "A"],
        ["a", "2", "A"],
      ],
      headers: SERIES_HEADERS,
      fieldMapping: SERIES_MAPPING,
      fieldTypes: { day: "string" },
    });
    expect(xAxisOf(option).data).toEqual(["b", "a"]);
  });
});

/**
 * HEL-1765 design D1/D2: the response cap and the whole-entity fit helper.
 */

import { READ_RESPONSE_CAP_CHARS, parseReadResponseCap, fitToCap } from "./responseCap.js";

describe("read response cap (HEL-1765 D1)", () => {
  it("defaults to 25,000 characters", () => {
    expect(READ_RESPONSE_CAP_CHARS).toBe(25_000);
  });

  it.each([
    [undefined, 25_000],
    ["abc", 25_000],
    ["-5", 25_000],
    ["0", 25_000],
    ["12.5", 25_000],
    ["1000", 1000],
  ])("parses %p as %p", (raw, expected) => {
    expect(parseReadResponseCap(raw)).toBe(expected);
  });
});

describe("fitToCap (HEL-1765 D2)", () => {
  const render = (kept: string[]): string =>
    JSON.stringify({ items: kept, marker: "x".repeat(20) });

  it("keeps every entity when the whole envelope fits", () => {
    expect(fitToCap(["a", "b", "c"], render, 1000)).toEqual({ count: 3, oversized: false });
  });

  it("keeps the longest prefix whose rendered envelope, marker included, fits", () => {
    const entities = ["x".repeat(100), "y".repeat(100), "z".repeat(100)];
    const cap = render(entities.slice(0, 2)).length;
    expect(fitToCap(entities, render, cap)).toEqual({ count: 2, oversized: false });
    expect(fitToCap(entities, render, cap - 1)).toEqual({ count: 1, oversized: false });
  });

  it("keeps one entity and flags it when that entity alone exceeds the cap", () => {
    expect(fitToCap(["x".repeat(500), "y"], render, 100)).toEqual({ count: 1, oversized: true });
  });

  it("returns zero for no entities", () => {
    expect(fitToCap([], render, 100)).toEqual({ count: 0, oversized: false });
  });
});

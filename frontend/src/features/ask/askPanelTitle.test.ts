import { askPanelTitle } from "./askPanelTitle";

describe("askPanelTitle", () => {
  it("names the panel in quotes", () => {
    expect(askPanelTitle("Revenue by month")).toBe('Ask about "Revenue by month"');
  });

  it("trims surrounding whitespace", () => {
    expect(askPanelTitle("  Orders \n")).toBe('Ask about "Orders"');
  });

  it.each<string | null | undefined>(["", "   \t", null, undefined])(
    "falls back to the generic label for %j",
    (value) => {
      expect(askPanelTitle(value)).toBe("Ask about this panel");
    },
  );

  it("keeps a 160-character title whole (the clamp is visual only)", () => {
    const long = "x".repeat(160);
    expect(askPanelTitle(long)).toBe(`Ask about "${long}"`);
  });
});

import { formatFieldValue } from "./index";

// HEL-2043 D11: a nested config object reads as its entries, recursively, within the 80-character bound; past the bound
// it reads "N settings"; never "an object".

describe("formatFieldValue: nested objects", () => {
  it("reads a nested object as Key: value entries", () => {
    expect(formatFieldValue({ axis: { label: "Revenue", min: 0 }, legend: true })).toBe(
      "Axis: Label: Revenue, Min: 0, Legend: yes",
    );
  });

  it("falls back to N settings past the bound, never an object", () => {
    const wide: Record<string, unknown> = {};
    for (let i = 0; i < 12; i += 1) wide[`setting${i}`] = { value: `a-rather-long-value-${i}` };
    const text = formatFieldValue(wide);
    expect(text).toBe("12 settings");
    expect(text).not.toContain("object");
  });

  it("a deeply nested value never reads as an object either", () => {
    expect(formatFieldValue({ a: { b: { c: { d: 1 } } } })).not.toContain("an object");
  });
});

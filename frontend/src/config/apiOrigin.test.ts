import { stripTrailingSlashes } from "./apiOrigin";

// HEL-2117: the pure strip, tested directly against production code (no mock applies it).
describe("stripTrailingSlashes", () => {
  it.each([
    ["", ""],
    ["https://api.x", "https://api.x"],
    ["https://api.x/", "https://api.x"],
    ["https://api.x///", "https://api.x"],
  ])("%j -> %j", (input, expected) => {
    expect(stripTrailingSlashes(input)).toBe(expected);
  });
});

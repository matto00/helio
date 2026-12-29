// Failing on purpose, for scripts/nightly-selftest/reporter-cases.mjs. Outside e2e/, so no suite selects it.
import { expect, test } from "@playwright/test";

const mode = process.env.PLANTED_MODE ?? "one";

test.describe("outer group", () => {
  test.describe("inner 100% group", () => {
    test("planted failure :: with, marks", () => {
      expect(mode === "none" ? 1 : 2).toBe(1);
    });
  });
  test("passing one", () => {});
});

if (mode === "many") {
  for (let i = 0; i < 40; i += 1) {
    test(`long planted failure ${i} ${"x".repeat(400)}`, () => {
      expect(1).toBe(2);
    });
  }
}

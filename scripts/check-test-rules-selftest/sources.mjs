// Small test sources shared by the cases.

export const spec = (...blocks) =>
  `import { expect, test } from "@playwright/test";\n${blocks.join("\n")}\n`;

export const browserTest = (title, body = "expect(1).toBe(1);", tag = "") =>
  `test(${JSON.stringify(title)}, ${tag ? `{ tag: ${JSON.stringify(tag)} }, ` : ""}async ({ page }) => {\n  ${body}\n});`;

export const jestFile = (...titles) =>
  titles
    .map(
      (t) =>
        `it(${JSON.stringify(t)}, () => {\n  expect(${JSON.stringify(t)}).toBeTruthy();\n});\n`,
    )
    .join("");

export const scalaSpec = (body) => `package p\n\nclass XSpec extends AnyWordSpec {\n${body}\n}\n`;

export const entry = (
  removed,
  survivor,
  fault = "removed the guard; red run in evidence/red.txt",
) => JSON.stringify([{ removed, survivor, fault }]);

export const noteEntry = (removed, what) =>
  JSON.stringify([{ removed, "behaviour removed": what }]);

export const NOTE = "openspec/changes/x/removed-tests.json";

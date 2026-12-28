// Which files hold tests (design D4).

/** The endings Playwright's default `testMatch` runs: `.spec.ts`, `.test.mjs`, `.spec.cts` and so on. */
const PLAYWRIGHT = /\.(test|spec)\.[cm]?[jt]sx?$/;
const BROWSER = (path) => path.endsWith(".ts") || PLAYWRIGHT.test(path);
const JEST = /\.(test|spec)\.(ts|tsx|js|jsx|mjs|cjs)$/;
const BACKEND = /^backend\/src\/test\/scala\/.*\.scala$/;

/** "browser", "jest", "backend" or null. */
export function kindOf(path) {
  if (!path || path.startsWith("openspec/")) return null;
  if (path.startsWith("e2e/")) return BROWSER(path) ? "browser" : null;
  if (BACKEND.test(path)) return "backend";
  return JEST.test(path) ? "jest" : null;
}

/** A file whose name says it holds tests: deleting one in which none is recognised is still a removal. */
export function hasTestName(path) {
  const kind = kindOf(path);
  if (kind === "backend") return /Spec\.scala$/.test(path);
  if (kind === "browser") return PLAYWRIGHT.test(path);
  return kind !== null;
}

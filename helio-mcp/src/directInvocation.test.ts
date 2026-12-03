/** HEL-1561 -- `isDirectInvocation` decides whether an entry module is the process's main module,
 *  including when launched through the npm `bin` symlink (`node_modules/.bin/helio-mcp`). */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { isDirectInvocation } from "./directInvocation.js";

describe("isDirectInvocation", () => {
  let dir: string;
  let real: string;
  let other: string;

  beforeAll(() => {
    dir = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), "helio-direct-")));
    real = path.join(dir, "real dir", "index.js");
    other = path.join(dir, "other.js");
    fs.mkdirSync(path.dirname(real));
    fs.writeFileSync(real, "");
    fs.writeFileSync(other, "");
  });
  afterAll(() => fs.rmSync(dir, { recursive: true, force: true }));

  it("is true for the plain path (including a path with spaces)", () => {
    expect(isDirectInvocation(pathToFileURL(real).href, real)).toBe(true);
  });

  it("is true when argv[1] is a symlink to the module (npx bin launch)", () => {
    const link = path.join(dir, "helio-mcp");
    fs.symlinkSync(real, link);
    // Node reports the REAL path in import.meta.url while argv[1] keeps the symlink.
    expect(isDirectInvocation(pathToFileURL(real).href, link)).toBe(true);
  });

  it("is false when argv[1] is missing", () => {
    expect(isDirectInvocation(pathToFileURL(real).href, undefined)).toBe(false);
  });

  it("is false when argv[1] cannot be resolved", () => {
    expect(isDirectInvocation(pathToFileURL(real).href, path.join(dir, "nope.js"))).toBe(false);
  });

  it("is false for a different module (merely imported)", () => {
    expect(isDirectInvocation(pathToFileURL(real).href, other)).toBe(false);
  });
});

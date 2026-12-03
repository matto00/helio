/** HEL-1561 -- the published package carries the repo's license verbatim; the two files cannot drift. */
import fs from "node:fs";
import path from "node:path";

describe("helio-mcp LICENSE", () => {
  it("is byte-identical to the repository root LICENSE", () => {
    const root = fs.readFileSync(path.resolve(__dirname, "..", "..", "LICENSE"));
    const pkg = fs.readFileSync(path.resolve(__dirname, "..", "LICENSE"));
    expect(pkg.equals(root)).toBe(true);
  });
});

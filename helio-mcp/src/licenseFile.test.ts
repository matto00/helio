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

describe("package metadata (HEL-1960)", () => {
  const readPkg = (...segments: string[]) =>
    JSON.parse(
      fs.readFileSync(path.resolve(__dirname, "..", ...segments, "package.json"), "utf8"),
    ) as {
      license: string;
      description: string;
    };

  it("declares GPL-3.0-only in helio-mcp and the repository root", () => {
    expect(readPkg().license).toBe("GPL-3.0-only");
    expect(readPkg("..").license).toBe("GPL-3.0-only");
  });

  it("describes a server that builds and edits, and names how to run it", () => {
    const { description } = readPkg();
    expect(description).toContain("npx -y helio-mcp");
    expect(description).not.toContain("read +");
    expect(description).toMatch(/build|edit/);
  });
});

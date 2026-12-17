import fs from "fs";
import path from "path";

import { TABLE_SCROLLERS } from "./tableScrollerInventory";
import { TABLE_SITES } from "./tableRenderSites";

// HEL-1026: the CSS guard only discovers scrollers that a stylesheet declares. A `<table>` rendered with no scroller at
// all (the field-declaration table on the source detail page, which pushed `main` 11-35 px sideways at 375/390 px) is
// invisible to it, so every non-test .tsx file that renders a `<table>` must be listed in `tableRenderSites.ts` with
// the scroller that holds it. Scope: the check reads source text, so a table built any other way (a third-party
// component, `React.createElement("table")`) and an inline `style={{ overflowX: "auto" }}` scroller are not seen.

const SRC = path.resolve(__dirname, "../..");

function walk(dir: string): string[] {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return walk(full);
    return entry.name.endsWith(".tsx") && !/\.test\.tsx$/.test(entry.name) ? [full] : [];
  });
}

/** Source text with block comments and whole-line `//` comments removed, so a doc comment naming `<table>` is not a site. */
export function stripTsComments(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");
}

export function rendersTable(text: string): boolean {
  return /<table[\s>]/.test(stripTsComments(text));
}

const sites = walk(SRC)
  .filter((f) => rendersTable(fs.readFileSync(f, "utf-8")))
  .map((f) => path.relative(SRC, f))
  .sort();

const tableSelectors = new Set(TABLE_SCROLLERS.map((k) => k.slice(k.indexOf(": ") + 2)));

describe("every table render site names its scroller (HEL-1026)", () => {
  it("finds the render sites (guard is not vacuous)", () => {
    expect(sites.length).toBeGreaterThan(10);
  });

  it("lists every file that renders a <table>, and no file that does not", () => {
    const listed = Object.keys(TABLE_SITES).sort();
    expect({
      unlisted: sites.filter((s) => !listed.includes(s)),
      stale: listed.filter((s) => !sites.includes(s)),
    }).toEqual({ unlisted: [], stale: [] });
  });

  it("names only table scrollers from the CSS inventory", () => {
    const unknown = Object.entries(TABLE_SITES).flatMap(([file, site]) =>
      site.scrollers.filter((s) => !tableSelectors.has(s)).map((s) => `${file}: ${s}`),
    );
    expect(unknown).toEqual([]);
  });

  it("applies an 'in-file' scroller's class in that file", () => {
    const missing = Object.entries(TABLE_SITES)
      .filter(([, site]) => site.where === "in-file")
      .flatMap(([file, site]) => {
        const text = fs.readFileSync(path.join(SRC, file), "utf-8");
        return site.scrollers.filter((s) => !text.includes(s.slice(1))).map((s) => `${file}: ${s}`);
      });
    expect(missing).toEqual([]);
  });

  it("gives every host or no-scroller entry a reason", () => {
    const bare = Object.entries(TABLE_SITES)
      .filter(([, site]) => site.where !== "in-file" && site.why.trim().length < 12)
      .map(([file]) => file);
    expect(bare).toEqual([]);
  });
});

describe("render-site parser", () => {
  it("sees a JSX table and ignores one named only in a comment", () => {
    expect(rendersTable("return <table className='x'></table>;")).toBe(true);
    expect(
      rendersTable("/** wraps the `<table>` in a div */\n// <table> too\nreturn <div/>;"),
    ).toBe(false);
  });
});

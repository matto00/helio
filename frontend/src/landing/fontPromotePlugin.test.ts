import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { inlineScriptTexts } from "../../../scripts/lib/hosting-headers.cjs";
import {
  FONT_PROMOTE_PLACEHOLDER,
  FONT_PROMOTE_SCRIPT,
  fontPromotePlugin,
  insertFontPromote,
} from "./fontPromotePlugin";

// HEL-1859: the font-stylesheet promotion script is one module, inserted into all four HTML entries at build and dev time.
const ROOT = resolve(__dirname, "../..");
const PAGES = ["index.html", "app.html", "privacy.html", "terms.html"] as const;
const read = (name: string) => readFileSync(resolve(ROOT, name), "utf8");
const hashOf = (text: string) => `'sha256-${createHash("sha256").update(text).digest("base64")}'`;

describe("insertFontPromote", () => {
  it("replaces the placeholder with one inline script that carries exactly the module's text", () => {
    const out = insertFontPromote(`<head>\n    ${FONT_PROMOTE_PLACEHOLDER}\n  </head>`, "x.html");
    expect(out).toBe(`<head>\n    <script>${FONT_PROMOTE_SCRIPT}</script>\n  </head>`);
    expect(out).not.toContain(FONT_PROMOTE_PLACEHOLDER);
  });

  it.each([
    ["is missing", "<head></head>"],
    ["is misspelt", "<head><!-- @font-promot --></head>"],
    ["appears twice", `${FONT_PROMOTE_PLACEHOLDER}${FONT_PROMOTE_PLACEHOLDER}`],
  ])("fails, naming the page, when the placeholder %s", (_name, html) => {
    expect(() => insertFontPromote(html, "privacy.html")).toThrow(/privacy\.html/);
  });
});

describe("the four HTML entries", () => {
  it.each(PAGES)("%s has the placeholder once and no pasted copy of the script", (page) => {
    const html = read(page);
    expect(html.split(FONT_PROMOTE_PLACEHOLDER)).toHaveLength(2);
    expect(html).not.toContain("l.media");
  });

  it("the placeholder sits right after the media=print stylesheet link, before the noscript copy", () => {
    for (const page of PAGES) {
      const html = read(page);
      const at = html.indexOf(FONT_PROMOTE_PLACEHOLDER);
      expect(html.slice(0, at).trimEnd().endsWith('media="print"\n    />')).toBe(true);
      expect(
        html
          .slice(at + FONT_PROMOTE_PLACEHOLDER.length)
          .trimStart()
          .startsWith("<noscript>"),
      ).toBe(true);
    }
  });

  it("every page gets the byte-identical script, whose hash is in the content policy", () => {
    const hosting = JSON.parse(read("firebase.json")) as {
      hosting: { headers: { headers?: { key: string; value: string }[] }[] };
    };
    // The content policy is whichever header holds `script-src`: Report-Only today, the enforcing header once HEL-2167
    // moves it.
    const policy = hosting.hosting.headers
      .flatMap((h) => h.headers ?? [])
      .find((h) => h.value.includes("script-src"))?.value;
    expect(policy).toBeDefined(); // some header holds a script-src policy
    expect(policy).toContain(hashOf(FONT_PROMOTE_SCRIPT));
    const scripts = PAGES.map((page) => {
      const out = insertFontPromote(read(page), page);
      return inlineScriptTexts(out).filter((s) => s.includes("l.media"));
    });
    for (const s of scripts) expect(s).toEqual([FONT_PROMOTE_SCRIPT]);
  });
});

describe("fontPromotePlugin", () => {
  it("runs before Vite's own HTML processing and throws for a page without the placeholder", () => {
    const plugin = fontPromotePlugin();
    const hook = plugin.transformIndexHtml as {
      order: string;
      handler: (html: string, ctx: { path: string }) => string;
    };
    expect(hook.order).toBe("pre");
    expect(() => hook.handler("<html></html>", { path: "/app.html" })).toThrow(/app\.html/);
    expect(hook.handler(read("app.html"), { path: "/app.html" })).toContain("l.media");
  });
});

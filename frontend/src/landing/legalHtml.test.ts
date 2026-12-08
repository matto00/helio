import fs from "fs";
import path from "path";

import { ThemeStorageKey } from "../theme/theme";

const read = (file: string) => fs.readFileSync(path.resolve(__dirname, "../..", file), "utf8");

describe.each([
  ["privacy.html", "/privacy", "Privacy Policy"],
  ["terms.html", "/terms", "Terms of Service"],
])("legal page %s (HEL-1855)", (file, route, heading) => {
  const html = read(file);

  it("has its heading, title and canonical URL", () => {
    expect(html).toContain(`<h1>${heading}</h1>`);
    expect(html).toContain(`<title>${heading} · Helio</title>`);
    expect(html).toContain(`<link rel="canonical" href="https://helioapp.dev${route}" />`);
  });

  it("is a static page: the legal entry, no app entry, no React root", () => {
    expect(html).toContain('src="/src/landing/legal.ts"');
    expect(html).not.toContain("/src/main.tsx");
    expect(html).not.toContain('id="root"');
  });

  it("follows the stored theme but never redirects a signed-in reader to the app", () => {
    expect(html).toContain(`getItem("${ThemeStorageKey}")`);
    expect(html).not.toContain("location.replace");
  });

  it("links to both legal pages from its footer", () => {
    const footer = html.slice(html.indexOf('<footer class="foot">'));
    expect(footer).toContain('href="/privacy"');
    expect(footer).toContain('href="/terms"');
  });
});

describe("privacy.html Google disclosures (HEL-1854 brand verification)", () => {
  const html = read("privacy.html");

  it("says how Google user data is used and states the Limited Use commitment", () => {
    expect(html).toContain('id="google"');
    expect(html).toContain("Google API Services User Data Policy");
    expect(html).toContain("Limited Use requirements");
  });

  it("discloses that assistant web searches go to Anthropic and its search provider (HEL-2008 ruling)", () => {
    expect(html).toContain("Anthropic and its search provider");
  });
});

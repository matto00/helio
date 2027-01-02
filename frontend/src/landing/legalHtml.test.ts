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

describe("legal pages on account deletion (HEL-562)", () => {
  // Markup and wrapping aside: the sentences a reader sees.
  const words = (file: string) =>
    read(file)
      .replace(/<[^>]+>/g, " ")
      .replace(/\s+/g, " ");

  it("says where to delete the account, what stays, and offers a copy of the data by email only", () => {
    const privacy = words("privacy.html");
    for (const sentence of [
      "To delete your account, open Settings in the app and choose Delete account. To get a copy of your data, email support@helioapp.dev before you delete your account and we'll send it within 30 days.",
      "Two things stay in Helio. Our log of changes and sign-ins keeps its entries: they hold your user ID, and older records of failed sign-ins can hold your email address. What you added to other people's dashboards, pipelines and forms, and results they saved from your sources, stays with them, except your sources themselves and panels that show results of your pipelines. Emails you sent us stay in our mailbox.",
    ]) {
      expect(privacy).toContain(sentence);
    }
    expect(privacy).not.toContain("are coming");
  });

  it("lets people delete the account themselves in the terms too, with the link to the policy", () => {
    expect(words("terms.html")).toContain(
      "You can stop using Helio at any time and delete your account as described in the Privacy Policy",
    );
    expect(read("terms.html")).toContain('<a href="/privacy#rights">Privacy Policy</a>');
  });

  it.each(["privacy.html", "terms.html"])("keeps the date the owner chose in %s", (file) => {
    expect(words(file)).toContain("Effective December 8, 2026");
  });

  it("names what stays in local storage, the unread alert count included (HEL-2348)", () => {
    expect(words("privacy.html")).toContain(
      "unsaved drafts, product events waiting to be sent, your number of unread alerts and when we last checked it, and a note that you are signed in so the home page can take you straight to the app.",
    );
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

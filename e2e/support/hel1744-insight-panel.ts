import { expect, type APIRequestContext, type Page } from "@playwright/test";

const CSRF = { "X-Helio-Requested-With": "1" };

export async function api<T>(
  request: APIRequestContext,
  method: "post" | "get",
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res =
    method === "post"
      ? await request.post(url, { data, headers: CSRF })
      : await request.get(url, { headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

/** Computed-style, geometry, hit-test and focus facts about the open popover, read in the real page. */
async function popoverFacts(page: Page) {
  return page.evaluate(() => {
    const el = document.querySelector<HTMLElement>(".provenance-popover");
    if (!el) return null;
    const r = el.getBoundingClientRect();
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return {
      visibility: getComputedStyle(el).visibility,
      width: r.width,
      height: r.height,
      hitInside: hit !== null && el.contains(hit),
      focusInside: el.contains(document.activeElement),
    };
  });
}

export async function expectPopoverOpenWithFocus(page: Page) {
  await expect
    .poll(async () => {
      const f = await popoverFacts(page);
      return (
        f !== null &&
        f.visibility === "visible" &&
        f.width > 0 &&
        f.height > 0 &&
        f.hitInside &&
        f.focusInside
      );
    })
    .toBe(true);
}

export const RICH_MARKDOWN = [
  "Leaders:",
  "1. north 640 [c1]",
  "2. west 575 [c1]",
  "",
  "## A heading",
  "",
  "> a quote line",
  "",
  "__strong__ and _soft_ and snake_case_word.",
  "",
  "<script>window.__pwned = 1</script>",
  "",
  '<img src="x" onerror="window.__pwned = 2">',
  "",
  "[click me](https://evil.example/x) and <https://evil.example/auto>",
  "",
  "![pic](https://evil.example/p.png)",
  "",
  "[c1]: https://evil.example/def",
  "",
  "Unknown [c9] marker.",
].join("\n");

/** The rich and hostile insight, in the real browser: markdown renders, nothing from it is a link, image, script or frame. */
export async function expectRichMarkdown(page: Page) {
  const md = page.locator(".insight-markdown").filter({ hasText: "Unknown [c9] marker." });
  await expect(md).toBeVisible({ timeout: 20_000 });
  await expect(md.locator("ol > li")).toHaveCount(2);
  await expect(md.locator("blockquote")).toContainText("a quote line");
  await expect(md.locator("strong").filter({ hasText: "A heading" })).toHaveCount(1);
  await expect(md.locator("strong").filter({ hasText: /^strong$/ })).toHaveCount(1);
  await expect(md.locator("em").filter({ hasText: /^soft$/ })).toHaveCount(1);
  await expect(md).toContainText("snake_case_word");
  await expect(md).not.toContainText("##");
  await expect(md).not.toContainText("evil.example/def");
  await expect(md).toContainText("click me");
  // Only the two list chips: [c9] is unknown, the definition line is removed.
  await expect(md.getByRole("button", { name: /^Source: / })).toHaveCount(2);
  await expect(md.locator("a, img, script, iframe, h1, h2, h3, h4, h5, h6")).toHaveCount(0);
  await expect(md.locator("[href], [src], [onerror], [onclick]")).toHaveCount(0);
  expect(
    await page.evaluate(() => (window as unknown as { __pwned?: number }).__pwned),
  ).toBeUndefined();
}

export const VIEWPORTS = [
  { name: "desktop", width: 1280, height: 800 },
  { name: "phone", width: 390, height: 844 },
] as const;

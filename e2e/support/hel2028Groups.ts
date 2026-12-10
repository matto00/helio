import { expect, type APIRequestContext, type Page } from "@playwright/test";

// HEL-2028: shared seeding helpers of the two panel-group specs.

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel2028", displayName: "HEL-2028", isolate: true } as const;
export const PIXEL = "/orbit-mark.svg"; // a real public asset of the dev server

export async function makeDashboard(request: APIRequestContext, name: string): Promise<string> {
  const res = await request.post("/api/dashboards", { data: { name }, headers: CSRF });
  expect(res.status()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

export async function makePanel(
  request: APIRequestContext,
  dashboardId: string,
  title: string,
  type: "markdown" | "image" | "text",
): Promise<string> {
  const config =
    type === "image"
      ? { imageUrl: PIXEL, imageFit: "cover" }
      : {
          content: `${title} body text that is long enough to wrap onto a second line of the card.`,
        };
  const res = await request.post("/api/panels", {
    data: { dashboardId, title, type, config },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

export const card = (page: Page) => page.locator("article.story-card");

export async function noScrollbar(page: Page) {
  await page.waitForTimeout(1500); // the card settles on its measured height (images load, then it re-measures)
  const overflow = await card(page)
    .first()
    .evaluate((el) => {
      const content = el.querySelector(".story-card__content") as HTMLElement;
      return {
        card: el.scrollHeight - el.clientHeight,
        content: content.scrollHeight - content.clientHeight,
      };
    });
  expect(overflow.card).toBeLessThanOrEqual(1);
  expect(overflow.content).toBeLessThanOrEqual(1);
}

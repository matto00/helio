import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { CSRF_HEADER } from "./auth";

export const AUTH = { prefix: "hel1572", displayName: "HEL-1572" } as const;
export const json = { [CSRF_HEADER]: "1" };

export async function setPref(request: APIRequestContext, body: Record<string, unknown>) {
  const res = await request.patch("/api/users/me/preferences", { data: body, headers: json });
  expect(res.status()).toBe(200);
}

export async function fontFamily(page: Page, selector: string): Promise<string> {
  return (
    await page
      .locator(selector)
      .first()
      .evaluate((el) => getComputedStyle(el).fontFamily)
  )
    .replace(/["']/g, "")
    .trim();
}

export async function probe(page: Page) {
  return page.evaluate(
    () =>
      (
        window as unknown as {
          __probe: { firstHeadingFont: string | null; typeStyleSetWithRootEmpty: boolean | null };
        }
      ).__probe,
  );
}

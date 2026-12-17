import { expect, type Page } from "@playwright/test";

import { clientNavigate, openProposalConversation } from "./hel2043-proposal-card";
import type { Check, Prepared, Row } from "./hel2043-matrix-rows";

// HEL-2043: the open-page helpers shared by hel2043-open-page.spec.ts and hel2043-stale-exits.spec.ts. The assistant opens with
// Ctrl+J ON TOP of a live page, so each cell opens the conversation first, then the page, then the launcher over it.
export const CARD = ".proposal-card";

/** Text as the SCREEN shows it: visible, exact, and not inside a proposal card. The card names what it applied (a link, a summary), so
 *  a match inside it proves nothing about the list or page being checked (skeptic-final-3 CR2: the create and rename cells passed on the
 *  card for as long as the client-side navigation had not yet replaced /chat). */
export const onScreen = (page: Page, text: string) =>
  page
    .getByText(text, { exact: true })
    .and(page.locator(":not(.proposal-card, .proposal-card *)"))
    .filter({ visible: true });

export async function shows(page: Page, check: Check) {
  for (const text of check.present ?? []) await expect(onScreen(page, text).first()).toBeVisible();
  for (const text of check.absent ?? []) await expect(onScreen(page, text)).toHaveCount(0);
}

// Reach the conversation first (the launcher shows the latest one), then the live page, then open the launcher over it.
export async function openOver(
  page: Page,
  request: Parameters<typeof openProposalConversation>[1],
  row: Row,
  tag: string,
) {
  let prep!: Prepared;
  const world = await openProposalConversation(page, request, {
    kind: "patch",
    label: `${row.id}-${tag}`,
    theme: "light",
    width: 1280,
    height: 800,
    prepare: async (r, w) => {
      prep = await row.prepare(r, w, `${row.id}-${tag}`.replace(/[^a-z0-9-]/gi, "-"));
      return prep.edits;
    },
  });
  await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toBeVisible();
  await clientNavigate(page, prep.screen);
  return { prep, world };
}

export async function applyInLauncher(page: Page) {
  await page.keyboard.press("Control+j");
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
  await page.keyboard.press("Escape");
}

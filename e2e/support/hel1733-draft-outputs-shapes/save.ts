import { expect, type Page } from "@playwright/test";
import { SAVED_OUTPUT, type Seeded, type Viewport } from "./base";

export interface BodyOutput {
  id?: string;
  clientId?: string;
  name: string;
  nodeStepId?: string;
  nodeStepClientId?: string;
  rootId?: string;
  config?: Record<string, unknown>;
}
export interface Body {
  steps: { id?: string; clientId?: string; type: string }[];
  outputs: BodyOutput[];
}

export async function saveAndRun(page: Page, confirmCascade = false): Promise<Body> {
  const saved = page.waitForResponse(
    (r) => r.url().includes("/draft/save") && r.request().method() === "POST" && r.status() < 300,
  );
  await page.getByRole("button", { name: "Save and run" }).click();
  if (confirmCascade) {
    const dialog = page.getByRole("dialog").filter({ hasText: "This save removes other things" });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText(`Output: ${SAVED_OUTPUT}`)).toBeVisible();
    await expect(dialog.getByText(/1 panel bound to those Outputs/)).toBeVisible();
    await dialog.getByRole("button", { name: "Remove and save" }).click();
  }
  const response = await saved;
  return JSON.parse(response.request().postData() ?? "{}") as Body;
}

export interface Action {
  name: string;
  /** Output names in the spine after the action. */
  expected: string[];
  run: (page: Page, viewport: Viewport) => Promise<void>;
  verifyBody: (body: Body, seeded: Seeded) => void;
  cascade?: boolean;
  /** Reads what the server stored after the save and reload. */
  verifyStored?: (page: Page, seeded: Seeded) => Promise<void>;
}

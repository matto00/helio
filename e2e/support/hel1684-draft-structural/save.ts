import { expect, type Locator, type Page } from "@playwright/test";
import { spineRows } from "../pipelineSpine";

export function rowCount(page: Page): Locator {
  return spineRows(page);
}

export interface BodyStep {
  id?: string;
  clientId?: string;
  type: string;
  parentStepId?: string;
  parentClientId?: string;
  position: number;
}

export async function saveAndRun(page: Page): Promise<{ steps: BodyStep[] }> {
  const saved = page.waitForResponse(
    (r) => r.url().includes("/draft/save") && r.request().method() === "POST",
  );
  await page.getByRole("button", { name: "Save and run" }).click();
  const response = await saved;
  expect(response.status(), await response.text()).toBe(200);
  return JSON.parse(response.request().postData() ?? "{}");
}

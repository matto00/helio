import { type Page } from "@playwright/test";
import { createTable, stepMenu } from "./hel1733-draft-outputs-shapes";

export async function createOnStepOne(page: Page, name: string): Promise<void> {
  await stepMenu(page, "desktop", 0, "Add output");
  await createTable(page, name);
}

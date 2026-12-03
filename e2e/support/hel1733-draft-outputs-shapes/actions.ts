import { expect } from "@playwright/test";
import { spineRows } from "../pipelineSpine";
import { type Action } from "./save";
import { NEW, SAVED_OUTPUT, SEEDED_MAPPING, type StoredOutput } from "./base";
import { closeStepSheet, createTable, outputSheet, pickOption, sheetReady, stepMenu } from "./ui";

export const ACTIONS: Action[] = [
  {
    name: "create Output on a saved step",
    expected: [SAVED_OUTPUT, NEW],
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Add output");
      await createTable(page, NEW);
    },
    verifyBody: (body, s) => {
      const created = body.outputs.filter((o) => o.clientId !== undefined);
      expect(created).toHaveLength(1);
      expect(created[0]).toMatchObject({ name: NEW, nodeStepId: s.stepIds[0] });
    },
  },
  {
    name: "create Output on the root",
    expected: [SAVED_OUTPUT, NEW],
    run: async (page) => {
      await closeStepSheet(page);
      await page.getByRole("button", { name: "New output" }).click();
      await createTable(page, NEW);
    },
    verifyBody: (body) => {
      const created = body.outputs.filter((o) => o.clientId !== undefined);
      expect(created).toHaveLength(1);
      expect(created[0].rootId).toBeTruthy();
    },
  },
  {
    name: "create Output on a draft-new step",
    expected: [SAVED_OUTPUT, NEW],
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Insert step after");
      const option = page.locator("#step-palette-option-limit");
      await expect(option).toBeVisible();
      await option.click();
      await expect(option).toBeHidden();
      await closeStepSheet(page);
      await expect(spineRows(page).nth(1).locator(".spine-row__count")).toHaveText(/\d/);
      await stepMenu(page, viewport, 1, "Add output");
      await createTable(page, NEW);
    },
    verifyBody: (body) => {
      const created = body.outputs.filter((o) => o.clientId !== undefined);
      expect(created).toHaveLength(1);
      expect(created[0].nodeStepClientId).toBeTruthy();
    },
  },
  {
    name: "edit an Output",
    expected: ["hel1733 renamed"],
    run: async (page) => {
      await closeStepSheet(page);
      await page.getByRole("button", { name: `Open ${SAVED_OUTPUT} output` }).click();
      const s = outputSheet(page);
      await sheetReady(page);
      await s.getByLabel("Name").fill("hel1733 renamed");
      await pickOption(page, "Chart type", "Bar");
      await s.getByRole("button", { name: "Save", exact: true }).click();
      await expect(s).toBeHidden();
    },
    verifyBody: (body, s) => {
      expect(body.outputs).toHaveLength(1);
      expect(body.outputs[0]).toMatchObject({ id: s.outputId, name: "hel1733 renamed" });
      // The WHOLE resulting config (D4): the new chart type, the seeded mapping untouched.
      expect(body.outputs[0].config).toMatchObject({
        chartType: "bar",
        fieldMapping: SEEDED_MAPPING,
      });
    },
    verifyStored: async (page, s) => {
      const res = await page.request.get(`/api/pipelines/${s.pipelineId}/outputs`);
      const list = (await res.json()) as { items?: StoredOutput[] } | StoredOutput[];
      const stored = (Array.isArray(list) ? list : (list.items ?? [])).find(
        (o) => o.id === s.outputId,
      );
      expect(stored, "the edited Output is stored").toBeDefined();
      expect(stored).toMatchObject({ name: "hel1733 renamed" });
      expect(stored?.config).toMatchObject({ chartType: "bar", fieldMapping: SEEDED_MAPPING });
    },
  },
  {
    name: "delete an Output bound to a panel",
    expected: [],
    cascade: true,
    run: async (page) => {
      await closeStepSheet(page);
      await page.getByRole("button", { name: `Open ${SAVED_OUTPUT} output` }).click();
      const s = outputSheet(page);
      await sheetReady(page);
      await s.getByRole("button", { name: "Delete", exact: true }).click();
      await s.getByRole("button", { name: /^Confirm delete \(removes from 1 dashboard\)/ }).click();
      await expect(s).toBeHidden();
    },
    verifyBody: (body) => {
      expect(body.outputs).toEqual([]);
    },
  },
  {
    name: "delete an Output created in the draft",
    expected: [SAVED_OUTPUT],
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Add output");
      await createTable(page, NEW);
      await closeStepSheet(page);
      await page.getByRole("button", { name: `Open ${NEW} output` }).click();
      const s = outputSheet(page);
      await sheetReady(page);
      await s.getByRole("button", { name: "Delete", exact: true }).click();
      await s.getByRole("button", { name: /^Confirm delete/ }).click();
      await expect(s).toBeHidden();
    },
    verifyBody: (body) => {
      expect(body.outputs.filter((o) => o.clientId !== undefined)).toEqual([]);
    },
  },
  {
    name: "shape",
    expected: [SAVED_OUTPUT],
    run: async (page, viewport) => {
      if (viewport === "desktop") {
        await closeStepSheet(page);
        await page.getByRole("button", { name: "Add Outputs from a shape" }).click();
      } else {
        await page.getByRole("button", { name: /^Pipeline actions|^More/ }).click();
        await page.getByRole("menuitem", { name: "Add Outputs from a shape" }).click();
      }
      const modal = page.getByRole("dialog", { name: "Add Outputs from a shape" });
      await modal.getByRole("button", { name: /Passthrough/ }).click();
      await modal.getByLabel("Fields").fill("date,status");
      await modal.getByRole("button", { name: "Add steps" }).click();
      await expect(modal).toBeHidden();
      await expect(spineRows(page)).toHaveCount(4);
      await expect(spineRows(page).nth(3).locator(".spine-row__count")).toHaveText(/\d/);
    },
    verifyBody: (body) => {
      expect(body.steps.filter((st) => st.clientId !== undefined)).toHaveLength(1);
    },
  },
  {
    name: "aggregate tail",
    expected: [SAVED_OUTPUT, "hel1733 by status"],
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Add output");
      const s = outputSheet(page);
      await sheetReady(page);
      await s.getByLabel("Name").fill("hel1733 by status");
      await pickOption(page, "Group by field", "status");
      await pickOption(page, "Aggregation value field", "duration_s");
      await pickOption(page, "Aggregation function", /sum/i);
      await s.getByRole("button", { name: "Add as tail with aggregate" }).click();
      await expect(s).toBeHidden();
    },
    verifyBody: (body) => {
      expect(body.steps.filter((st) => st.type === "aggregate")).toHaveLength(1);
      expect(body.outputs.filter((o) => o.clientId !== undefined)).toHaveLength(1);
    },
  },
];

import { expect, type Page } from "@playwright/test";
import { editorAction, selectRow, spineRows } from "../pipelineSpine";
import { settleTransitions } from "../settleTransitions";
import { COMPUTE, FILTER, LIMIT, SORT, type Viewport } from "./base";
import { type BodyStep } from "./save";
import { closeSheet, pickStep, sheet, stepMenu } from "./ui";

export interface Action {
  name: string;
  /** Spine titles after the action, in document order. */
  expected: string[];
  /** Whether the action adds a step (the Save & run body then carries exactly one client id). */
  addsStep: boolean;
  /** Where the new step is, when it adds one (its spine row index). */
  newRow?: number;
  run: (page: Page, viewport: Viewport) => Promise<void>;
  desktopOnly?: boolean;
  /** What the Save & run body must say, so one op cannot pass for another (a lane and an insert show the same titles). */
  verifyBody?: (steps: BodyStep[], stepIds: string[]) => void;
}

export const ACTIONS: Action[] = [
  {
    name: "add step",
    expected: [FILTER, SORT, COMPUTE, LIMIT],
    addsStep: true,
    newRow: 3,
    run: async (page, viewport) => {
      await closeSheet(page);
      void viewport;
      await page.getByRole("button", { name: "+ Add transformation step" }).click();
      await pickStep(page, "limit");
    },
  },
  {
    name: "insert step",
    expected: [FILTER, LIMIT, SORT, COMPUTE],
    addsStep: true,
    newRow: 1,
    verifyBody: (steps, ids) => {
      const fresh = steps.find((st) => st.clientId !== undefined)!;
      expect(fresh).toMatchObject({ parentStepId: ids[0], position: 0 });
      expect(steps.find((st) => st.id === ids[1])).toMatchObject({
        parentClientId: fresh.clientId,
      });
    },
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Insert step after");
      await pickStep(page, "limit");
    },
  },
  {
    name: "duplicate step",
    expected: [FILTER, SORT, SORT, COMPUTE],
    addsStep: true,
    newRow: 2,
    verifyBody: (steps, ids) => {
      const clone = steps.find((st) => st.clientId !== undefined)!;
      expect(clone).toMatchObject({ parentStepId: ids[1], position: 0, type: "sort" });
      expect(steps.find((st) => st.id === ids[2])).toMatchObject({
        parentClientId: clone.clientId,
      });
    },
    run: async (page, viewport) => {
      if (viewport === "desktop") {
        await selectRow(page, 1);
        await editorAction(page, "Duplicate step").click();
      } else {
        await spineRows(page).nth(1).locator(".spine-row__select").click();
        await expect(sheet(page)).toBeVisible();
        await settleTransitions(page);
        await sheet(page).getByRole("button", { name: "Duplicate step" }).click();
      }
    },
  },
  {
    name: "+ lane step",
    expected: [FILTER, LIMIT, SORT, COMPUTE],
    addsStep: true,
    newRow: 1,
    verifyBody: (steps, ids) => {
      const lane = steps.find((st) => st.clientId !== undefined)!;
      expect(lane.parentStepId).toBe(ids[0]);
      expect(lane.position).toBeGreaterThanOrEqual(1);
      expect(steps.find((st) => st.id === ids[1])).toMatchObject({
        parentStepId: ids[0],
        position: 0,
      });
    },
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, "Branch from here");
      await pickStep(page, "limit");
    },
  },
  {
    name: "Move down",
    expected: [SORT, FILTER, COMPUTE],
    addsStep: false,
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 0, /^Move step down/);
    },
  },
  {
    name: "Move up",
    expected: [FILTER, COMPUTE, SORT],
    addsStep: false,
    run: async (page, viewport) => {
      await stepMenu(page, viewport, 2, /^Move step up/);
    },
  },
  {
    name: "drag reorder",
    expected: [SORT, FILTER, COMPUTE],
    addsStep: false,
    desktopOnly: true,
    run: async (page) => {
      const src = await spineRows(page).nth(0).locator(".spine-row__grip").elementHandle();
      const dst = await spineRows(page).nth(2).elementHandle();
      // The grip is a plain HTML5 `draggable`; the drag events are dispatched on the elements the app listens on
      // (the same approach as hel908-trunk-reorder-drag.spec.ts), a frame apart so React commits the over index.
      await page.evaluate(
        async ([s, d]) => {
          const dataTransfer = new DataTransfer();
          const raf = () => new Promise<void>((resolve) => requestAnimationFrame(() => resolve()));
          const fire = (el: Element, type: string) =>
            el.dispatchEvent(
              new DragEvent(type, { bubbles: true, cancelable: true, dataTransfer }),
            );
          fire(s as Element, "dragstart");
          await raf();
          fire(d as Element, "dragover");
          await raf();
          await raf();
          fire(d as Element, "drop");
          await raf();
          fire(s as Element, "dragend");
        },
        [src, dst],
      );
    },
  },
];

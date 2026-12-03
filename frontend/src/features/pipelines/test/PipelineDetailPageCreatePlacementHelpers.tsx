// HEL-1345 D5/D11 — step-create placement in the editor. A create applies the server-reported
// delta (`reparentedStepIds`) to local state instead of resyncing wholesale, so local-only drafts,
// open cards and render keys survive; a gap insert anchors on a persisted step id (`parentStepId`),
// never on an index. Every create here is held on a deferred promise so response ORDER is explicit.
import { fireEvent, screen, within } from "@testing-library/react";
import type { PipelineStep } from "../types/pipelineStep";
import {
  chooseStepAction,
  closeStepSheet,
  openStepSheet,
  queryStepSheet,
  stepSheet,
} from "../ui/pipelineMobileTestKit";

/** The server's create response: the created step plus the ids it re-parented. */
export function createdResp(step: PipelineStep, reparentedStepIds: string[] = []): PipelineStep {
  return { ...step, reparentedStepIds } as unknown as PipelineStep;
}

export type Deferred = {
  resolve: (s: PipelineStep) => Promise<void>;
  reject: (e: Error) => Promise<void>;
};

/** The step rows' labels in document order. */
export const labelsInOrder = () =>
  Array.from(document.querySelectorAll(".spine-row__title")).map((el) => el.textContent ?? "");

/** Closes the step sheet when one is open (a user dismisses it before tapping another row). */
export async function ensureSheetClosed() {
  if (queryStepSheet() !== null) await closeStepSheet();
}

/** Inserts a step before / after the row labelled `label`, through that row's sheet's "Step actions" menu. */
export async function insertRelativeTo(
  position: "before" | "after",
  label: RegExp | string,
  option: RegExp,
) {
  await ensureSheetClosed();
  openStepSheet(label);
  chooseStepAction(position === "before" ? "Insert step before" : "Insert step after");
  fireEvent.click(await screen.findByRole("option", { name: option }));
}
export const insertAfter = (label: RegExp | string, option: RegExp) =>
  insertRelativeTo("after", label, option);

export const addBottom = () =>
  screen.getByRole("button", { name: /\+ Add (transformation )?step/ });

export async function appendBottom(option: RegExp) {
  await ensureSheetClosed();
  fireEvent.click(addBottom());
  fireEvent.click(await screen.findByRole("option", { name: option }));
}

export function chooseSelectOption(comboboxName: RegExp, optionLabel: string) {
  fireEvent.click(within(stepSheet()).getByRole("combobox", { name: comboboxName }));
  fireEvent.click(screen.getByRole("option", { name: optionLabel }));
}

// HEL-1321 — an AI draft step is created when its config first becomes complete. The create
// resolving swaps the temp id for the server id in place; the card must NOT remount collapsed
// (its React key is stable across the swap), and an edit made while the POST was in flight must
// reach the server. The create POST is held on a deferred promise so the window is deterministic
// (the draft path issues no post-create steps GET, unlike HEL-1294's create-immediately paths).
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { chooseStepAction, stepRows, stepSheet } from "../ui/pipelineMobileTestKit";
import type { PipelineStep } from "../types/pipelineStep";

export function persisted(id: string, type: "rename" | "filter", position: number): PipelineStep {
  const base = { id, pipelineId: "pipe-1", position, createdAt: "", updatedAt: "" };
  return type === "rename"
    ? { ...base, type, config: { renames: {} } }
    : { ...base, type, config: { combinator: "AND", conditions: [] } };
}

export function chooseSelectOption(comboboxName: RegExp, optionLabel: string) {
  fireEvent.click(within(stepSheet()).getByRole("combobox", { name: comboboxName }));
  fireEvent.click(screen.getByRole("option", { name: optionLabel }));
}

// The AI draft opens in the phone's step sheet as soon as it is added (HEL-1582), so every query for its editor
// is scoped to that sheet.
export const instructionBox = () =>
  within(stepSheet()).getByRole("textbox", { name: /instruction for the model/i });
/** The open sheet's focused editor for the Generate-text step. */
export const generateEditor = () => within(stepSheet()).getByLabelText(/^Step \d+ Generate text$/);
export const draftMarkerInSheet = () => within(stepSheet()).queryByText(/draft.*not yet saved/i);

export async function addTrunkDraft() {
  fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
  fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));
}

/** Opens the `anchorIndex`-th step's sheet and branches a Generate-text lane draft from it. */
export async function addLaneDraft(anchorIndex = 0) {
  await waitFor(() => expect(stepRows().length).toBeGreaterThan(anchorIndex));
  fireEvent.click(stepRows()[anchorIndex]);
  chooseStepAction("Branch from here");
  fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));
}

// HEL-1579: the desktop spine's editing behaviour -- adding / inserting / branching / reordering / removing /
// disabling / duplicating through spine rows and the row menu, the focused editor's save-on-selection-change
// (flush) rules, the preview table's freshness and ordering rules (design.md D7/D8), the creating-step guard, the
// steps-fetch failure state and the Output hooks. Each assertion that used to target a card or a river gap on
// desktop is recorded against its replacement here in the change's `test-migration.md`.
import { fireEvent, screen, within } from "@testing-library/react";

export const spine = () => screen.getByLabelText("Steps and outputs");
export const rowTitles = () =>
  Array.from(document.querySelectorAll(".spine-row__title")).map((el) => el.textContent ?? "");
export const rowButton = (n: number, label: string) =>
  within(spine()).getByRole("button", { name: new RegExp(`^Step ${n}: ${label}`) });

export function openRowMenu(label: string) {
  fireEvent.click(screen.getByRole("button", { name: `Step actions for ${label}` }));
  return screen.getByRole("menu", { name: `Step actions for ${label}` });
}

export async function pickFromPalette(name: RegExp) {
  fireEvent.click(await screen.findByRole("option", { name }));
}

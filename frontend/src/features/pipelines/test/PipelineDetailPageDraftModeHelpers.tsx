// HEL-1631: the desktop pipeline page in draft mode. Editing a step makes a client-only draft; counts and the preview recompute
// in the browser; nothing is written until Save & run, whose every outcome is covered here (a started run, a refused run, a
// stale base, a cascade confirmation, a validation failure, Undo and its refusal). The phone's draft slot is covered in
// PipelineMobileLayout.test.tsx; the zero-request guarantee over a real network in e2e/hel1631-draft-mode-burst-discard-save.spec.ts.

import { fireEvent, screen, within } from "@testing-library/react";
import type { SourceSample } from "../../sources/types/dataSource";
import type { Toast } from "../../toasts/state/toastsSlice";
import { makeSpineStore } from "../ui/pipelineSpineTestKit";

export const DURATIONS = [100, 150, 180, 200, 250, 300];
export const SAMPLE: SourceSample = {
  rows: DURATIONS.map((d, i) => ({ date: `2026-09-0${i + 1}`, status: "ok", duration_s: d })),
  capturedAt: "2026-10-19T00:00:00Z",
  sourceRowCount: DURATIONS.length,
  truncated: false,
  live: false,
};

export const axiosError = (status: number, data: unknown) => ({
  isAxiosError: true,
  response: { status, data },
});

export const spine = () => screen.getByLabelText("Steps and outputs");
export const rowTitles = () =>
  Array.from(document.querySelectorAll(".spine-row__title")).map((el) => el.textContent ?? "");
export const rowButton = (n: number, label: string) =>
  within(spine()).getByRole("button", { name: new RegExp(`^Step ${n}: ${label}`) });
export const rowCount = (n: number, label: string) =>
  rowButton(n, label).querySelector(".spine-row__count")?.textContent;

export function editThreshold(value: string) {
  fireEvent.change(screen.getByDisplayValue("180"), { target: { value } });
}

export const toastsOf = (store: ReturnType<typeof makeSpineStore>): Toast[] =>
  (store.getState() as { toasts: { items: Toast[] } }).toasts.items;

export const saveButton = () => screen.getByRole("button", { name: "Save and run" });

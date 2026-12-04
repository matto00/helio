import { screen } from "@testing-library/react";
import { OP_TYPES } from "../state/stepNarrowing";
import type { PipelineRoot } from "../types/pipelineStep";
import type { Step } from "../types/step";

export const op = (id: string) => OP_TYPES.find((o) => o.id === id)!;
export function step(id: string, opId: string, label: string, extra: Partial<Step> = {}): Step {
  return {
    id,
    opType: op(opId),
    label,
    config: {} as Step["config"],
    enabled: true,
    ...extra,
  };
}

export const ROOTS: PipelineRoot[] = [
  { id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" },
  { id: "root-2", dataSourceId: "src-2", dataSourceName: "Shipments" },
];

export const rowOf = (label: string): HTMLElement =>
  screen
    .getByRole("button", { name: new RegExp(`^Step \\d+: ${label}`) })
    .closest("[data-step-row]")!;

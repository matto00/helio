// HandlerCase shape and the shared secondary input of the characterization fixtures (split out of useStepCardState.characterization.fixtures.ts, HEL-1966; moved verbatim).

export interface HandlerCase {
  name: string;
  handler: string;
  args: unknown[];
  /** The exact config handed to `updatePipelineStep` (toStrictEqual: undefined keys are pinned). */
  payload: unknown;
  captures: boolean;
  /** The returned value key that must echo locally, and its expected value. */
  valueKey: string;
  local: unknown;
}

export const SECONDARY = { kind: "source", dataSourceId: "ds-1" };

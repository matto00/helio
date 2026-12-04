import { fireEvent, screen } from "@testing-library/react";
import type { WindowConfigValue } from "../ui/stepConfigs/WindowConfig";
import type { SchemaField } from "../types/pipelineStep";

export const sampleSchema: SchemaField[] = [
  { name: "category", type: "string" },
  { name: "amount", type: "number" },
  { name: "day", type: "integer" },
];

export const sampleColumns = sampleSchema.map((f) => f.name);

export const emptyConfig: WindowConfigValue = {
  partitionBy: [],
  orderBy: [],
  function: "row_number",
  field: "",
  outputColumn: "",
  offset: 1,
  frameSize: null,
  frameUnit: "rows",
};

/** Open the custom Select identified by aria-label and click the option with
 * the given label. Replaces fireEvent.change for our app-styled Select. */
export function chooseSelectOption(comboboxName: string, optionLabel: string) {
  fireEvent.click(screen.getByRole("combobox", { name: comboboxName }));
  fireEvent.click(screen.getByRole("option", { name: optionLabel }));
}

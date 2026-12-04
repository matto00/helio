import type { AggregateConfigValue } from "../ui/stepConfigs/AggregateConfig";
import type { SchemaField } from "../types/pipelineStep";

export const sampleSchema: SchemaField[] = [
  { name: "dept", type: "string" },
  { name: "age", type: "number" },
  { name: "revenue", type: "number" },
];

export const sampleColumns = sampleSchema.map((f) => f.name);

export const emptyConfig: AggregateConfigValue = { groupBy: [], aggregations: [] };

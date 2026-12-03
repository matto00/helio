// PipelineStep — discriminated union over `type` (CS2c-3a wire shape).
//
// Each subtype carries its own typed `config` shape — no JSON.parse /
// JSON.stringify at consumer sites. Use the `type` discriminator to narrow
// before accessing config fields. Extracted from `./models.ts` so the panel
// + pipeline-step ADTs each live in their own file.
//
// HEL-1966: split by concern into `pipelineStepConfigs.ts` (config interfaces), `pipelineStepUnion.ts`
// (the step union), `pipelineStepAnalyze.ts` (analyze steps) and `pipelineStepWire.ts` (wire shapes);
// this file re-exports all of them, so every importer keeps this path.

export * from "./pipelineStepConfigs";
export * from "./pipelineStepUnion";
export * from "./pipelineStepAnalyze";
export * from "./pipelineStepWire";

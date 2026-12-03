#!/usr/bin/env node
// Verifies that JSON Schemas in `schemas/` agree with the matching
// case classes in backend/.../JsonProtocols.scala (aggregator) and every
// per-domain trait under backend/.../api/protocols/. Exits non-zero on drift.
// The checks live in scripts/check-schema-drift/; this entry runs them in order.

import { checkAssistantToolParity } from "./check-schema-drift/assistant-parity.mjs";
import { checkSchemaFiles, collectCaseClasses } from "./check-schema-drift/case-classes.mjs";
import { checkPanelTypes } from "./check-schema-drift/panel-types.mjs";

const { sources, classes } = collectCaseClasses();

const errors = [];
const checked = [];

const allDiscoveredFiles = checkSchemaFiles(classes, errors, checked);

const { panelTypeChecked, detectedPanelKindEnums } = checkPanelTypes(errors, allDiscoveredFiles);

const assistantToolSurfacesChecked = checkAssistantToolParity(errors);

if (errors.length) {
  console.error("Schema/JsonProtocols drift detected:\n");
  for (const e of errors) console.error(e + "\n");
  console.error(
    "Update either the schema in schemas/ or the case class under backend/.../api/protocols/ so they agree.\n" +
      "For panel-type enum mismatches, widen the diverging surface to match the backend canonical set " +
      "(PanelType.fromString / DataPanelKinds).\n" +
      "For AssistantProposalToolSchemas.scala mismatches, update the tool's hand-rolled JsObject " +
      "schema (or the schemas/ JSON Schema it mirrors) so they agree.",
  );
  process.exit(1);
}

console.log(
  `schemas in sync with JsonProtocols (${checked.length} checked across ${sources.length} protocol files)`,
);
console.log(
  `panel-type enums in sync with backend canonical sets (${panelTypeChecked} surfaces checked)`,
);
console.log(
  `panel-kind enum coverage: ${detectedPanelKindEnums.length} schema enums/const groups detected, each checked or exempted`,
);
console.log(
  `AssistantProposalToolSchemas.scala in sync with schemas/ (${assistantToolSurfacesChecked} surfaces checked)`,
);

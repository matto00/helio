// AssistantProposalToolSchemas <-> tool-schema JSON Schema parity (moved from the entry; the
// top-level statements became one function that runs them in the original order).
import { readFileSync } from "node:fs";
import { join } from "node:path";

import { createAssistantScala } from "./assistant-scala.mjs";
import { schemasDir } from "./paths.mjs";

// --- AssistantProposalToolSchemas <-> tool-schema JSON Schema parity (HEL-928) ---
// AssistantProposalToolSchemas.scala hand-rolls `JsObject` trees for each `propose_*`
// ClaudeTool's `inputSchema` rather than declaring `case class`es, so the case-class scanner
// above structurally cannot see it — this file drifted from the JSON Schemas it's meant to
// mirror with nothing catching it (this whole gap is exactly what HEL-928 found: the checked-
// surface list here is a hardcoded array, not something a new tool-schema file registers itself
// into, so it's silently invisible to this gate until someone remembers to add it — the same way
// AssistantProposalToolSchemas.scala itself was). This section walks the same hand-rolled
// `JsObject(...)` literals with a paren-balanced parser and diffs their property/enum sets
// against the corresponding schemas/**/*.schema.json files (following $ref within a file's own
// $defs).
//
// HEL-928 audit of every other `.scala` file defining a `ClaudeTool` (`grep -rl "ClaudeTool(" `
// `backend/src/main/scala`): `WorkspaceAssistantTools.scala` (`find`/`get_resource`) uses a
// `ResourceTypeEnum` sourced from the internal `WorkspaceResourceType` domain enum, not from any
// `schemas/**/*.schema.json` file — there's no JSON Schema counterpart for those two tools to
// mirror, so this parity technique doesn't apply to it. Left unchecked here for that reason, not
// an oversight; `ClaudeModels.scala` only declares the `ClaudeTool` case class itself, no tool
// instances.
export function checkAssistantToolParity(errors) {
  const { scalaSchemaPropertyNames, scalaSchemaEnumValues } = createAssistantScala();
  // Resolve a schema file's own top-level properties, or a `$defs.<Name>` fragment's properties,
  // within the SAME file (no cross-file $ref following needed for this parity check).
  function jsonSchemaPropertyNames(schemaFile, defName) {
    const schema = JSON.parse(readFileSync(join(schemasDir, schemaFile), "utf8"));
    const node = defName ? schema.$defs?.[defName] : schema;
    if (!node) throw new Error(`${schemaFile}: no $defs.${defName} found`);
    return new Set(Object.keys(node.properties ?? {}));
  }

  function jsonSchemaEnumValues(schemaFile, defName, field) {
    const schema = JSON.parse(readFileSync(join(schemasDir, schemaFile), "utf8"));
    const node = defName ? schema.$defs?.[defName] : schema;
    const enumArr = node?.properties?.[field]?.enum;
    if (!Array.isArray(enumArr))
      throw new Error(`${schemaFile}: $defs.${defName ?? ""}.properties.${field}.enum missing`);
    return new Set(enumArr);
  }

  // { label, scala: [scalaVal, field?], json: [schemaFile, defName?, field?] }
  // field present on both sides => compare enum values instead of property-name sets.
  const assistantToolParitySurfaces = [
    {
      label: "propose_dashboard: DashboardProposalSchema <-> dashboard-proposal.schema.json",
      scala: scalaSchemaPropertyNames("DashboardProposalSchema"),
      json: jsonSchemaPropertyNames("dashboards/dashboard-proposal.schema.json"),
    },
    {
      label: "ProposalPanelSchema <-> dashboard-proposal.schema.json $defs.ProposalPanel",
      scala: scalaSchemaPropertyNames("ProposalPanelSchema"),
      json: jsonSchemaPropertyNames("dashboards/dashboard-proposal.schema.json", "ProposalPanel"),
    },
    {
      label: "ProposalPanelSchema.type enum <-> $defs.ProposalPanel.properties.type.enum",
      scala: scalaSchemaEnumValues("ProposalPanelSchema", "type"),
      json: jsonSchemaEnumValues(
        "dashboards/dashboard-proposal.schema.json",
        "ProposalPanel",
        "type",
      ),
    },
    {
      label: "propose_pipeline: PipelineProposalSchema <-> pipeline-proposal.schema.json",
      scala: scalaSchemaPropertyNames("PipelineProposalSchema"),
      json: jsonSchemaPropertyNames("pipelines/pipeline-proposal.schema.json"),
    },
    {
      label:
        "PipelineProposalSourceSchema <-> pipeline-proposal.schema.json $defs.PipelineProposalSource",
      scala: scalaSchemaPropertyNames("PipelineProposalSourceSchema"),
      json: jsonSchemaPropertyNames(
        "pipelines/pipeline-proposal.schema.json",
        "PipelineProposalSource",
      ),
    },
    {
      label:
        "PipelineProposalSourceSchema.type enum <-> $defs.PipelineProposalSource.properties.type.enum",
      scala: scalaSchemaEnumValues("PipelineProposalSourceSchema", "type"),
      json: jsonSchemaEnumValues(
        "pipelines/pipeline-proposal.schema.json",
        "PipelineProposalSource",
        "type",
      ),
    },
    {
      label:
        "PipelineProposalStepSchema <-> create-pipeline-transactional-step-request.schema.json",
      scala: scalaSchemaPropertyNames("PipelineProposalStepSchema"),
      json: jsonSchemaPropertyNames(
        "pipelines/create-pipeline-transactional-step-request.schema.json",
      ),
    },
    {
      label:
        "PipelineProposalOutputSchema <-> create-pipeline-transactional-output-request.schema.json",
      scala: scalaSchemaPropertyNames("PipelineProposalOutputSchema"),
      json: jsonSchemaPropertyNames(
        "pipelines/create-pipeline-transactional-output-request.schema.json",
      ),
    },
    {
      label:
        "PipelineProposalOutputSchema.kind enum <-> create-pipeline-transactional-output-request.schema.json properties.kind.enum",
      scala: scalaSchemaEnumValues("PipelineProposalOutputSchema", "kind"),
      json: new Set(
        JSON.parse(
          readFileSync(
            join(schemasDir, "pipelines/create-pipeline-transactional-output-request.schema.json"),
            "utf8",
          ),
        ).properties.kind.enum,
      ),
    },
    {
      label: "propose_combined: CombinedProposalSchema <-> combined-proposal.schema.json",
      scala: scalaSchemaPropertyNames("CombinedProposalSchema"),
      json: jsonSchemaPropertyNames("authoring/combined-proposal.schema.json"),
    },
    {
      label: "propose_patch_set: PatchSetSchema <-> patch-set.schema.json",
      scala: scalaSchemaPropertyNames("PatchSetSchema"),
      json: jsonSchemaPropertyNames("patch-sets/patch-set.schema.json"),
    },
    {
      label: "EditSchema <-> patch-set.schema.json $defs.Edit",
      scala: scalaSchemaPropertyNames("EditSchema"),
      json: jsonSchemaPropertyNames("patch-sets/patch-set.schema.json", "Edit"),
    },
    {
      label: "EditTargetSchema <-> patch-set.schema.json $defs.EditTarget",
      scala: scalaSchemaPropertyNames("EditTargetSchema"),
      json: jsonSchemaPropertyNames("patch-sets/patch-set.schema.json", "EditTarget"),
    },
    {
      label: "EditTargetSchema.kind enum <-> $defs.EditTarget.properties.kind.enum",
      scala: scalaSchemaEnumValues("EditTargetSchema", "kind"),
      json: jsonSchemaEnumValues("patch-sets/patch-set.schema.json", "EditTarget", "kind"),
    },
  ];

  // HEL-928 turned this parity check on for the first time and it immediately found two REAL
  // pre-existing drifts (verified by direct reading of both sides, not a checker false positive):
  // PipelineProposalStepSchema is missing the optional `enabled` field, and EditTargetSchema's
  // `kind` enum is missing `"output"`. HEL-928's author was scoped to this script only and barred
  // from editing backend Scala (parallel work was in flight on Output routes/services), so these
  // are narrowly allowed here — by exact surface label + exact missing value, not a blanket
  // skip — rather than fixed in place. (Those two entries have since been removed; the map was
  // empty before HEL-1740.)
  //
  // Known, ticketed drift allowances by exact surface label + exact value (none today: HEL-1779 removed the `insight` entry when the
  // assistant proposal tool began offering it). An allowance that matches nothing is itself an error below, so delete it once fixed.
  const KNOWN_PRE_EXISTING_DRIFT = new Map();

  // An allowance must match a live drift: every allowed value must be in the JSON Schema and absent from Scala.
  for (const [allowedLabel, { missingInScala }] of KNOWN_PRE_EXISTING_DRIFT) {
    const surface = assistantToolParitySurfaces.find((x) => x.label === allowedLabel);
    if (!surface) {
      errors.push(`KNOWN_PRE_EXISTING_DRIFT names an unknown surface: ${allowedLabel}`);
      continue;
    }
    for (const value of missingInScala) {
      if (!surface.json.has(value) || surface.scala.has(value))
        errors.push(
          `${allowedLabel}:\n  stale KNOWN_PRE_EXISTING_DRIFT allowance for "${value}" (it no longer drifts); delete the entry`,
        );
    }
  }

  let assistantToolSurfacesChecked = 0;
  for (const { label, scala, json } of assistantToolParitySurfaces) {
    const allowed = KNOWN_PRE_EXISTING_DRIFT.get(label)?.missingInScala ?? new Set();
    const missingInScala = [...json].filter((p) => !scala.has(p) && !allowed.has(p));
    const missingInJson = [...scala].filter((p) => !json.has(p));
    if (missingInScala.length || missingInJson.length) {
      const parts = [`${label}:`];
      if (missingInScala.length)
        parts.push(
          `  in JSON Schema, missing from AssistantProposalToolSchemas.scala: ${missingInScala.join(", ")}`,
        );
      if (missingInJson.length)
        parts.push(
          `  in AssistantProposalToolSchemas.scala, missing from JSON Schema: ${missingInJson.join(", ")}`,
        );
      errors.push(parts.join("\n"));
    } else {
      assistantToolSurfacesChecked += 1;
    }
  }
  return assistantToolSurfacesChecked;
}

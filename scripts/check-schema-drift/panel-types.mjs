// Panel-type enum parity guard and panel-kind enum coverage (moved from the entry; the top-level
// statements became one function that runs them in the original order).
import { readFileSync } from "node:fs";
import { join } from "node:path";

import {
  AGENT_SURFACE_EXCLUSIONS,
  deriveAgentFacingPanelTypes,
  parseKindSet,
  validateExclusions,
  validateWireExpressibility,
} from "../lib/agentFacingPanelTypes.mjs";
import {
  PANEL_KIND_ENUM_EXEMPTIONS,
  findPanelKindConstGroups,
  findPanelKindEnums,
  validatePanelKindEnumCoverage,
} from "../lib/panelKindEnumCoverage.mjs";
import {
  compareSets,
  extractBetween,
  extractQuoted,
  getConstGroupAt,
  getEnumAt,
} from "./parse.mjs";
import {
  helioMcpProposalTs,
  helioMcpProposalValidationTs,
  modelScala,
  proposalReviewTsx,
  proposalServiceScala,
  schemasDir,
} from "./paths.mjs";

// --- Panel-type enum parity guard (HEL-310) ---
// The canonical panel-type set lives in PanelType.fromString (model.scala) and
// the canonical *data*-panel set lives in DataPanelKinds (DashboardProposalService.scala).
// Every surface below that separately enumerates panel types must match one of
// those two canonical sets exactly, or a new/removed panel type can silently
// drift out of sync (as happened across HEL-247/HEL-305/HEL-315).
export function checkPanelTypes(errors, allDiscoveredFiles) {
  const modelSrc = readFileSync(modelScala, "utf8");
  const fromStringBody = extractBetween(
    modelSrc,
    "def fromString(s: String)",
    "def asString(t: PanelType)",
    modelScala,
  );
  // Match `case "x" => Right(...)` arms only — excludes the `case other => Left(...)` fallback.
  const canonicalPanelTypes = [
    ...fromStringBody.matchAll(/case\s+"([a-zA-Z0-9]+)"\s*=>\s*Right/g),
  ].map((m) => m[1]);
  // HEL-904 task 3.6: PanelType collapsed from 10 to the final 5-value set
  // (output|text|markdown|image|divider) — this guard's threshold moved from
  // `< 8` to `< 5` in the SAME commit as the collapse, so it still catches a
  // genuinely broken/reformatted `fromString` parse without falsely failing on
  // the ticket's own intended end state.
  if (canonicalPanelTypes.length < 5) {
    console.error(
      `Canonical panel-type parse from ${modelScala} yielded only ${canonicalPanelTypes.length} types ` +
        `(expected >= 5) — PanelType.fromString may have been reformatted; update the parser in this script.`,
    );
    process.exit(1);
  }

  // Agent-facing surfaces (HEL-249/HEL-315/HEL-316/HEL-1148) are compared against a set DERIVED from
  // "can the proposal wire express the kind's required binding" (scripts/lib/agentFacingPanelTypes.mjs):
  // every canonical kind except those in the explicit, reasoned exclusion table. There is no
  // kind-specific carve-out here; the validations that keep that table honest run below.
  const proposalServiceSrc = readFileSync(proposalServiceScala, "utf8");
  const canonicalDataPanelKinds = parseKindSet(
    proposalServiceSrc,
    "DataPanelKinds",
    proposalServiceScala,
  );
  // HEL-1148: kinds that bind to a dataset SOURCE (flat dataSourceId) instead of an Output.
  const canonicalSourceBoundKinds = parseKindSet(
    proposalServiceSrc,
    "SourceBoundKinds",
    proposalServiceScala,
  );
  const agentFacingPanelTypes = deriveAgentFacingPanelTypes(
    canonicalPanelTypes,
    AGENT_SURFACE_EXCLUSIONS,
  );
  // kind -> the wire field its binding needs.
  const bindingFieldByKind = {
    ...Object.fromEntries(canonicalDataPanelKinds.map((k) => [k, "outputId"])),
    ...Object.fromEntries(canonicalSourceBoundKinds.map((k) => [k, "dataSourceId"])),
  };

  // HEL-1412: each schemas/ surface records schemaFile + enumPath so the panel-kind enum coverage
  // check below knows which schema enums are parity-checked here.
  function schemaEnumSurface(schemaFile, enumPath, canonical) {
    return {
      label: `schemas/${schemaFile} ${enumPath.join(".")}`,
      canonical,
      schemaFile,
      enumPath,
      actual: getEnumAt(
        JSON.parse(readFileSync(join(schemasDir, schemaFile), "utf8")),
        enumPath,
        schemaFile,
      ),
    };
  }

  // HEL-1467: same as schemaEnumSurface, for a panel kind carried as a per-branch `const` under
  // oneOf/allOf (enumPath is the wildcard path findPanelKindConstGroups reports).
  function schemaConstGroupSurface(schemaFile, groupPath, canonical) {
    return {
      label: `schemas/${schemaFile} ${groupPath.join(".")}`,
      canonical,
      schemaFile,
      enumPath: groupPath,
      actual: getConstGroupAt(
        JSON.parse(readFileSync(join(schemasDir, schemaFile), "utf8")),
        groupPath,
        schemaFile,
      ),
    };
  }

  const panelTypeSurfaces = [
    schemaEnumSurface(
      "panels/create-panel-request.schema.json",
      ["properties", "type", "enum"],
      canonicalPanelTypes,
    ),
    schemaEnumSurface(
      "panels/panel.schema.json",
      ["properties", "type", "enum"],
      canonicalPanelTypes,
    ),
    schemaEnumSurface(
      "panels/update-panels-batch-request.schema.json",
      ["properties", "panels", "items", "properties", "type", "enum"],
      canonicalPanelTypes,
    ),
    // HEL-1412 / HEL-1149: this enum sat outside every checked surface; HEL-1083 found it by hand.
    schemaEnumSurface(
      "panels/create-panels-batch-request.schema.json",
      ["properties", "panels", "items", "properties", "type", "enum"],
      canonicalPanelTypes,
    ),
    schemaEnumSurface(
      "dashboards/dashboard-proposal.schema.json",
      ["$defs", "ProposalPanel", "properties", "type", "enum"],
      agentFacingPanelTypes,
    ),
    schemaConstGroupSurface(
      "panels/panel.schema.json",
      ["oneOf", "*", "properties", "type", "const"],
      canonicalPanelTypes,
    ),
    schemaConstGroupSurface(
      "panels/create-panel-request.schema.json",
      ["allOf", "*", "if", "properties", "type", "const"],
      canonicalPanelTypes,
    ),
  ];

  const helioMcpProposalSrc = readFileSync(helioMcpProposalTs, "utf8");
  const panelTypesBody = extractBetween(
    helioMcpProposalSrc,
    "const PANEL_TYPES = [",
    "] as const;",
    helioMcpProposalTs,
  );
  panelTypeSurfaces.push({
    label: "helio-mcp/src/tools/proposal.ts PANEL_TYPES",
    canonical: agentFacingPanelTypes,
    actual: extractQuoted(panelTypesBody),
  });

  const dataPanelTypeSurfaces = [
    {
      label: "helio-mcp/src/tools/proposalValidation.ts DATA_PANEL_TYPES",
      canonical: canonicalDataPanelKinds,
      actual: extractQuoted(
        extractBetween(
          readFileSync(helioMcpProposalValidationTs, "utf8"),
          "const DATA_PANEL_TYPES = new Set([",
          "])",
          helioMcpProposalValidationTs,
        ),
      ),
    },
    {
      label: "helio-mcp/src/tools/proposalValidation.ts SOURCE_BOUND_PANEL_TYPES",
      canonical: canonicalSourceBoundKinds,
      actual: extractQuoted(
        extractBetween(
          readFileSync(helioMcpProposalValidationTs, "utf8"),
          "const SOURCE_BOUND_PANEL_TYPES = new Set([",
          "])",
          helioMcpProposalValidationTs,
        ),
      ),
    },
    {
      label: "frontend/.../ProposalReviewBody.tsx DATA_PANEL_TYPES",
      canonical: canonicalDataPanelKinds,
      actual: extractQuoted(
        extractBetween(
          readFileSync(proposalReviewTsx, "utf8"),
          "const DATA_PANEL_TYPES = new Set([",
          "])",
          proposalReviewTsx,
        ),
      ),
    },
  ];

  // HEL-1148: the exclusion table must be sound, and every bound agent-facing kind's required binding
  // field must exist on the proposal JSON schema's ProposalPanel and on the MCP zod panelSchema.
  errors.push(
    ...validateExclusions({
      canonicalKinds: canonicalPanelTypes,
      exclusions: AGENT_SURFACE_EXCLUSIONS,
      bindings: bindingFieldByKind,
    }),
  );
  const proposalSchemaProps = new Set(
    Object.keys(
      JSON.parse(
        readFileSync(join(schemasDir, "dashboards/dashboard-proposal.schema.json"), "utf8"),
      ).$defs.ProposalPanel.properties,
    ),
  );
  const mcpPanelSchemaBody = extractBetween(
    helioMcpProposalSrc,
    "export const panelSchema = z.object({",
    "\n});",
    helioMcpProposalTs,
  );
  const mcpPanelSchemaProps = new Set(
    [...mcpPanelSchemaBody.matchAll(/^ {2}(\w+):/gm)].map((m) => m[1]),
  );
  errors.push(
    ...validateWireExpressibility({
      bindings: Object.fromEntries(
        Object.entries(bindingFieldByKind).filter(([kind]) => agentFacingPanelTypes.includes(kind)),
      ),
      surfaces: [
        {
          label: "schemas/dashboards/dashboard-proposal.schema.json ProposalPanel.properties",
          fields: proposalSchemaProps,
        },
        { label: "helio-mcp/src/tools/proposal.ts panelSchema", fields: mcpPanelSchemaProps },
      ],
    }),
  );

  let panelTypeChecked = 0;
  for (const { label, canonical, actual } of [...panelTypeSurfaces, ...dataPanelTypeSurfaces]) {
    const mismatch = compareSets(actual, canonical, label);
    if (mismatch) errors.push(mismatch);
    else panelTypeChecked += 1;
  }

  // --- Panel-kind enum coverage (HEL-1412 / HEL-1149) ---
  // The parity loop above only sees the enums listed in panelTypeSurfaces. Find every enum under
  // schemas/ that holds panel kinds and require each to be a checked surface or an explicit,
  // reasoned exemption (scripts/lib/panelKindEnumCoverage.mjs), so the list cannot silently miss one.
  // HEL-1467: also detects panel kinds carried as per-branch `const`s under oneOf/anyOf/allOf.
  const detectedPanelKindEnums = allDiscoveredFiles
    .filter((file) => file.endsWith(".json"))
    .flatMap((file) => {
      const schema = JSON.parse(readFileSync(join(schemasDir, file), "utf8"));
      return [
        ...findPanelKindEnums(schema, canonicalPanelTypes),
        ...findPanelKindConstGroups(schema, canonicalPanelTypes),
      ].map((path) => ({ file, path }));
    });
  errors.push(
    ...validatePanelKindEnumCoverage({
      detected: detectedPanelKindEnums,
      covered: panelTypeSurfaces
        .filter((s) => s.schemaFile)
        .map((s) => ({ file: s.schemaFile, path: s.enumPath })),
      exemptions: PANEL_KIND_ENUM_EXEMPTIONS,
    }),
  );
  return { panelTypeChecked, detectedPanelKindEnums };
}

// Repo-relative paths shared by the check-schema-drift modules (moved verbatim from the entry; the
// repo root is recomputed one directory deeper so it resolves to the same absolute path).
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

export const repoRoot = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
export const schemasDir = join(repoRoot, "schemas");
export const protocolsAggregator = join(
  repoRoot,
  "backend/src/main/scala/com/helio/api/JsonProtocols.scala",
);
export const protocolsDir = join(repoRoot, "backend/src/main/scala/com/helio/api/protocols");
// HEL-633: domain/model.scala moved to domain/model/model.scala (structural split of the
// domain/ root into model/connectors/engine/util).
export const modelScala = join(
  repoRoot,
  "backend/src/main/scala/com/helio/domain/model/model.scala",
);
// HEL-633: services/DashboardProposalService.scala moved to services/proposals/
// (domain-named subpackage split of services/) — design.md D3.
export const proposalServiceScala = join(
  repoRoot,
  "backend/src/main/scala/com/helio/services/proposals/DashboardProposalService.scala",
);
export const helioMcpProposalTs = join(repoRoot, "helio-mcp/src/tools/proposal.ts");
// HEL-549: DATA_PANEL_TYPES moved out of proposal.ts into its own module so a
// unit test can import the (zod-free) warning-computation logic without
// pulling proposal.ts's `server.registerTool(...)` calls into the compile
// graph — see proposalValidation.ts's docstring.
export const helioMcpProposalValidationTs = join(
  repoRoot,
  "helio-mcp/src/tools/proposalValidation.ts",
);
export const proposalReviewTsx = join(
  repoRoot,
  // HEL-2043: the review's content (and its `DATA_PANEL_TYPES`) moved into the body component.
  "frontend/src/features/dashboards/ui/ProposalReviewBody.tsx",
);
// HEL-1983: the assistant tool schemas are split across every `AssistantProposal*.scala` file of this package
// (the trait plus its `AssistantProposal*Schemas` helper objects); readers scan the whole set.
export const assistantToolSchemasDir = join(
  repoRoot,
  "backend/src/main/scala/com/helio/api/protocols/assistant",
);
export const assistantToolSchemasFilePattern = /^AssistantProposal.*\.scala$/;

// HEL-2042 -- fixtures for the proposal-review-summary spec. No model call: the assistant's conversation read is a stub
// holding one `propose_*` tool call (so the REAL "Review proposal" handoff renders), and every id the proposals bind is
// THIS run's real seeded id, so the review pages name them against the real backend.
import type { APIRequestContext } from "@playwright/test";

import { api } from "./hel1746-ask-ui";

export type Kind = "dashboard" | "pipeline" | "combined" | "patch";

export const KINDS: readonly Kind[] = ["dashboard", "pipeline", "combined", "patch"];

export const MAPPING_TEXT = "HEL2042-INERT-MAPPING-TEXT";

/** One more static source, so the pipeline proposal's "existing source" root is a real, nameable source. */
export async function seedSource(request: APIRequestContext, label: string) {
  const sourceName = `HEL-2042 feed ${label}`;
  const source = await api<{ id: string }>(
    request,
    "post",
    "/api/data-sources",
    {
      name: sourceName,
      type: "static",
      columns: [
        { name: "region", type: "string" },
        { name: "amount", type: "integer" },
      ],
      rows: [["east", 500]],
    },
    201,
  );
  return { sourceId: source.id, sourceName };
}

type Block =
  | { blockType: "text"; text: string }
  | { blockType: "tool_use"; id: string; name: string; input: unknown }
  | { blockType: "tool_result"; toolUseId: string; content: string; isError: boolean };

export interface Turn {
  role: "user" | "assistant";
  content: Block[];
}

const TOOL: Record<Kind, string> = {
  dashboard: "propose_dashboard",
  pipeline: "propose_pipeline",
  combined: "propose_combined",
  patch: "propose_patch_set",
};

/** A transcript whose latest successful proposal is `input` for the tool of `kind`. */
export function proposalTranscript(kind: Kind, input: unknown): Turn[] {
  const id = `toolu_hel2042_${kind}`;
  return [
    { role: "user", content: [{ blockType: "text", text: "Propose a change" }] },
    {
      role: "assistant",
      content: [{ blockType: "tool_use", id, name: TOOL[kind], input }],
    },
    {
      role: "user",
      content: [{ blockType: "tool_result", toolUseId: id, content: "{}", isError: false }],
    },
    { role: "assistant", content: [{ blockType: "text", text: "Here is the proposal." }] },
  ];
}

interface Ids {
  outputId: string;
  panelId: string;
  sourceId: string;
}

/** The proposal body of `kind`, built from this run's real ids. */
export function proposalFor(kind: Kind, ids: Ids): unknown {
  const dashboard = {
    dashboardName: "HEL-2042 board",
    panels: [
      {
        title: "Orders overview",
        type: "output",
        outputId: ids.outputId,
        fieldMapping: { value: MAPPING_TEXT },
        layout: { x: 0, y: 0, w: 6, h: 4 },
      },
      { title: "Notes", type: "text", content: "Reviewed by a person" },
    ],
  };
  const pipeline = {
    pipelineName: "HEL-2042 pipeline",
    roots: [{ sourceId: ids.sourceId }],
    steps: [
      {
        clientId: "s1",
        type: "filter",
        config: {
          combinator: "and",
          conditions: [{ field: "amount", operator: ">=", value: "100" }],
        },
      },
    ],
    outputs: [{ kind: "table", name: "Big orders", nodeStepClientId: "s1" }],
  };
  if (kind === "dashboard") return dashboard;
  if (kind === "pipeline") return pipeline;
  if (kind === "combined") {
    return {
      pipeline,
      dashboard: {
        ...dashboard,
        panels: [
          dashboard.panels[0],
          { title: "Own output", type: "output", outputId: "$pipelineOutput" },
        ],
      },
    };
  }
  return {
    summary: "Rename the panel",
    edits: [
      {
        target: { kind: "panel", id: ids.panelId },
        op: "update",
        patch: { title: "Orders (HEL-2042 review)" },
      },
    ],
  };
}

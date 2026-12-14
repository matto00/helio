// HEL-2041 D2 -- one plain sentence per assistant tool step ("Searched dashboards for "revenue" and found 3 matches"),
// built from the tool input and result with names looked up in a `NameIndex`. Never an id, never SQL connection details.
import {
  entriesFromToolResult,
  createNameIndex,
  kindFromWire,
  kindNoun,
  looksLikeId,
  mergeNameIndexes,
  namedPhrase,
  resourceLabel,
  scrubIdTokens,
  typePhrase,
  type NameIndex,
  type ResourceKind,
} from "../../shared/resourceNames";
import type { ClaudeWebSearchResultBlockDto } from "./types";

export type StepStatus = "done" | "failed" | "cutShort";

/** The part of a result this module reads: a `tool_result`'s content and error flag (a web search result is adapted). */
export interface ToolStepResult {
  content: string;
  isError: boolean;
}

export interface ToolStepDescription {
  sentence: string;
  status: StepStatus;
}

const MAX_QUERY = 60;

type Rec = Record<string, unknown>;
const rec = (v: unknown): Rec | null =>
  v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Rec) : null;
const str = (v: unknown): string | undefined => (typeof v === "string" && v !== "" ? v : undefined);

/** A `web_search_tool_result` block as a step result: a list of hits is a success, anything else (an error object) fails. */
export function webSearchStepResult(block: ClaudeWebSearchResultBlockDto): ToolStepResult {
  return { content: JSON.stringify(block.result ?? null), isError: !Array.isArray(block.result) };
}

function parse(content: string): unknown {
  try {
    return JSON.parse(content) as unknown;
  } catch {
    return undefined;
  }
}

function quoted(raw: unknown, index: NameIndex): string | undefined {
  const text = str(raw);
  if (text === undefined) return undefined;
  const clean = scrubIdTokens(text, index);
  if (clean === "") return undefined;
  const cut = clean.length > MAX_QUERY ? `${clean.slice(0, MAX_QUERY).trimEnd()}…` : clean;
  return `"${cut}"`;
}

function joinWords(words: string[]): string {
  if (words.length <= 1) return words.join("");
  return `${words.slice(0, -1).join(", ")} and ${words[words.length - 1]}`;
}

const plural = (n: number, one: string, many: string) => (n === 1 ? `${n} ${one}` : `${n} ${many}`);
const countOf = (v: unknown): number | undefined => (Array.isArray(v) ? v.length : undefined);

/** What one tool contributes: the verb forms, the object, and what follows once it succeeded. */
interface Parts {
  past: string;
  base: string;
  object: string;
  doneObject?: string;
  tail?: string;
}

function findParts(input: Rec | null, parsed: unknown, index: NameIndex): Parts {
  const kinds = (Array.isArray(input?.resourceTypes) ? input.resourceTypes : [])
    .map(kindFromWire)
    .filter((k): k is ResourceKind => k !== undefined);
  const types = kinds.length > 0 ? `${joinWords(kinds.map((k) => `${kindNoun(k)}s`))} ` : "";
  const q = quoted(input?.query, index);
  const object = q === undefined ? `${types}in the workspace`.trim() : `${types}for ${q}`;
  const n = countOf(parsed);
  const found = n === undefined ? "" : n === 0 ? "no matches" : plural(n, "match", "matches");
  return { past: "Searched", base: "search", object, tail: found ? ` and found ${found}` : "" };
}

function getResourceParts(input: Rec | null, index: NameIndex): Parts {
  const id = str(input?.id);
  const kind = kindFromWire(input?.type) ?? (id === undefined ? undefined : index.get(id)?.kind);
  const object = kind === undefined ? "a resource" : resourceLabel({ kind, id: id ?? "" }, index);
  return { past: "Looked up", base: "look up", object };
}

function testConnectionParts(input: Rec | null, parsed: unknown, index: NameIndex): Parts {
  const type = str(input?.type) ?? "";
  const connectorId = str(rec(input?.config)?.connectorId);
  const connector = connectorId === undefined ? undefined : index.get(connectorId);
  let object = "a connection";
  if (/sql/i.test(type)) object = "a SQL database connection";
  else if (/rest/i.test(type)) {
    object =
      connector?.kind === "connector" && connector.name !== undefined
        ? `the connection to ${resourceLabel({ kind: "connector", id: connectorId ?? "" }, index)}`
        : "a REST API connection";
  }
  const ok = rec(parsed)?.ok;
  const tail = typeof ok === "boolean" ? (ok ? ": it works" : ": it failed") : "";
  return { past: "Tested", base: "test", object, tail };
}

function dashboardPhrase(name: unknown, index: NameIndex): string {
  const clean = str(name) === undefined ? "" : scrubIdTokens(String(name), index);
  return clean === "" ? "a dashboard" : namedPhrase(clean, "dashboard");
}

function proposalParts(tool: string, parsed: unknown, index: NameIndex): Parts {
  const body = rec(parsed);
  const dashboard = tool === "propose_combined" ? rec(body?.dashboard) : body;
  const panels = countOf(dashboard?.panels);
  const withPanels = panels === undefined ? "" : ` with ${plural(panels, "panel", "panels")}`;
  if (tool === "propose_dashboard") {
    return {
      past: "Drafted",
      base: "draft",
      object: `a proposal for ${dashboardPhrase(dashboard?.dashboardName, index)}`,
      tail: withPanels,
    };
  }
  if (tool === "propose_combined") {
    return {
      past: "Drafted",
      base: "draft",
      object: `a proposal for a pipeline and ${dashboardPhrase(dashboard?.dashboardName, index)}`,
      tail: withPanels,
    };
  }
  const steps = countOf(body?.steps);
  const outputs = countOf(body?.outputs);
  const bits = [
    steps === undefined ? "" : plural(steps, "step", "steps"),
    outputs === undefined ? "" : plural(outputs, "Output", "Outputs"),
  ].filter((b) => b !== "");
  const name =
    str(body?.pipelineName) === undefined ? "" : scrubIdTokens(String(body?.pipelineName), index);
  return {
    past: "Drafted",
    base: "draft",
    object: name === "" ? "a pipeline proposal" : `a proposal for ${namedPhrase(name, "pipeline")}`,
    tail: bits.length > 0 ? ` with ${bits.join(" and ")}` : "",
  };
}

function patchSetParts(input: Rec | null, parsed: unknown, index: NameIndex): Parts {
  const edits = Array.isArray(input?.edits) ? input.edits : [];
  const total = edits.length > 0 ? edits.length : (countOf(rec(parsed)?.edits) ?? 0);
  const named: string[] = [];
  const unnamed = new Map<ResourceKind, number>();
  for (const edit of edits) {
    const target = rec(rec(edit)?.target);
    const id = str(target?.id);
    const known = id === undefined ? undefined : index.get(id);
    const kind = kindFromWire(target?.kind) ?? known?.kind;
    if (kind === undefined) continue;
    if (known?.name !== undefined) {
      const label = resourceLabel({ kind, id: id ?? "" }, index);
      if (!named.includes(label)) named.push(label);
    } else unnamed.set(kind, (unnamed.get(kind) ?? 0) + 1);
  }
  const counted = [...unnamed].map(([kind, n]) =>
    n === 1 ? typePhrase(kind) : `${n} ${kindNoun(kind)}s`,
  );
  const targets = joinWords([...named, ...counted]);
  return {
    past: "Drafted",
    base: "draft",
    object: targets === "" ? "a set of edits" : `edits to ${targets}`,
    doneObject:
      total === 0
        ? undefined
        : `${plural(total, "edit", "edits")}${targets === "" ? "" : ` to ${targets}`}`,
  };
}

function webSearchParts(input: Rec | null, index: NameIndex): Parts {
  const q = quoted(input?.query, index);
  return {
    past: "Searched",
    base: "search",
    object: q === undefined ? "the web" : `the web for ${q}`,
  };
}

function unknownParts(name: string): Parts {
  const words = looksLikeId(name)
    ? ""
    : name
        .replace(/[_-]+/g, " ")
        .trim()
        .replace(/\s*\btool$/i, "")
        .trim();
  return { past: "Used", base: "use", object: words === "" ? "a tool" : `the ${words} tool` };
}

/** The sentence and status of one tool step. `result` is `null` when the call was cut short (never executed). The
 *  index should already hold the names the transcript's results revealed; this adds the step's own result too. */
export function describeToolStep(
  toolUse: { name: string; input: unknown },
  result: ToolStepResult | null,
  baseIndex: NameIndex,
): ToolStepDescription {
  const input = rec(toolUse.input);
  const status: StepStatus = result === null ? "cutShort" : result.isError ? "failed" : "done";
  const parsed = result === null || result.isError ? undefined : parse(result.content);
  const index = mergeNameIndexes(
    baseIndex,
    createNameIndex(entriesFromToolResult(toolUse.name, toolUse.input, parsed)),
  );

  let parts: Parts;
  switch (toolUse.name) {
    case "find":
      parts = findParts(input, parsed, index);
      break;
    case "get_resource":
      parts = getResourceParts(input, index);
      break;
    case "test_connection":
      parts = testConnectionParts(input, parsed, index);
      break;
    case "propose_dashboard":
    case "propose_pipeline":
    case "propose_combined":
      parts = proposalParts(toolUse.name, parsed, index);
      break;
    case "propose_patch_set":
      parts = patchSetParts(input, parsed, index);
      break;
    case "web_search":
      parts = webSearchParts(input, index);
      break;
    default:
      parts = unknownParts(toolUse.name);
  }

  if (status === "failed") return { status, sentence: `Couldn't ${parts.base} ${parts.object}` };
  if (status === "cutShort")
    return { status, sentence: `Started to ${parts.base} ${parts.object}` };
  return {
    status,
    sentence: `${parts.past} ${parts.doneObject ?? parts.object}${parts.tail ?? ""}`,
  };
}

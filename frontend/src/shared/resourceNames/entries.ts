// Wire shapes in, `NameEntry` lists out: pure data, no React. Knows what the assistant tools and the proposal and patch-set
// bodies carry, so a reply, a tool step and (HEL-2042) a proposal review can all name objects the same way.
import { kindFromWire, type ResourceKind } from "./kinds";
import type { NameEntry } from "./nameIndex";

type Rec = Record<string, unknown>;

const rec = (v: unknown): Rec | null =>
  v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Rec) : null;
const str = (v: unknown): string | undefined => (typeof v === "string" && v !== "" ? v : undefined);
const list = (v: unknown): Rec[] => (Array.isArray(v) ? v.map(rec).filter((r) => r !== null) : []);

function add(out: NameEntry[], id: unknown, kind: ResourceKind | undefined, name?: unknown) {
  const key = str(id);
  // HEL-2134: a whitespace-only name (a stored blank panel title) counts as absent, like an empty one.
  const label = typeof name === "string" ? name.trim() : name;
  if (key !== undefined && kind !== undefined) out.push({ id: key, kind, name: str(label) });
}

function entriesFromDetail(input: Rec | null, parsed: unknown): NameEntry[] {
  const out: NameEntry[] = [];
  const outer = rec(parsed);
  const detail = rec(outer?.detail) ?? outer;
  if (detail === null) return out;
  const kind = kindFromWire(input?.type) ?? kindFromWire(detail.resourceType);
  add(out, input?.id, kind, detail.name);
  if (str(detail.id) !== str(input?.id)) add(out, detail.id, kind, detail.name);
  for (const panel of list(detail.panels)) {
    add(out, panel.id, "panel", panel.title);
    add(out, panel.outputId, "output");
    add(out, panel.outputPipelineId, "pipeline");
  }
  for (const node of list(detail.nodes)) add(out, node.id, "pipelineStep");
  for (const output of list(detail.outputs)) add(out, output.id, "output", output.name);
  return out;
}

/** Entries from a dashboard proposal echo (`propose_dashboard`, or the dashboard half of a combined one). */
function dashboardEntries(body: Rec): NameEntry[] {
  const out: NameEntry[] = [];
  for (const panel of list(body.panels)) {
    add(out, rec(panel.config)?.outputId ?? panel.outputId, "output");
  }
  return out;
}

/** Entries from a proposal body of one kind; unknown shapes give none. */
export function entriesFromProposal(
  kind: "dashboard" | "pipeline" | "combined",
  body: unknown,
): NameEntry[] {
  const b = rec(body);
  if (b === null) return [];
  if (kind === "dashboard") return dashboardEntries(b);
  if (kind === "combined") {
    const dashboard = rec(b.dashboard);
    return dashboard === null ? [] : dashboardEntries(dashboard);
  }
  return [];
}

const PARENT_KIND: Partial<Record<ResourceKind, ResourceKind>> = {
  output: "pipeline",
  pipelineStep: "pipeline",
};

/** Entries from a patch set: each edit's target (kind and id, and its parent), named by the previewed after/before. */
export function entriesFromPatchSet(input: unknown, preview: unknown): NameEntry[] {
  const out: NameEntry[] = [];
  const targets = list(rec(input)?.edits);
  const previews = list(rec(preview)?.edits);
  targets.forEach((edit, position) => {
    const target = rec(edit.target);
    if (target === null) return;
    const kind = kindFromWire(target.kind);
    const shown =
      previews.find((p) => p.index === position) ??
      (previews.length === targets.length ? previews[position] : undefined);
    const body = rec(shown?.after) ?? rec(shown?.before);
    add(out, target.id, kind, body?.name ?? body?.title);
    add(out, target.parentId, kind === undefined ? undefined : PARENT_KIND[kind]);
    // A panel create takes its dashboard from patch.dashboardId (the patch-set schema rejects a parentId there).
    if (kind === "panel") add(out, rec(edit.patch)?.dashboardId, "dashboard");
  });
  return out;
}

/** Entries an assistant tool call and its parsed result reveal. Unknown tools and malformed results give none. */
export function entriesFromToolResult(
  toolName: string,
  input: unknown,
  parsedResult: unknown,
): NameEntry[] {
  switch (toolName) {
    case "find": {
      const out: NameEntry[] = [];
      if (Array.isArray(parsedResult)) {
        for (const hit of list(parsedResult))
          add(out, hit.id, kindFromWire(hit.resourceType), hit.name);
      }
      return out;
    }
    case "get_resource":
      return entriesFromDetail(rec(input), parsedResult);
    case "propose_dashboard":
      return entriesFromProposal("dashboard", parsedResult);
    case "propose_pipeline":
      return entriesFromProposal("pipeline", parsedResult);
    case "propose_combined":
      return entriesFromProposal("combined", parsedResult);
    case "propose_patch_set":
      return entriesFromPatchSet(input, parsedResult);
    default:
      return [];
  }
}

/**
 * Helpers and the read-only checks of the live verify harness, split from `verify.ts` (HEL-1945). Kept apart because
 * `verify.ts` runs `main()` on import, so nothing may import it. The write-call builders stay in `verify.ts`.
 */

import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { retryingOnRateLimit } from "./rateLimitRetry.js";

/** The actual (structural) resolved type of `Client#callTool` — covers both
 * the plain-content shape and the legacy `toolResult` compatibility shape. */
export type ToolCallResult = Awaited<ReturnType<Client["callTool"]>>;

/** The ONLY place verify calls a tool: waits out a reported rate limit (HEL-1349) —
 *  the HTTP client now fails fast instead of sleeping past the MCP request timeout. */
export function callToolRetrying(
  client: Client,
  params: Parameters<Client["callTool"]>[0],
): Promise<ToolCallResult> {
  return retryingOnRateLimit(() => client.callTool(params));
}

export function section(title: string): void {
  process.stdout.write(`\n${"=".repeat(72)}\n${title}\n${"=".repeat(72)}\n`);
}

/** Narrows `ToolCallResult` to the plain-content shape — the legacy
 * `toolResult` compatibility shape carries neither `content` nor `isError`. */
export function hasContent(
  result: ToolCallResult,
): result is Extract<ToolCallResult, { content: unknown }> {
  return Array.isArray((result as { content?: unknown }).content);
}

/** Pull the first text block out of a tool result. */
export function textOf(result: ToolCallResult): string {
  if (!hasContent(result)) return "";
  const block = result.content.find((c) => c.type === "text");
  return block?.text ?? "";
}

export function parse<T>(result: ToolCallResult): T {
  if (isErrorOf(result)) throw new Error(`tool returned isError: ${textOf(result)}`);
  return JSON.parse(textOf(result)) as T;
}

export function isErrorOf(result: ToolCallResult): boolean {
  return hasContent(result) ? Boolean(result.isError) : false;
}

/** The read-only opening of `runChecks` (every `list_*`/`get_*`/`analyze_*` read tool against the live backend), moved
 *  verbatim from `verify.ts` (HEL-1945). It holds no write call and no `build*Call(`, which stay in `verify.ts`. */
export async function runReadChecks(client: Client): Promise<void> {
  section("tools/list");
  const { tools } = await client.listTools();
  for (const t of tools) process.stdout.write(`  • ${t.name} — ${t.title ?? ""}\n`);

  section("resources/list");
  const { resources } = await client.listResources();
  for (const r of resources) process.stdout.write(`  • ${r.uri} (${r.name})\n`);

  section("list_connector_types");
  const connectors = parse<
    Array<{
      kind: string;
      displayName: string;
      requiredFields: Array<{ name: string; secret: boolean }>;
    }>
  >(await callToolRetrying(client, { name: "list_connector_types", arguments: {} }));
  for (const c of connectors)
    process.stdout.write(
      `  • ${c.displayName} (${c.kind}) requiredFields=${c.requiredFields.map((f) => f.name).join(",")}\n`,
    );

  section("list_data_sources");
  const sources = parse<{
    items: Array<{ id: string; name: string; type: string }>;
    total: number;
  }>(await callToolRetrying(client, { name: "list_data_sources", arguments: {} }));
  process.stdout.write(
    `  total=${sources.total}; ${sources.items.map((s) => `${s.name}[${s.type}]`).join(", ")}\n`,
  );

  section("list_outputs (workspace-wide, evaluator-1 CR2: replaces retired list_data_types)");
  const outputs = parse<{
    items: Array<{ id: string; name: string; pipelineId: string; nodeStepId?: string | null }>;
    total: number;
  }>(await callToolRetrying(client, { name: "list_outputs", arguments: {} }));
  for (const o of outputs.items) {
    // nodeStepId omitted/null on the wire → the pipeline's raw source node.
    const raw = (o.nodeStepId ?? null) === null;
    process.stdout.write(
      `  • ${o.name} (${o.id}) pipeline=${o.pipelineId} ${raw ? "[raw source]" : "[step output]"}\n`,
    );
  }

  section("list_pipelines");
  // HEL-1765: a paged envelope `{items, total, offset, limit, page}`, no longer a bare array.
  const pipelines = parse<{
    items: Array<{ id: string; name: string; lastRunStatus: string | null }>;
  }>(await callToolRetrying(client, { name: "list_pipelines", arguments: {} })).items;
  for (const p of pipelines)
    process.stdout.write(`  • ${p.name} (${p.id}) lastRun=${p.lastRunStatus ?? "none"}\n`);

  const firstPipeline = pipelines[0];
  if (firstPipeline) {
    section(`get_pipeline (${firstPipeline.name}) — summary + steps`);
    process.stdout.write(
      textOf(
        await callToolRetrying(client, {
          name: "get_pipeline",
          arguments: { pipelineId: firstPipeline.id },
        }),
      ) + "\n",
    );

    section(`analyze_pipeline (${firstPipeline.name})`);
    process.stdout.write(
      textOf(
        await callToolRetrying(client, {
          name: "analyze_pipeline",
          arguments: { pipelineId: firstPipeline.id },
        }),
      ) + "\n",
    );

    section(
      `list_outputs (scoped to pipeline ${firstPipeline.name}) — evaluator-1 CR2: setup for get_output_rows`,
    );
    const pipelineOutputs = parse<{ items: Array<{ id: string; name: string }> }>(
      await callToolRetrying(client, {
        name: "list_outputs",
        arguments: { pipelineId: firstPipeline.id },
      }),
    );
    for (const o of pipelineOutputs.items) process.stdout.write(`  • ${o.name} (${o.id})\n`);

    const firstOutput = pipelineOutputs.items[0];
    if (firstOutput) {
      section(`get_output_rows (${firstOutput.name}) — replaces retired get_data_type_rows`);
      process.stdout.write(
        textOf(
          await callToolRetrying(client, {
            name: "get_output_rows",
            arguments: { outputId: firstOutput.id },
          }),
        ) + "\n",
      );
    }
  }

  const firstSource = sources.items[0];
  if (firstSource) {
    section(`list_source_objects (${firstSource.name})`);
    process.stdout.write(
      textOf(
        await callToolRetrying(client, {
          name: "list_source_objects",
          arguments: { sourceId: firstSource.id },
        }),
      ) + "\n",
    );
  }

  section("list_dashboards");
  const dashboards = parse<{ items: Array<{ id: string; name: string }>; total: number }>(
    await callToolRetrying(client, { name: "list_dashboards", arguments: {} }),
  );
  for (const d of dashboards.items) process.stdout.write(`  • ${d.name} (${d.id})\n`);

  const firstDashboard = dashboards.items[0];
  if (firstDashboard) {
    section(`get_dashboard (${firstDashboard.name}) — with panels`);
    process.stdout.write(
      textOf(
        await callToolRetrying(client, {
          name: "get_dashboard",
          arguments: { dashboardId: firstDashboard.id },
        }),
      ) + "\n",
    );
  }
}

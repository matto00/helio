/**
 * `create_sql_data_source` and `add_pipeline_step`.
 *
 * A contiguous run of `registerWriteTools`' registrations, split from `write.ts` (HEL-1945) with
 * bodies and order unchanged; `write.ts` calls this at the run's original position.
 */

import { STEP_TYPES_PREFIX } from "./stepTypeDocs.js";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { addPipelineStepHandler } from "./assertSchemas.js";
import { guarded } from "./writeResult.js";
import { rowCapSchema } from "./restDataSourceSchema.js";
import { withTlsWarning } from "../tlsWarning.js";

export function registerWritePipelineStepTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "create_sql_data_source",
    {
      title: "Create data source (SQL)",
      description:
        "Create a `sql` data source. `query` MUST be a single read-only SELECT — the backend rejects " +
        "DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) anywhere in the text, " +
        "more than one statement (`;`-separated), write or session statements (MERGE, COPY, GRANT, SET, " +
        "...), any INTO clause (`SELECT ... INTO`, `INTO OUTFILE`) and, for a mysql dialect, MySQL " +
        "executable comments (`/*!`, `/*M!`), verbatim, and no " +
        "source is created if rejected. The backend runs the query once at creation time: on success " +
        "the response includes the re-inferred `inferredSchema`; on failure it returns " +
        "`inferredSchema: null` and a fetchError message. The password is redacted server-side and " +
        "never appears in this tool's result. Build a pipeline over the returned source id " +
        "(create_pipeline, with an `outputs[]` entry) to produce a panel-bindable Output. " +
        "TLS (HEL-1864): the connection REQUIRES TLS and verifies the server certificate and host against the server's " +
        'default trusted authorities (`tlsMode` "verify", the default); a server with no TLS or an untrusted certificate ' +
        'is refused with a message naming `tlsMode`. `tlsMode: "insecure"` is the owner-only opt-out (encrypts when offered, ' +
        "never verified): the result then carries `tlsWarning`.",
      inputSchema: {
        name: z.string().min(1),
        dialect: z.string().min(1),
        host: z.string().min(1),
        port: z.number().int(),
        database: z.string().min(1),
        user: z.string().min(1),
        password: z.string(),
        query: z.string().min(1),
        rowCap: rowCapSchema.optional(),
        tlsMode: z.enum(["verify", "insecure"]).optional(),
      },
    },
    ({ name, dialect, host, port, database, user, password, query, rowCap, tlsMode }) =>
      guarded(async () =>
        withTlsWarning(
          await api.createSqlDataSource({
            name,
            dialect,
            host,
            port,
            database,
            user,
            password,
            query,
            rowCap,
            tlsMode,
          }),
        ),
      ),
  );

  // HEL-907 task 3.2: create_pipeline REMOVED from here (no alias) -- rewritten onto the
  // Outputs model in its own file, tools/pipelines.ts (registerPipelineTools), since its shape
  // changed materially (sourceId OR inline source, steps[] with parentStepId, optional
  // outputs[]) rather than a small in-place patch.

  server.registerTool(
    "add_pipeline_step",
    {
      title: "Add pipeline step",
      description:
        STEP_TYPES_PREFIX +
        "Append a transform step to a pipeline. `config` shape is keyed by `type`: call " +
        "describe_step_type({type}) for that type's full contract (keys, allowed values, example). " +
        "Optional parentStepId (HEL-907 task 3.3) " +
        "splices the new step in directly after that EXISTING step id, branching a NEW tail off " +
        "any existing node -- absent extends the trunk (unchanged default). Optional rootId " +
        "(HEL-913 task 9.5, multi-root only) is the alternative anchor: for a PARENTLESS step, " +
        "names WHICH root's trunk to extend -- mutually exclusive with parentStepId (both -> " +
        "400); on a single-root pipeline neither is needed (unambiguous by construction). With " +
        "MORE than one root and neither parentStepId nor rootId given, the backend refuses with " +
        "a named 400 rather than silently picking a root. PLACEMENT (HEL-1069): the default " +
        "placement SPLICES -- the new step becomes the anchor's only child and every existing " +
        "child of the anchor is re-parented under it. Choose explicitly via attachAsTail: " +
        "true = add a new SIBLING lane off parentStepId, nothing moves (requires parentStepId; " +
        "rejected with rootId or no anchor); false = deliberately splice-insert in the middle of a " +
        "chain (existing children move under the new step; the result's reparentedStepIds lists " +
        "them); omitted = safe default -- if the insert would re-parent any existing step it " +
        "fails with an error naming those steps and NOTHING is written, so a second branch off " +
        "the same node can never silently demote the first. An anchor with no children (e.g. the " +
        "last step of a chain) simply appends. rootId with no position appends at THAT root's trunk " +
        "tail (guarded only if the trunk-last step already has children); to append after a " +
        "specific step use parentStepId.",
      inputSchema: {
        pipelineId: z.string().min(1),
        type: z.string().min(1),
        config: z.record(z.string(), z.unknown()).default({}),
        parentStepId: z.string().min(1).optional(),
        rootId: z.string().min(1).optional(),
        attachAsTail: z.boolean().optional(),
      },
    },
    ({ pipelineId, type, config, parentStepId, rootId, attachAsTail }) =>
      guarded(() =>
        addPipelineStepHandler(api, {
          pipelineId,
          type,
          config,
          parentStepId,
          rootId,
          attachAsTail,
        }),
      ),
  );

  // HEL-907 task 3.4: create_pipeline_from_shape REMOVED from here (no alias) -- replaced by
  // add_outputs_from_shape(pipelineId, stepId?, shapeId, params, outputName, outputKind?) in
  // tools/pipelines.ts (registerPipelineTools), which expands a shape onto an EXISTING
  // pipeline node instead of always creating a brand-new pipeline.
}

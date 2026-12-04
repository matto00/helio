import type { Output, OutputKind } from "../../types/output";
import { type OutputActions } from "../../hooks/useOutputImmediateActions";
import { buildOutputConfig } from "./buildOutputConfig";
import { buildBaselineConfig, buildConfigPatch } from "./configPatch";
import { useOutputKindState } from "./useOutputKindState";
import { useOutputSheetNode } from "./useOutputSheetNode";
import type { Dispatch, SetStateAction } from "react";

// The config builders and the Save / Delete handlers of `OutputEditorSheet`, extracted verbatim from its body as one
// helper hook (no hooks of its own): every parameter is a value the sheet already owns, under the same name.
interface OutputSheetActionsParams {
  output: Output | null;
  kind: OutputKind;
  kindState: ReturnType<typeof useOutputKindState>;
  historyPayloads: boolean;
  capabilities: ReturnType<typeof useOutputSheetNode>["capabilities"];
  insightDefaultReads: string[];
  write: OutputActions;
  nodeStepId: string | undefined;
  name: string;
  setSaving: Dispatch<SetStateAction<boolean>>;
  setSaveError: Dispatch<SetStateAction<string | null>>;
  onClose: () => void;
}

export function useOutputSheetActions({
  output,
  kind,
  kindState,
  historyPayloads,
  capabilities,
  insightDefaultReads,
  write,
  nodeStepId,
  name,
  setSaving,
  setSaveError,
  onClose,
}: OutputSheetActionsParams) {
  function buildConfig(): Record<string, unknown> {
    return buildOutputConfig(kindState.params(kind));
  }

  // HEL-1331 D5 -- `historyPayloads` rides on an edit Save only when the toggle is enabled AND the
  // user changed it; otherwise the key is omitted so the server's shallow config merge preserves
  // whatever is stored (absent, null or a stale true).
  function withHistoryPayloads(built: Record<string, unknown>): Record<string, unknown> {
    const seeded = output?.config?.historyPayloads === true;
    if (output?.historyPayloadsAvailable !== true || historyPayloads === seeded) return built;
    return { ...built, historyPayloads };
  }

  // HEL-1389 -- an edit Save sends a config PATCH (only what the user changed, `null` for a clear);
  // see `configPatch.ts`. Kind is fixed in edit mode (HEL-1388: the Kind select is disabled), so the
  // `kind !== output.kind` guard is purely defensive; a differing kind would send the full config.
  function buildEditConfig(): Record<string, unknown> {
    const built = buildConfig();
    if (!output || kind !== output.kind) return built;
    const fieldKeys = capabilities ? capabilities.columns.map((c) => c.name) : [];
    const baseline = buildBaselineConfig(kind, output.config ?? {}, fieldKeys, insightDefaultReads);
    return buildConfigPatch(kind, built, baseline, output.config ?? {}) ?? {};
  }

  async function handleSave() {
    setSaving(true);
    setSaveError(null);
    try {
      if (output === null) {
        await write.create({
          nodeStepId,
          kind,
          name: name.trim() || "Untitled output",
          config: buildConfig(),
        });
      } else {
        const patch = withHistoryPayloads(buildEditConfig());
        // `config` is omitted entirely when nothing in it changed.
        await write.update(output, {
          name: name.trim(),
          ...(Object.keys(patch).length > 0 ? { config: patch } : {}),
        });
      }
      onClose();
    } catch (err) {
      // The thunks reject with the server's message (`rejectWithValue`), which names a rejected
      // config key/aggregation (HEL-1313); anything else keeps the generic text.
      setSaveError(
        typeof err === "string" && err
          ? err
          : err instanceof Error
            ? err.message
            : "Failed to save output.",
      );
    } finally {
      setSaving(false);
    }
  }

  async function handleDelete() {
    if (!output) return;
    setSaving(true);
    try {
      await write.remove(output);
      onClose();
    } catch {
      setSaveError("Failed to delete output.");
      setSaving(false);
    }
  }

  return { handleSave, handleDelete };
}

// The overlay mutators of `usePipelineDraft` (split out of usePipelineDraft.ts, HEL-1966; bodies moved verbatim).
// Called from `usePipelineDraft` at the point the callbacks used to be declared, so the React hook order is unchanged.

import { useCallback } from "react";
import type { Dispatch, MutableRefObject, SetStateAction } from "react";
import { newClientId } from "../state/draftOps";
import type { DraftAnchor, DraftOp, DraftOutputNode } from "../state/draftOps";
import type { OutputEdit } from "../state/draftOutputs";
import {
  replayOverlay,
  withConfig,
  withDeleted,
  withEnabled,
  withOp,
  withOps,
  withOutputEdit,
  withRootAdd,
  withRootRemove,
  type DraftOverlay,
} from "../state/pipelineDraft";
import type { Output } from "../types/output";
import type { PipelineStepConfig } from "../types/pipelineStep";
import type { Step } from "../types/step";

export function usePipelineDraftMutators({
  setOverlay,
  editableRef,
  baseStepsRef,
  staleRestoredRef,
  outs,
}: {
  setOverlay: Dispatch<SetStateAction<DraftOverlay>>;
  editableRef: MutableRefObject<boolean>;
  baseStepsRef: MutableRefObject<Step[]>;
  staleRestoredRef: MutableRefObject<boolean>;
  outs: () => Output[] | null;
}) {
  const setOverlayIfEditable = useCallback(
    (update: SetStateAction<DraftOverlay>) => {
      if (editableRef.current) setOverlay(update);
    },
    [editableRef, setOverlay],
  );
  const setConfig = useCallback(
    (stepId: string, config: PipelineStepConfig) => {
      setOverlayIfEditable((prev) =>
        withConfig(baseStepsRef.current, prev, stepId, config, staleRestoredRef.current, outs()),
      );
    },
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const setEnabled = useCallback(
    (stepId: string, enabled: boolean) => {
      setOverlayIfEditable((prev) =>
        withEnabled(baseStepsRef.current, prev, stepId, enabled, staleRestoredRef.current, outs()),
      );
    },
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const deleteStep = useCallback(
    (stepId: string) => {
      setOverlayIfEditable((prev) =>
        withDeleted(baseStepsRef.current, prev, stepId, staleRestoredRef.current, outs()),
      );
    },
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const insertStep = useCallback(
    (type: string, config: PipelineStepConfig, anchor: DraftAnchor) =>
      setOverlayIfEditable((prev) =>
        withOp(
          baseStepsRef.current,
          prev,
          { kind: "insert", clientId: newClientId(), type, config, anchor },
          staleRestoredRef.current,
          outs(),
        ),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const addLaneStep = useCallback(
    (type: string, config: PipelineStepConfig, parent: string) =>
      setOverlayIfEditable((prev) =>
        withOp(
          baseStepsRef.current,
          prev,
          { kind: "lane", clientId: newClientId(), type, config, parent },
          staleRestoredRef.current,
          outs(),
        ),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** A copy of the step as the draft shows it now (its kind, edited config and enabled flag are captured in the op). */
  const duplicateStep = useCallback(
    (stepId: string) =>
      setOverlayIfEditable((prev) => {
        const source = replayOverlay(baseStepsRef.current, prev).steps.find((s) => s.id === stepId);
        if (!source) return prev;
        return withOp(
          baseStepsRef.current,
          prev,
          {
            kind: "duplicate",
            clientId: newClientId(),
            of: stepId,
            type: source.opType.id,
            config: source.config,
            enabled: source.enabled,
          },
          staleRestoredRef.current,
          outs(),
        );
      }),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const reorderTrunk = useCallback(
    (rootId: string, trunk: string[]) =>
      setOverlayIfEditable((prev) =>
        withOp(
          baseStepsRef.current,
          prev,
          { kind: "reorder", rootId, trunk },
          staleRestoredRef.current,
          outs(),
        ),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** HEL-1733: an Output created on `node`; returns its client id. */
  const createOutput = useCallback(
    (
      node: DraftOutputNode,
      outputKind: string,
      name: string,
      config: Record<string, unknown>,
    ): string => {
      const clientId = newClientId();
      setOverlayIfEditable((prev) =>
        withOp(
          baseStepsRef.current,
          prev,
          { kind: "outputCreate", clientId, node, outputKind, name, config },
          staleRestoredRef.current,
          outs(),
        ),
      );
      return clientId;
    },
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** Records the WHOLE resulting name/config of a saved or created Output. */
  const editOutput = useCallback(
    (outputId: string, edit: OutputEdit) =>
      setOverlayIfEditable((prev) =>
        withOutputEdit(
          baseStepsRef.current,
          prev,
          outputId,
          edit,
          staleRestoredRef.current,
          outs(),
        ),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  const deleteOutput = useCallback(
    (outputId: string) =>
      setOverlayIfEditable((prev) =>
        withOp(
          baseStepsRef.current,
          prev,
          { kind: "outputDelete", outputId },
          staleRestoredRef.current,
          outs(),
        ),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** HEL-1734: adds `sourceId` to the draft as a new last root; returns the draft root's client id. */
  const addRoot = useCallback(
    (sourceId: string, dataSourceName: string): string => {
      const clientId = newClientId();
      setOverlayIfEditable((prev) =>
        withRootAdd(
          baseStepsRef.current,
          prev,
          { kind: "rootAdd", clientId, sourceId, dataSourceName },
          staleRestoredRef.current,
          outs(),
        ),
      );
      return clientId;
    },
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** HEL-1734: removes a root (saved, or one the draft added) from the draft. */
  const removeRoot = useCallback(
    (rootId: string) =>
      setOverlayIfEditable((prev) =>
        withRootRemove(baseStepsRef.current, prev, rootId, staleRestoredRef.current, outs()),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  /** Several ops in ONE update (a shape, the aggregate tail): never half in the draft, one render, one kept-draft write. */
  const appendOps = useCallback(
    (ops: DraftOp[]) =>
      setOverlayIfEditable((prev) =>
        withOps(baseStepsRef.current, prev, ops, staleRestoredRef.current, outs()),
      ),
    [baseStepsRef, outs, setOverlayIfEditable, staleRestoredRef],
  );
  return {
    setConfig,
    setEnabled,
    deleteStep,
    insertStep,
    addLaneStep,
    duplicateStep,
    reorderTrunk,
    createOutput,
    editOutput,
    deleteOutput,
    addRoot,
    removeRoot,
    appendOps,
  };
}

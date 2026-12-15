import type { FormEvent } from "react";
import { useNavigate } from "react-router-dom";

import "./PanelDetailModal.css";
import "./PanelDetailModal.binding.css";
import "./PanelDetailModal.sections.css";
import "./PanelDetailModal.appearance.css";
import "./PanelDetailModal.mobile.css";
import { useOpenPanelAsk } from "../../../ask/PanelAskContext";
import { Modal } from "../../../../shared/ui/Modal";
import { accumulatePanelUpdate } from "../../state/panelsSlice";
import { isOutputPanel, isOutputRemoved } from "../../state/panelNarrowing";
import { RemovedPanelState } from "../removed/RemovedPanelState";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { useCanEditPanels } from "../../../dashboards/state/dashboardAccessContext";
import { usePanelReadScope, useHistorySourceFor } from "../../state/panelReadScope";
import { PanelProvenance } from "../../provenance/PanelProvenance";
import { OutputViewerControlBar } from "../OutputViewerControlBar";
import { useTheme } from "../../../../theme/ThemeProvider";
import {
  clampTransparency,
  getColorInputValue,
  getPanelAppearanceEditorFallback,
  getPanelTextEditorFallback,
} from "../../../../theme/appearance";
import type { Panel, PanelAppearancePatch } from "../../types/panel";
import { PanelContent } from "../PanelContent";
import { AppearanceEditor } from "../editors/AppearanceEditor";
import { OutputControlsEditor } from "../editors/OutputControlsEditor";
import { EditFormScrollArea } from "./EditFormScrollArea";
import { panelDisplayTitle } from "../../panelDisplayTitle";
import { OutputPanelSection } from "./OutputPanelSection";
import { renderSubtypeEditor } from "./renderSubtypeEditor";
import { usePanelDetailData } from "./usePanelDetailData";
import { usePanelDetailEditState } from "./usePanelDetailEditState";

interface PanelDetailModalProps {
  panel: Panel;
  onClose: () => void;
  /** F-123 — lets a caller (e.g. the panel card's "Customize" action) open the
   *  modal straight into the settings form instead of the read-only view a
   *  plain card click lands on. Defaults to "view" (unchanged behavior). */
  initialMode?: "view" | "edit";
  /** HEL-1584: the rectangle of the card this modal was opened from; the dialog grows out of it under Full. Passed
   *  straight through to `Modal`. */
  expandFrom?: DOMRectReadOnly | null;
}

/** HEL-1863: the guard ABOVE `usePanelDetailData` (and every other data hook of the live modal): a panel the list marked
 *  `removed` gets the removed state and no request, even if some stale state reaches here. */
export function PanelDetailModal(props: PanelDetailModalProps) {
  if (isOutputRemoved(props.panel)) {
    return (
      <Modal
        open
        size="md"
        title={panelDisplayTitle(props.panel.title)}
        ariaLabel={`${panelDisplayTitle(props.panel.title)} settings`}
        onClose={props.onClose}
      >
        <RemovedPanelState />
      </Modal>
    );
  }
  return <LivePanelDetailModal {...props} />;
}

function LivePanelDetailModal({
  panel,
  onClose,
  initialMode = "view",
  expandFrom,
}: PanelDetailModalProps) {
  const dispatch = useAppDispatch();
  const { theme } = useTheme();
  const {
    controls,
    controlValues,
    setControlValue,
    clearControlValue,
    controlFilterOps,
    hasVisibleControls,
    fetchDistinctValues,
    viewOutputId,
    viewOutput,
    crossFilterMode,
    data,
    rawRows,
    headers,
    isLoading,
    error,
    errorKind,
    noData,
    neverMaterialized,
    paginationRows,
    columns,
    rowsTruncated,
    refresh,
    totalRowCount,
  } = usePanelDetailData(panel);
  const navigate = useNavigate();
  // HEL-1773: a viewer grantee never sees edit mode; an editor's edit mode keeps title and appearance only and a read-only
  // binding line. HEL-1780: view mode shows the viewer controls and provenance for everyone, read through the panel's own
  // scope; only the Output link and the binding editor are the owner's (`scope.kind === "output"`).
  const canEdit = useCanEditPanels();
  const openPanelAsk = useOpenPanelAsk();
  const scope = usePanelReadScope(panel);
  const canUseOutputRoutes = scope.kind === "output";
  const historySource = useHistorySourceFor(scope);
  const {
    modalMode,
    setModalMode,
    initialTitle,
    initialBackground,
    initialColor,
    initialTransparency,
    title,
    setTitle,
    background,
    setBackground,
    color,
    setColor,
    transparency,
    setTransparency,
    markdownEditorRef,
    textEditorRef,
    imageEditorRef,
    dividerEditorRef,
    formEditorRef,
    groupEditorRef,
    controlsEditorRef,
    activeEditorRef,
    isSaving,
    setIsSaving,
    subtypeDirty,
    handleSubtypeDirtyChange,
    showDiscardWarning,
    setShowDiscardWarning,
    isAnyDirty,
    resetFormToPanel,
  } = usePanelDetailEditState(panel, initialMode, canEdit);

  function handleDiscard() {
    resetFormToPanel();
    setShowDiscardWarning(false);
    setModalMode("view");
  }

  // HEL-716 — the single "close requested" handler for every dismiss vector
  // Modal funnels through onClose (header close button, backdrop click,
  // Escape) as well as the footer's own Cancel button: view mode closes the
  // modal; edit mode with unsaved changes shows the discard-confirm banner
  // (confirming it always returns to view mode — see openspec design.md
  // Decision 5); edit mode with no changes reverts to view directly.
  function attemptClose() {
    if (modalMode === "view") {
      onClose();
      return;
    }
    if (isAnyDirty) {
      setShowDiscardWarning(true);
    } else {
      resetFormToPanel();
      setModalMode("view");
    }
  }

  async function handleEditSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setIsSaving(true);

    try {
      // 1. Stage the title and ONLY the appearance keys the user changed (HEL-1615): re-sending an untouched value
      //    could overwrite a concurrent API/MCP edit, and transparency is compared on the seeded whole-percent
      //    integer so an untouched stored 0.555 is never rounded to 0.56. Nothing changed -> nothing staged.
      const appearancePatch: PanelAppearancePatch = {
        ...(background !== initialBackground ? { background } : {}),
        ...(color !== initialColor ? { color } : {}),
        ...(transparency !== initialTransparency
          ? { transparency: clampTransparency(transparency / 100) }
          : {}),
      };
      const hasAppearanceChange = Object.keys(appearancePatch).length > 0;
      const hasTitleChange = title !== initialTitle;
      if (hasAppearanceChange || hasTitleChange) {
        dispatch(
          accumulatePanelUpdate({
            panelId: panel.id,
            fields: {
              ...(hasAppearanceChange ? { appearance: appearancePatch } : {}),
              ...(hasTitleChange ? { title } : {}),
            },
          }),
        );
      }

      // 2. Dispatch subtype-specific section via the active editor's ref
      //    (content-kind panels only — output-kind panels have none).
      const ref = activeEditorRef();
      if (ref?.current && subtypeDirty) {
        const result = await ref.current.save();
        if (!result.ok) {
          // Error surfaced inside the editor via InlineError — leave modal in edit mode
          return;
        }
      }

      setModalMode("view");
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <Modal
      open
      expandFrom={expandFrom}
      size={modalMode === "view" ? "full" : "md"}
      title={panelDisplayTitle(panel.title)}
      ariaLabel={`${panelDisplayTitle(panel.title)} settings`}
      className={`panel-detail-modal${modalMode === "view" ? " panel-detail-modal--view" : ""}`}
      onClose={attemptClose}
      headerActions={
        <>
          {modalMode === "edit" && isAnyDirty && (
            <span className="panel-detail-modal__unsaved-badge">Unsaved changes</span>
          )}
          {modalMode === "view" && viewOutputId && <PanelProvenance panel={panel} />}
          {/* HEL-2031: the ask opens the shell's drawer ABOVE this modal (no close), so Modal's own focus return lands here. */}
          {modalMode === "view" && viewOutputId && openPanelAsk && (
            <button
              type="button"
              className="panel-detail-modal__ask-btn"
              onClick={() => openPanelAsk({ dashboardId: panel.dashboardId, panelId: panel.id })}
            >
              Ask about this panel
            </button>
          )}
          {modalMode === "view" && canEdit && (
            <button
              type="button"
              className="panel-detail-modal__edit-btn"
              aria-label="Edit panel"
              title="Edit (E)"
              onClick={() => setModalMode("edit")}
            >
              Edit
            </button>
          )}
        </>
      }
      footer={
        modalMode === "edit" ? (
          <>
            <button
              type="button"
              className="panel-detail-modal__btn panel-detail-modal__btn--cancel"
              onClick={attemptClose}
            >
              Cancel
            </button>
            <button
              type="submit"
              form="panel-detail-edit-form"
              className="panel-detail-modal__btn panel-detail-modal__btn--save"
              aria-label="Save panel settings"
              disabled={isSaving}
            >
              {isSaving ? "Saving..." : "Save"}
            </button>
          </>
        ) : undefined
      }
    >
      <div className="panel-detail-modal__inner">
        {modalMode === "view" ? (
          <div className="panel-detail-modal__view-body">
            {hasVisibleControls && (
              <OutputViewerControlBar
                controls={controls}
                values={controlValues}
                onChange={setControlValue}
                onClear={clearControlValue}
                fetchDistinctValues={fetchDistinctValues}
              />
            )}
            <PanelContent
              panel={panel}
              data={data}
              rawRows={rawRows}
              headers={headers}
              isLoading={isLoading}
              error={error}
              errorKind={errorKind}
              onRetry={refresh}
              retryVariant="button"
              noData={noData}
              neverMaterialized={neverMaterialized}
              onGoToPipeline={
                viewOutput && canUseOutputRoutes
                  ? () => navigate(`/pipelines/${viewOutput.pipelineId}`)
                  : undefined
              }
              paginationRows={paginationRows}
              columns={columns}
              // HEL-451 design D4/task 4.0: the detail modal has NO
              // pagination props (`rawRows`/`headers` only), so this is the
              // surface where `usingPagination && paginationHasMore` was
              // always false regardless of real truncation — see
              // `usePanelData`'s `rowsTruncated` doc comment.
              rowsTruncated={rowsTruncated}
              totalRowCount={totalRowCount}
              crossFilterMode={crossFilterMode}
              viewerFilterActive={controlFilterOps.length > 0}
              historySource={historySource}
            />
            {/* HEL-1190 design.md D10 (task 5.5) — this modal had NO live region at all before this
                ticket; a control-driven row-count change is announced here, mirroring
                `PanelCardBody.tsx`'s own region (reused there; added fresh here since none existed). */}
            {hasVisibleControls && (
              <div className="sr-only" role="status">
                {`${rawRows?.length ?? 0} result${(rawRows?.length ?? 0) === 1 ? "" : "s"}.`}
              </div>
            )}
          </div>
        ) : (
          <>
            <EditFormScrollArea formId="panel-detail-edit-form" onSubmit={handleEditSubmit}>
              <AppearanceEditor
                panelTitle={panel.title}
                theme={theme}
                title={title}
                setTitle={setTitle}
                background={getColorInputValue(background, getPanelAppearanceEditorFallback(theme))}
                setBackground={setBackground}
                color={getColorInputValue(color, getPanelTextEditorFallback(theme))}
                setColor={setColor}
                transparency={transparency}
                setTransparency={setTransparency}
              />
              {isOutputPanel(panel) ? (
                canUseOutputRoutes ? (
                  <>
                    <OutputPanelSection panel={panel} />
                    <OutputControlsEditor
                      ref={controlsEditorRef}
                      panel={panel}
                      onDirtyChange={handleSubtypeDirtyChange}
                    />
                  </>
                ) : (
                  // HEL-1773: the binding section and the control editor read Output routes (the Output list, the
                  // Output's panels, its filter capabilities); a non-owner sees the binding as a read-only line.
                  <p className="panel-detail-modal__bound-note">Bound to an Output</p>
                )
              ) : (
                renderSubtypeEditor({
                  panel,
                  markdownEditorRef,
                  textEditorRef,
                  imageEditorRef,
                  dividerEditorRef,
                  formEditorRef,
                  groupEditorRef,
                  handleSubtypeDirtyChange,
                })
              )}
            </EditFormScrollArea>

            {showDiscardWarning ? (
              <div className="panel-detail-modal__discard-warning">
                <span>You have unsaved changes. Discard them?</span>
                <div className="panel-detail-modal__discard-actions">
                  <button
                    type="button"
                    className="panel-detail-modal__discard-confirm"
                    onClick={handleDiscard}
                  >
                    Discard
                  </button>
                  <button
                    type="button"
                    className="panel-detail-modal__discard-cancel"
                    onClick={() => setShowDiscardWarning(false)}
                  >
                    Keep editing
                  </button>
                </div>
              </div>
            ) : null}
          </>
        )}
      </div>
    </Modal>
  );
}

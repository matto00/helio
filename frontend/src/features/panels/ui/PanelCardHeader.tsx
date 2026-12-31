import type React from "react";

import {
  PANEL_ACTIONS_ATTR,
  panelActionsTriggerSelector,
  useOpenPanelAsk,
} from "../../ask/PanelAskContext";
import { getOutputId, isFullscreenEligible } from "../state/panelNarrowing";
import { panelDisplayTitle } from "../panelDisplayTitle";
import { ActionsMenu, type ActionsMenuItem } from "../../../shared/chrome/ActionsMenu";
import { useCanEditPanels } from "../../dashboards/state/dashboardAccessContext";
import { InlineError } from "../../../shared/chrome/InlineError";
import { IconButton } from "../../../shared/ui/IconButton";
import { TextField } from "../../../shared/ui/TextField";
import type { Panel } from "../types/panel";
import type { ChartInspectConfig } from "../../../utils/chartClickSelection";
import { GripVertical, Maximize2, RotateCw } from "lucide-react";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { Spinner } from "../../../shared/ui/Spinner";

// The `panel-grid-card__top` header block of a desktop `PanelCard` (title / inline rename,
// Refresh, Fullscreen, ActionsMenu, drag handle). A plain (non-memo) component on purpose: this
// block re-rendered on every `PanelCard` render before it was extracted (HEL-1365), and must not
// start skipping renders now. Props are named exactly as the identifiers the JSX uses; every
// `useCallback` stays in `PanelCard`.
interface PanelCardHeaderProps {
  panel: Panel;
  isEditingTitle: boolean;
  editingTitle: string;
  editingTitleError: string | null;
  isConfirmingDelete: boolean;
  outputId: string | null;
  refresh: () => void;
  isRefreshing: boolean;
  /** HEL-2258: a slow refresh nobody asked for: spinner, button still usable. */
  isSlowRefresh?: boolean;
  isPending: (key: string) => boolean;
  chartInspectConfig: ChartInspectConfig | null;
  onCancelDelete: () => void;
  handleConfirmDelete: () => void;
  handleOpenFullscreen: () => void;
  handleRename: () => void;
  handleDetail: () => void;
  handleDuplicate: () => void;
  handleOpenInspectFromMenu: () => void;
  handleRequestDelete: () => void;
  handleTitleInputChange: (e: React.ChangeEvent<HTMLInputElement>) => void;
  handleTitleKeyDown: (e: React.KeyboardEvent<HTMLInputElement>) => void;
  handleTitleBlur: () => void;
  /** HEL-1863: the removed-Output card. No Refresh, Fullscreen, inspect, Customize or Duplicate; the menu is Rename and
   *  Delete (owner and editor only, a viewer gets no menu) plus `onBind` ("Bind to another Output") for the owner. */
  removed?: boolean;
  onBind?: () => void;
  /** Shown beside the title (HEL-2258: the "Live" badge). */
  titleBadge?: React.ReactNode;
}

export function PanelCardHeader({
  panel,
  isEditingTitle,
  editingTitle,
  editingTitleError,
  isConfirmingDelete,
  outputId,
  refresh,
  isRefreshing,
  isSlowRefresh,
  isPending,
  chartInspectConfig,
  onCancelDelete,
  handleConfirmDelete,
  handleOpenFullscreen,
  handleRename,
  handleDetail,
  handleDuplicate,
  handleOpenInspectFromMenu,
  handleRequestDelete,
  handleTitleInputChange,
  handleTitleKeyDown,
  handleTitleBlur,
  removed = false,
  onBind,
  titleBadge,
}: PanelCardHeaderProps) {
  // HEL-1773: a viewer's menu offers only what reads (view details, inspect); an editor keeps every panel edit the
  // server allows. The move handle is the layout-edit drag handle, so it is an edit affordance too.
  const canEdit = useCanEditPanels();
  const displayTitle = panelDisplayTitle(panel.title);
  // HEL-2031: "Ask about this panel" only for a live Output panel, and only where the shell provides the opener.
  const openPanelAsk = useOpenPanelAsk();
  const askItems: ActionsMenuItem[] =
    openPanelAsk && !removed && getOutputId(panel) !== null
      ? [
          {
            label: "Ask about this panel",
            onClick: () =>
              openPanelAsk({
                dashboardId: panel.dashboardId,
                panelId: panel.id,
                restoreFocusSelector: panelActionsTriggerSelector(panel.id),
              }),
          },
        ]
      : [];
  const menuItems: ActionsMenuItem[] = removed
    ? canEdit
      ? [
          { label: "Rename", onClick: handleRename },
          ...(onBind ? [{ label: "Bind to another Output", onClick: onBind }] : []),
          { label: "Delete", onClick: handleRequestDelete, danger: true },
        ]
      : []
    : canEdit
      ? [
          { label: "Rename", onClick: handleRename },
          { label: "Customize", onClick: handleDetail },
          {
            label: "Duplicate",
            onClick: handleDuplicate,
            disabled: isPending(panel.id),
          },
          ...(chartInspectConfig ? [{ label: "Inspect", onClick: handleOpenInspectFromMenu }] : []),
          ...askItems,
          { label: "Delete", onClick: handleRequestDelete, danger: true },
        ]
      : [
          { label: "View details", onClick: handleDetail },
          ...(chartInspectConfig ? [{ label: "Inspect", onClick: handleOpenInspectFromMenu }] : []),
          ...askItems,
        ];
  return (
    <div className="panel-grid-card__top">
      <div className="panel-grid-card__title-area">
        {isEditingTitle ? (
          <>
            <TextField
              className="panel-grid-card__title-input"
              type="text"
              value={editingTitle}
              autoFocus
              aria-label="Panel title"
              onChange={handleTitleInputChange}
              onKeyDown={handleTitleKeyDown}
              onBlur={handleTitleBlur}
            />
            <InlineError error={editingTitleError} />
          </>
        ) : (
          <>
            <h3 className="panel-grid-card__title" title={displayTitle}>
              {displayTitle}
            </h3>
            {titleBadge}
          </>
        )}
      </div>
      <div className="panel-grid-card__actions">
        {isConfirmingDelete ? (
          <>
            <button
              type="button"
              className="panel-grid-card__delete-confirm-btn"
              onClick={handleConfirmDelete}
            >
              Confirm
            </button>
            <IconButton
              icon="×"
              variant="secondary"
              size="xs"
              aria-label={`Cancel delete ${displayTitle}`}
              onClick={onCancelDelete}
            />
          </>
        ) : (
          // F-128: the drag handle is only meaningful once the header
          // returns to its normal (non-delete-confirm) state — rendering it
          // alongside Confirm/× crowds the header at the exact moment the
          // user should be making a focused binary choice.
          <>
            {/* HEL-579: output-bound panels only (design.md Goals /
                  spec.md "no Refresh control for a non-output panel"). Kept
                  visible during title-editing (like the drag handle below,
                  unlike ActionsMenu) since refreshing data is unrelated to
                  renaming. `refresh` and `isRefreshing` come from the single
                  `usePanelData(panel)` call in `PanelCard` — no prop-threading
                  through `PanelCardBody` needed for this button. */}
            {outputId && !removed && (
              <IconButton
                icon={
                  isRefreshing || isSlowRefresh ? (
                    <Spinner size="sm" />
                  ) : (
                    <RotateCw aria-hidden="true" size={ICON_SIZE.sm} />
                  )
                }
                variant="secondary"
                size="xs"
                // The waiting class reveals the hidden header controls: a slow run refresh must not look idle.
                className={
                  isSlowRefresh
                    ? "panel-grid-card__refresh-btn panel-grid-card__refresh-btn--waiting"
                    : "panel-grid-card__refresh-btn"
                }
                aria-label={`Refresh ${displayTitle}`}
                disabled={isRefreshing}
                onClick={refresh}
              />
            )}
            {/* HEL-584: view-only fullscreen/focus-mode overlay, gated on
                  the eligible content kinds (design.md Decision 3 — excludes
                  `divider`/`form`). Kept visible during title-editing, like
                  the Refresh control above, since it's unrelated to
                  renaming. */}
            {!removed && isFullscreenEligible(panel) && (
              <IconButton
                icon={<Maximize2 aria-hidden="true" size={ICON_SIZE.sm} />}
                variant="secondary"
                size="xs"
                className="panel-grid-card__fullscreen-btn"
                aria-label={`Fullscreen ${displayTitle}`}
                title="Fullscreen"
                onClick={handleOpenFullscreen}
              />
            )}
            {isEditingTitle || menuItems.length === 0 ? null : (
              <ActionsMenu
                label={`${displayTitle} panel actions`}
                items={menuItems}
                triggerAttributes={{ [PANEL_ACTIONS_ATTR]: panel.id }}
              />
            )}
            {canEdit && (
              <button
                type="button"
                className="panel-grid-card__handle"
                aria-label={`Move ${displayTitle} panel`}
                title={`Move ${displayTitle} panel`}
              >
                {/* F-099: a grip-vertical glyph reads as distinctly different
                      from the adjacent ActionsMenu trigger's horizontal 3-dot
                      ellipsis, instead of the old 2-dot mark that only differed
                      from it by dot count. */}
                <GripVertical aria-hidden="true" size={ICON_SIZE.sm} />
              </button>
            )}
          </>
        )}
      </div>
    </div>
  );
}

// POC: one story member's data and views. Owns the member's single `usePanelData` call (as `PanelCard` does for a single
// panel) and renders every view of it from that one result: the body inside the grid card, the full-size body inside
// the story's fullscreen view (portalled into the slot `StoryFullscreen` lays out for it), the member's own fullscreen
// (`PanelFullscreenOverlay`, "open on its own") and its chart Inspect view. No second fetch for the same panel, which
// is the rule `PanelFullscreenOverlay` is built around.

import React, { useCallback, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Maximize2, RotateCw } from "lucide-react";

import { ActionsMenu, type ActionsMenuItem } from "../../../../../shared/chrome/ActionsMenu";
import { IconButton } from "../../../../../shared/ui/IconButton";
import { ICON_SIZE } from "../../../../../shared/ui/iconSize";
import { Spinner } from "../../../../../shared/ui/Spinner";
import { useAppSelector } from "../../../../../hooks/reduxHooks";
import { usePanelCardInspect } from "../../../hooks/usePanelCardInspect";
import { useOutputRetention } from "../../../hooks/useOutputRetention";
import { usePanelData } from "../../../hooks/usePanelData";
import { useInsightChrome } from "../../../insight/insightChromeStore";
import { getOutputId, isFullscreenEligible } from "../../../state/panelNarrowing";
import { usePanelReadScope } from "../../../state/panelReadScope";
import type { Panel } from "../../../types/panel";
import { PanelCardBody } from "../../PanelCardBody";
import { PanelContent } from "../../PanelContent";
import { PanelFullscreenOverlay } from "../../PanelFullscreenOverlay";
import { PanelInspectView } from "../../PanelInspectView";

interface StoryMemberBodyProps {
  panel: Panel;
  /** The member's accessible name inside the story ("Revenue chart"): every member carries the story's title. */
  name: string;
  /** The member's slot in the open story fullscreen view; undefined while that view is closed. */
  fullSlot: HTMLElement | undefined;
}

export const StoryMemberBody = React.memo(function StoryMemberBody({
  panel,
  name,
  fullSlot,
}: StoryMemberBodyProps) {
  const outputId = getOutputId(panel);
  useOutputRetention(outputId);
  const mountOwnership = useRef(false);
  const panelData = usePanelData(panel, [], null, { mountOwnership });
  // Same refresh and Refresh-visibility rules as `PanelCard` (an insight body re-reads its render; hidden for an insight
  // in panel scope, failing closed while the kind is unknown).
  const insightChrome = useInsightChrome(outputId);
  const refresh = insightChrome ? insightChrome.refetch : panelData.refresh;
  const inspect = usePanelCardInspect(panel, outputId, panelData);
  const scope = usePanelReadScope(panel);
  const showRefresh =
    outputId !== null &&
    (scope.kind === "output" || (inspect.outputKind !== null && inspect.outputKind !== "insight"));
  const totalRowCount = useAppSelector((state) => state.panels.paginationState[panel.id]?.total);

  const [aloneOpen, setAloneOpen] = useState(false);
  const openAlone = useCallback(() => setAloneOpen(true), []);
  const closeAlone = useCallback(() => setAloneOpen(false), []);
  const eligible = isFullscreenEligible(panel);

  // The member's own menu, as a viewer's panel menu has it (Inspect for a chart); "open on its own" is the button.
  const menuItems: ActionsMenuItem[] = inspect.chartInspectConfig
    ? [{ label: "Inspect", onClick: inspect.handleOpenInspectFromMenu }]
    : [];

  return (
    <>
      <PanelCardBody
        panel={panel}
        frozen={false}
        outputId={outputId}
        data={panelData.data}
        rawRows={panelData.rawRows}
        headers={panelData.headers}
        isLoading={panelData.isLoading}
        error={panelData.error}
        errorKind={panelData.errorKind}
        noData={panelData.noData}
        neverMaterialized={panelData.neverMaterialized}
        rowsTruncated={panelData.rowsTruncated}
        refresh={panelData.refresh}
        backgroundRefresh={panelData.backgroundRefresh}
        runRefresh={panelData.queueRefresh}
        mountOwnership={mountOwnership}
        onDataPointSelect={inspect.handleDataPointSelect}
      />
      {fullSlot
        ? createPortal(
            <>
              <div className="story-full__member-bar" role="toolbar" aria-label={`${name} actions`}>
                {showRefresh ? (
                  <IconButton
                    icon={
                      panelData.isRefreshing || panelData.isSlowRefresh ? (
                        <Spinner size="sm" />
                      ) : (
                        <RotateCw aria-hidden="true" size={ICON_SIZE.sm} />
                      )
                    }
                    variant="secondary"
                    size="xs"
                    aria-label={`Refresh ${name}`}
                    disabled={panelData.isRefreshing}
                    onClick={refresh}
                  />
                ) : null}
                {eligible ? (
                  <IconButton
                    icon={<Maximize2 aria-hidden="true" size={ICON_SIZE.sm} />}
                    variant="secondary"
                    size="xs"
                    aria-label={`Open ${name} on its own`}
                    title="Open on its own"
                    onClick={openAlone}
                  />
                ) : null}
                {menuItems.length > 0 ? (
                  <ActionsMenu label={`${name} actions`} items={menuItems} />
                ) : null}
              </div>
              <PanelContent
                panel={panel}
                data={panelData.data}
                rawRows={panelData.rawRows}
                headers={panelData.headers}
                isLoading={panelData.isLoading}
                error={panelData.error}
                errorKind={panelData.errorKind}
                onRetry={refresh}
                retryVariant="button"
                noData={panelData.noData}
                neverMaterialized={panelData.neverMaterialized}
                paginationRows={panelData.paginationRows}
                columns={panelData.columns}
                rowsTruncated={panelData.rowsTruncated}
                totalRowCount={totalRowCount}
                onDataPointSelect={inspect.handleDataPointSelect}
                crossFilterMode={inspect.crossFilterMode}
              />
            </>,
            fullSlot,
          )
        : null}
      {inspect.chartInspectConfig ? (
        <PanelInspectView
          panelId={panel.id}
          panelTitle={panel.title}
          open={inspect.isInspectOpen}
          onClose={inspect.handleCloseInspect}
          onClear={inspect.handleClearInspect}
          rawRows={inspect.crossFilteredRawRows}
          headers={inspect.crossFilteredHeaders}
          records={inspect.crossFilteredRecords}
          chartInspectConfig={inspect.chartInspectConfig}
          rowsTruncated={panelData.rowsTruncated}
          variant={fullSlot ? "full" : "preview"}
        />
      ) : null}
      {eligible ? (
        <PanelFullscreenOverlay
          panel={panel}
          open={aloneOpen}
          onClose={closeAlone}
          data={panelData.data}
          rawRows={panelData.rawRows}
          headers={panelData.headers}
          inspectRawRows={inspect.crossFilteredRawRows}
          inspectHeaders={inspect.crossFilteredHeaders}
          inspectRecords={inspect.crossFilteredRecords}
          isLoading={panelData.isLoading}
          error={panelData.error}
          errorKind={panelData.errorKind}
          noData={panelData.noData}
          neverMaterialized={panelData.neverMaterialized}
          paginationRows={panelData.paginationRows}
          columns={panelData.columns}
          rowsTruncated={panelData.rowsTruncated}
          refresh={refresh}
          chartInspectConfig={inspect.chartInspectConfig}
          crossFilterMode={inspect.crossFilterMode}
        />
      ) : null}
    </>
  );
});

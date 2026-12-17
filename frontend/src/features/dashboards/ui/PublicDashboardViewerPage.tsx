// HEL-590 CR1 -- the page a minted share link actually lands on: a public, unauthenticated
// read-only view of a dashboard's panels, reached via `?token=`.
//
// THE DENIAL PATH IS THE MOST IMPORTANT PART OF THIS COMPONENT. The backend's
// `authorizeResourceWithSharing` already makes an expired, revoked, nonexistent, or
// wrong-resource token return a byte-identical 404 (AclDirective design D4) -- this component
// MUST NOT undo that by rendering a different message for any of those cases, in the UI, in a
// console message, or in any branch keyed off the underlying HTTP status. There is exactly one
// non-loading, non-success state: "denied". No token at all reaches the exact same state (the
// fetch is simply never issued).
//
// HEL-1190 design.md D1/D7 -- an output-kind panel renders its REAL row data (table/chart/etc.), reusing the SAME
// `PanelContent` renderers the authenticated experience uses, fed by `usePublicPanelData`.
//
// HEL-1587 -- the viewer now lays panels out from the dashboard's stored layout (`PublicPanelGrid`, read-only, at a
// container width >= 768px; below that the stacked list stays), renders text/markdown/image/divider content through the
// shared renderers, and shows a form panel as a disabled, non-submittable preview. See `PublicPanelBody`.

import { isAxiosError } from "axios";
import { useEffect, useMemo, useState } from "react";
import { useContainerWidth } from "react-grid-layout";
import { useParams, useSearchParams } from "react-router-dom";

import { useNoReferrer } from "../../../hosting/useNoReferrer";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageSuspenseFallback } from "../../../shared/ui/SuspenseFallback";
import { fetchPublicDashboardPanels } from "../services/publicDashboardService";
import { orderPanelsForMobileStack, panelGridConfig } from "../../panels/ui/grid/panelGridConfig";
import type { Panel } from "../../panels/types/panel";
import type { DashboardBackground, DashboardLayout } from "../types/dashboard";
import { DEFAULT_DASHBOARD_BACKGROUND } from "../services/publicDashboardBackground";
import { DashboardAdaptedContext } from "../../../theme/dashboardAdaptedContext";
import { useThemeOrNull } from "../../../theme/ThemeProvider";
import { backgroundToAppearance, useDashboardCanvasStyle } from "../hooks/useDashboardCanvasStyle";
import { isOutputRemoved } from "../../panels/state/panelNarrowing";
import { PublicPanelBody, PublicPanelTitleRow } from "./PublicPanelBody";
import { PublicRemovedPanel } from "./PublicRemovedPanel";
import { resolveDashboardLayout } from "../state/dashboardLayout";
import { PublicPanelGrid } from "./PublicPanelGrid";
import { PublicStoryListItem } from "./PublicStoryCard";
import { groupMemberIds } from "../../panels/state/gridPanels";
import { computeStoryGroups, storyStackEntries } from "../../panels/ui/grid/story/storyGroups";
import { isStoryPanelsEnabled } from "../../panels/ui/grid/story/storyPrefs";

import "./PublicDashboardViewerPage.css";
import { Link2 } from "lucide-react";

type ViewState =
  | "loading"
  | "denied"
  | "busy"
  | {
      panels: Panel[];
      layout: DashboardLayout;
      background: DashboardBackground;
      groupedIds: ReadonlySet<string>;
    };

export function PublicDashboardViewerPage() {
  useNoReferrer();
  const { dashboardId } = useParams<{ dashboardId: string }>();
  const [searchParams] = useSearchParams();
  const token = searchParams.get("token");
  // No token at all is denied identically to an invalid one -- never a distinct message, and
  // never a request is even issued (so there is no network-error branch to distinguish either).
  // Computed as the lazy initial state (not a synchronous setState inside the effect below) so
  // there is no cascading extra render for this case.
  const hasToken = dashboardId !== undefined && token !== null && token !== "";
  const [state, setState] = useState<ViewState>(hasToken ? "loading" : "denied");
  // HEL-837: bumped by "Try again" after a 429, which re-runs the fetch below.
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!hasToken || dashboardId === undefined || token === null) return;
    let cancelled = false;
    fetchPublicDashboardPanels(dashboardId, token)
      .then(({ panels, layout, background }) => {
        // HEL-2028 D9: a viewer draws a group's members as ordinary panels (no group card), so the group itself is dropped.
        if (!cancelled) {
          setState({
            panels: panels.filter((p) => p.type !== "group"),
            layout,
            background: background ?? DEFAULT_DASHBOARD_BACKGROUND,
            groupedIds: groupMemberIds(panels),
          });
        }
      })
      .catch((failure: unknown) => {
        // Deliberately ignores the error's status/body -- expired, revoked, nonexistent, and
        // wrong-resource all collapse to the SAME rendered state here, matching the backend's own
        // single-exit denial (design.md D4). The one exception is a 429 (HEL-837): the address limit answers
        // before the token is looked at, so it says nothing about the link and gets its own retryable state.
        if (!cancelled)
          setState(isAxiosError(failure) && failure.response?.status === 429 ? "busy" : "denied");
      });
    return () => {
      cancelled = true;
    };
  }, [dashboardId, token, hasToken, attempt]);

  if (state === "loading") {
    return <PageSuspenseFallback />;
  }

  if (state === "busy") {
    return (
      <div className="public-dashboard-viewer public-dashboard-viewer--denied">
        <EmptyState
          icon={<Link2 />}
          title="Too many requests right now"
          description="Wait a minute, then try again."
          cta={{
            label: "Try again",
            onClick: () => {
              setState("loading");
              setAttempt((n) => n + 1);
            },
          }}
        />
      </div>
    );
  }

  if (state === "denied") {
    return (
      <div className="public-dashboard-viewer public-dashboard-viewer--denied">
        <EmptyState
          icon={<Link2 />}
          title="This link isn't available"
          description="It may have been revoked, expired, or never existed. Ask the person who shared it for a new link."
        />
      </div>
    );
  }

  return (
    <PublicDashboardContent
      dashboardId={dashboardId as string}
      token={token as string}
      panels={state.panels}
      layout={state.layout}
      groupedIds={state.groupedIds}
      background={state.background}
    />
  );
}

/** The loaded viewer. A component of its own so `useContainerWidth` observes the wrapper from the wrapper's first mount
 *  (the hook attaches its observer once, in a mount effect). The measured width is a CONTAINER width, so a 1440px viewport
 *  (minus the viewer's side padding) resolves breakpoint md, not lg. */
function PublicDashboardContent({
  dashboardId,
  token,
  panels,
  layout,
  groupedIds,
  background,
}: {
  dashboardId: string;
  token: string;
  panels: Panel[];
  layout: DashboardLayout;
  background: DashboardBackground;
  /** Members of a stored group: drawn as ordinary panels, but never merged into an automatic story (HEL-2028). */
  groupedIds: ReadonlySet<string>;
}) {
  // `measureBeforeMount`: the hook starts at a 1280px default and measures only after the first commit, so without it a
  // phone would first mount every panel body inside the grid (firing every rows/meta/form-schema read), then mount them
  // all again in the stack. Nothing renders in the wrapper until its real width is known.
  const { containerRef, width, mounted } = useContainerWidth({ measureBeforeMount: true });
  const showGrid = width >= panelGridConfig.breakpoints.sm;
  // The phone stack reads in the stored xs arrangement (y, then x), exactly as the signed-in `MobilePanelStack` orders it,
  // not in the API's newest-first order.
  // POC (story panels): with the flag on, each story (adjacent same-title panels in that same xs layout) is one entry.
  const storiesEnabled = isStoryPanelsEnabled();
  const stackEntries = useMemo(() => {
    const xs = resolveDashboardLayout(panels, layout).xs;
    const ordered = orderPanelsForMobileStack(panels, xs);
    const groups = storiesEnabled
      ? computeStoryGroups(
          ordered.filter((panel) => !groupedIds.has(panel.id) && !isOutputRemoved(panel)),
          xs,
        )
      : [];
    return storyStackEntries(ordered, groups);
  }, [panels, layout, storiesEnabled, groupedIds]);
  // HEL-2029: the dashboard's background (default: the plain theme base) on a wrapper outside the measured viewer, so the
  // canvas spans the viewport; its adapted text colours reach the cards through `App.dashboardCanvas.css`.
  const theme = useThemeOrNull()?.theme ?? "dark";
  const appearance = useMemo(() => backgroundToAppearance(background), [background]);
  const canvas = useDashboardCanvasStyle(theme, appearance);
  return (
    <DashboardAdaptedContext.Provider value={canvas.adaptedKey}>
      <div className="public-dashboard-canvas" style={canvas.style} {...canvas.attributes}>
        <div
          ref={containerRef}
          className={`public-dashboard-viewer${showGrid ? " public-dashboard-viewer--grid" : ""}`}
          style={canvas.gridStyle}
        >
          {!mounted ? null : panels.length === 0 ? (
            <EmptyState
              icon={<Link2 />}
              title="Nothing to show yet"
              description="This dashboard doesn't have any panels."
            />
          ) : showGrid ? (
            <PublicPanelGrid
              dashboardId={dashboardId}
              token={token}
              panels={panels}
              layout={layout}
              width={width}
              groupedIds={groupedIds}
            />
          ) : (
            <ul className="public-dashboard-viewer__panel-list" aria-label="Dashboard panels">
              {stackEntries.map((entry) => {
                if (entry.kind === "story") {
                  return (
                    <PublicStoryListItem
                      key={entry.key}
                      group={entry.group}
                      members={entry.members}
                      dashboardId={dashboardId}
                      token={token}
                    />
                  );
                }
                const { panel } = entry;
                return (
                  <li key={panel.id} className="public-dashboard-viewer__panel-row">
                    {isOutputRemoved(panel) ? (
                      <PublicRemovedPanel panel={panel} headingLevel="span" />
                    ) : (
                      <>
                        <PublicPanelTitleRow
                          panel={panel}
                          dashboardId={dashboardId}
                          token={token}
                          headingLevel="span"
                        />
                        <PublicPanelBody panel={panel} dashboardId={dashboardId} token={token} />
                      </>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      </div>
    </DashboardAdaptedContext.Provider>
  );
}

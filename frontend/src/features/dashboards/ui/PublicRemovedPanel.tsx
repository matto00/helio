import "../../panels/ui/PanelContent.css";
import { panelDisplayTitle } from "../../panels/panelDisplayTitle";
import type { Panel } from "../../panels/types/panel";
import { UnavailablePanelState } from "../../panels/ui/removed/RemovedPanelState";

/** HEL-1863: what the share-link and public viewer shows for an Output panel the list marked `outputAccess: "removed"`:
 *  the title and a generic "Unavailable" state. Chosen at the mount sites (grid card, phone stack item) INSTEAD of
 *  `PublicPanelTitleRow` + `PublicPanelBody`, so no provenance, rows or meta request is made for the panel. In the grid
 *  card the state sits in the card body's flex:1 centring body, like a live empty panel; a stack item keeps its natural
 *  height. */
export function PublicRemovedPanel({
  panel,
  headingLevel,
}: {
  panel: Panel;
  /** `h2` in the grid card; the stack item keeps its span, as `PublicPanelTitleRow` does. */
  headingLevel: "h2" | "span";
}) {
  const state = <UnavailablePanelState />;
  return (
    <>
      <div className="public-dashboard-viewer__title-row">
        {headingLevel === "h2" ? (
          <h2 className="panel-grid-card__title">{panelDisplayTitle(panel.title)}</h2>
        ) : (
          <span className="public-dashboard-viewer__panel-title">
            {panelDisplayTitle(panel.title)}
          </span>
        )}
      </div>
      {headingLevel === "h2" ? (
        <div className="public-dashboard-viewer__card-body">
          <div className="panel-content panel-content--state">{state}</div>
        </div>
      ) : (
        state
      )}
    </>
  );
}

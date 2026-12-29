import { Fragment } from "react";

import { ActionsMenu, type ActionsMenuItem } from "../../../shared/chrome/ActionsMenu";
import { InlineError } from "../../../shared/chrome/InlineError";
import { ConfirmInline, StatusChip } from "../../../shared/ui/index";
import { formatRelativeTime } from "../../../utils/formatRelativeTime";
import type { FolderedRowContext } from "../../folders/ui/FolderedTableBodies";
import { TestConnectionAffordance } from "../../sources/ui/TestConnectionAffordance";
import type { Connector } from "../types/connector";

// HEL-955 design.md D10 / skeptic-final-1.md CR3: the owner-visible completion signal --
// design.md's own Risks section states the up-to-24-hour residual-risk acceptance holds "only
// because of D10's owner-visible completion signal", so it must actually be rendered, not merely
// stored/typed. Distinguishes an out-of-band anonymous completion from a named principal (the
// completing session's own user id) -- the whole point of the signal.
function completionLabel(connector: Connector): string | null {
  if (!connector.completedAt) return null;
  const when = new Date(connector.completedAt).toLocaleString();
  const by = connector.completedBy === "anonymous" ? "anonymously" : `by ${connector.completedBy}`;
  return `Completed ${by} · ${when}`;
}

export function authTypeLabel(connector: Connector): string {
  switch (connector.config.authType) {
    case "bearer":
      return "Bearer token";
    case "api_key":
      return "API key";
    case "oauth2_client_credentials":
      return "OAuth client credentials";
    case "oauth2_authorization_code":
      return "OAuth sign-in";
    case "oauth2":
      return connector.config.oauthProvider === "google_sheets" ? "Google Sheets" : "OAuth";
    default:
      return "No auth";
  }
}

interface ConnectorRowProps {
  connector: Connector;
  /** Below the breakpoint "Test connection" lives in the menu instead of beside it. */
  isNarrow: boolean;
  isConfirmingDelete: boolean;
  /** The 409 notice for a delete the server refused (dependents), shown as a full-width row below. */
  conflict: string | undefined;
  folderRow: FolderedRowContext;
  onEdit: () => void;
  onTestFromMenu: () => void;
  onAskDelete: () => void;
  onConfirmDelete: () => void;
  onCancelDelete: () => void;
}

/** One connector row of the Connectors table (extracted verbatim from `ConnectorsPage`, plus the HEL-2035 "Move to"
 *  menu item and drag wiring). */
export function ConnectorRow({
  connector,
  isNarrow,
  isConfirmingDelete,
  conflict,
  folderRow,
  onEdit,
  onTestFromMenu,
  onAskDelete,
  onConfirmDelete,
  onCancelDelete,
}: ConnectorRowProps) {
  const isImplicit = connector.config.implicit === true;
  const completion = completionLabel(connector);
  const menuItems: ActionsMenuItem[] = [
    ...(isNarrow ? [{ label: "Test connection", onClick: onTestFromMenu }] : []),
    { label: "Edit", onClick: onEdit },
    ...(folderRow.canMove ? [{ label: "Move to…", onClick: folderRow.startMove }] : []),
    {
      label: "Delete",
      danger: true,
      // HEL-824 skeptic-final-1.md change request 4: `ConnectorEntityService.delete` returns 409
      // unconditionally whenever `dependentCount > 0` -- there is no force-delete path. Offering a
      // confirm that can never succeed is a false affordance, so Delete is disabled up front
      // instead of promising an "anyway" override that doesn't exist.
      disabled: connector.dependentCount > 0,
      onClick: onAskDelete,
    },
  ];
  return (
    <Fragment>
      <tr className="connectors-page__row" {...folderRow.dragProps}>
        <td className="connectors-page__td">
          <div className="connectors-page__name-cell">
            {connector.name}
            {connector.pending && (
              <StatusChip intent="warning" dashed>
                Pending completion
              </StatusChip>
            )}
            {connector.signIn?.state === "needs_sign_in" && !connector.pending && (
              <StatusChip intent="warning">Sign in needed</StatusChip>
            )}
            {isImplicit && (
              <StatusChip intent="neutral" dashed>
                Auto-created
              </StatusChip>
            )}
          </div>
          {completion && (
            <div
              className="connectors-page__completion-signal"
              data-testid={`completion-signal-${connector.id}`}
            >
              {completion}
            </div>
          )}
        </td>
        <td className="connectors-page__td">{connector.kind}</td>
        <td className="connectors-page__td connectors-page__td--mono">{connector.baseUrl}</td>
        <td className="connectors-page__td">{authTypeLabel(connector)}</td>
        <td className="connectors-page__td">
          {connector.dependentCount} source
          {connector.dependentCount === 1 ? "" : "s"}
        </td>
        <td className="connectors-page__td">{formatRelativeTime(connector.updatedAt)}</td>
        <td className="connectors-page__td connectors-page__td--actions">
          {isConfirmingDelete ? (
            // HEL-1022: the menu that triggered this has already closed (see
            // `ActionsMenu.handleItemClick`, which calls `close()` before `item.onClick()`) -- the
            // inline confirm has nowhere else to live once it does, so it swaps into this same cell.
            <ConfirmInline
              confirmAriaLabel={`Confirm delete ${connector.name}`}
              onConfirm={onConfirmDelete}
              onCancel={onCancelDelete}
            />
          ) : (
            <div className="connectors-page__row-actions">
              {/* HEL-1022: standalone at/above the breakpoint ONLY -- exactly one of this button / the
                  menu item is ever mounted for the current width. */}
              {!isNarrow && (
                <TestConnectionAffordance
                  type="rest_api"
                  buildConfig={() => ({ connectorId: connector.id })}
                  buttonClassName="connectors-page__btn connectors-page__btn--secondary"
                />
              )}
              <ActionsMenu
                label={`${connector.name} actions`}
                items={menuItems}
                triggerAttributes={{ "data-move-opener": connector.id }}
              />
            </div>
          )}
        </td>
      </tr>
      {conflict && (
        <tr className="connectors-page__row connectors-page__conflict-row">
          {/* HEL-824 skeptic-final-1.md change request 2: a full-width row beneath the connector's own
              row, outside the nowrap `--actions` cell, which explicitly allows wrapping
              (`--td--conflict`) and can never drive table width. */}
          <td className="connectors-page__td connectors-page__td--conflict" colSpan={7}>
            <InlineError error={conflict} variant="banner" />
          </td>
        </tr>
      )}
    </Fragment>
  );
}

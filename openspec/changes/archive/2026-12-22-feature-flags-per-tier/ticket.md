# HEL-2216: Feature flags: turn any feature on or off per user group from one config object, starting with Google Sheets

## Description

Helio has no feature flags today. Google Sheets is on or off only as a side effect of whether one server address is set. The owner wants flags that any feature can use, so work can ship before it is released to users.

The owner's words, 2026-12-21:

* "Off, but let's be careful how we implement feature flags in our code base. because I'd like to make it trivial to toggle them, something like a config object."
* "Let's do flags per user group."
* "And this should all live in the back end as far as the logic goes. The front end just checks for the flag. Whether to render the component."

**Done when**

* All flags live in one config object in the backend. Each has a name, a line saying what it does, and the user groups it is on for.
* The groups are the account tiers Helio already has: free, beta and owner.
* Turning a feature on or off for a group is a one-line change, with no other file to edit.
* The backend decides. It works out each flag for the signed-in user and refuses the feature's API routes when the flag is off.
* The app receives plain on/off answers with the signed-in user, and only checks them to decide whether to show a component. It holds no rules, groups or defaults of its own.
* The MCP server gets the same answer, through the same refusal.
* Google Sheets is the first flag, and it is **off for every group**. Its tile is not shown.
* Adding a flag takes a few lines, and a short how-to says which ones. It also says to delete a flag once its feature is fully live.
* Tests cover Sheets on and off, and on for one group only.

**Not in scope**

* Percentage rollouts, flags for single users, an admin screen, or an outside flag service.
* New user groups.
* Moving existing settings such as rate limits into flags.

+++ Agent notes

* Start after [HEL-514](https://linear.app/helioapp/issue/HEL-514/google-sheets-connector-config-ui-mcp-create-tool) merges. Until this lands, Sheets shows its tile with "Google Sheets is not available yet". This ticket hides the tile instead.
* [HEL-514](https://linear.app/helioapp/issue/HEL-514/google-sheets-connector-config-ui-mcp-create-tool) leaves `GOOGLE_SHEETS_REDIRECT_URI` out of `cd-backend.yml`. Restore it here once the flag is off for everyone, so turning Sheets on needs only the flag. The Google console steps are still needed first.
* Groups: `UserTier` in `domain/model/model.scala` (Free, Beta, Owner). The signed-in user response already carries the tier (`AuthProtocol`).
* Today's Sheets switch: `GoogleSheetsWiring`, `GoogleSheetsGrantService.available`, and `Main.scala`.
* Settle in design: background work and shared resources, where no user is signed in or the owner's tier differs from the viewer's (scheduled runs should probably use the resource owner's tier). Say what happens to a Sheets source that already exists when the flag goes off.
* Settle in design: whether an environment variable can override the config object, so a feature can be turned off in production without a release.
* The connector-types list feeds both the tiles and MCP. Filter it by flag in one place.
* A flag that is on while its setup is missing must behave as off and log a warning at startup.
* The app must treat a missing flag as off.

+++


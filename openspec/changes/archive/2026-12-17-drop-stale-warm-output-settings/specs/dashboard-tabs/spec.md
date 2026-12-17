## ADDED Requirements

### Requirement: A warm copy never restores an Output's old settings

A dashboard's warm copy, in memory or stored in the browser, SHALL NOT render an Output's settings older than the latest settings save the client knows of: either a save made in this tab, or an Output's `settingsUpdatedAt` in the change signals the tab holds that is later than the held or stored metadata's own last-saved time (or, for a dashboard the caller does not own, later than when that Output's metadata or row window was read). Such an Output's metadata and row windows SHALL be read fresh; the rest of the copy, including the panel list and other Outputs, SHALL still restore warm under the existing rules. A save made in this tab SHALL take effect for every dashboard showing that Output immediately. A save made in another tab, by another person, or by an agent SHALL take effect on the next page load or reload, and otherwise once the change signals next refresh: every 2 minutes while the page is visible, and when the page becomes visible on a dashboard view at least 30 seconds after the previous such refresh. This SHALL hold both when the dashboard is loaded by its address and when it is opened from inside the app. A dashboard whose bound Outputs had no settings saved since its copy was captured SHALL render entirely from its warm copy, except that after a patch-set or proposal apply in this tab whose response does not name the Outputs it changed, the client MAY re-read the Output settings and row windows of any warm copy captured before that apply.

#### Scenario: Address-bar load after an Output save shows the new settings

- **WHEN** the user opens dashboard A (showing Output O), then opens dashboard B and waits until A's copy is stored, saves a new chart note on O, and then loads A's address
- **THEN** A shows the new note on that first load, and again after a reload

#### Scenario: In-app open after an Output save in this tab shows the new settings

- **WHEN** the user opens dashboard A (showing Output O), then dashboard B, saves a new chart note on O in this tab, and opens A from inside the app
- **THEN** A shows the new note

#### Scenario: A change made elsewhere takes effect on load and on return to the page

- **WHEN** O's settings are saved in another tab, by another person who can edit it, or by an agent's applied proposal, after A's copy was captured
- **THEN** loading or reloading A shows the saved settings, and opening A from inside the app after the change signals next refresh (including the page becoming visible on a dashboard view at least 30 seconds after the previous visible-refresh) shows them too

#### Scenario: A copy captured after a save but holding older metadata is not trusted

- **WHEN** another person saves O while this tab still holds O's older metadata, and the user then opens and later reloads dashboard C (also showing O)
- **THEN** C shows O's saved settings on that reload

#### Scenario: An unchanged dashboard still opens warm

- **WHEN** dashboard C, whose bound Outputs had no settings saved since its copy was captured, is reloaded or opened within the TTL while an Output not bound to C was edited
- **THEN** C renders from its warm copy without requesting its panel list or any Output's metadata again

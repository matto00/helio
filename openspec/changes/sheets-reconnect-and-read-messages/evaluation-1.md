## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `33a35a7f83031571fb3d18a69ee636a93329f1d1` (code of `7deac4f24`) against `fc4b7531a`. Google and Twitch were not called.

### Phase 1: Spec Review — FAIL

- Every acceptance criterion of HEL-2293 and HEL-2313 is implemented, and the deltas and tasks match the code (the connection-test sentence
  in `proposal.md` is fixed by the uncommitted edit).
- Issue: existing behaviour outside the ticket broke. "Edit settings" of every REST source now shows the form several times (Change Request 1).

### Phase 2: Code Review — FAIL

**Gates.** Records read and accepted for this code key: backend 6 shards (I added up the `Tests:` lines: 16,911 passed, 0 failed), Scala quality,
lint, typecheck, format, test rules, OpenSpec, schemas, build, touched jest, HEL-2283's browser spec. The eight mutation logs hold the red tests
that `mutations.md` names; the two committed red runs are byte-identical to the runner's logs. New runs of mine:

| Run | Log (`runs/HEL-2293/gate-records/`) | Result |
| --- | --- | --- |
| Full `npm test` | `jest-full-1229-042521-2246441.txt` | 1,448 and 14,378 passed |
| Browser specs of the Sheets edit form, row cap notice, Sheets form and return, flag tile | `e2e-sheets-1229-042400-2237077.txt` | **7 failed**, 12 passed |

**Defect: two siblings with the same key.** `SourceDetailPanel.tsx:203` renders `<EditSourceSettings key={source.id}>` and line 240 now renders
`<GoogleSheetsConnectionNotice key={source.id}>` under the same parent. React says "Encountered two children with the same key" and duplicates
the form. The notice is mounted for every `rest_api` source, whatever the flag, so production would show this on release with `googleSheets` off.
Probe on a plain REST source of a free-tier user (`evidence/duplicate-edit-form-probe.txt`, screenshot
`DEFECT-plain-rest-duplicate-edit-form.png`): first click 3 forms; second click (close) still 3; third 4; fourth (close) still 4. The forms can't be
closed. Twitch never met this because a Twitch source has no edit form. Failing specs: `hel2227-sheets-edit-range` (1) and
`hel2235-edit-source-row-cap-notice` (6). All jest suites pass, so no jest test sees it.

**The points I was asked to judge**

- *Flag off, design D6.* Correct. Live: own grant `200 {"connected":true}` only; access token the same; signed out `401`; another user
  `{"connected":false}`, also with `?userId=` of the first; start `403 FEATURE_OFF` for a session and for a token; Connector create `403`; `DELETE` `204`, then
  `false`. With the flag on, scopes and timestamps are back. The callback answers `503` on this backend (no app address); the redirect while off is in the route spec.
- *No leaks.* The reply is replaced in `RestSignInRepeat`, which every Sheets read and the connection test go through, from the status alone. The specs plant
  the token, sheet id, tab, column and Google's words and look at the answers, stored run errors and captured log lines. The connection test's older line drops its excerpt for `oauth2`
  only. Every text of the "A header row was refused" line has positions or limits only. `429` and `5xx` still quote Google on the owner's own direct read, as before and as the design says.
- *Editor of a shared pipeline.* Every step is put to "the source's owner"; the repeated-header text states a fact. Nothing tells an editor to do what they can't.
- *The check after a `401`.* Sound. A token that was replaced leaves the grant alone (tested). A reconnect that lands while the refresh is in flight is safe too: storing and
  removing both compare the refresh credential under the row lock (`GoogleSheetsGrantConcurrencySpec`). The wait is bounded and tested; 15 s + 3 s stays under Pekko's 20 s. The check is
  behind the flag gate. Client-credentials and authorization-code reads take the same branches as before; the new status mark is read only for `oauth2`.
- *Twitch.* Unchanged: its page suite has no edit, its Settings suite only an import and a mock, HEL-2283's browser spec passes 20 of 20, and the texts match line for line.
- *Two buttons named "Disconnect".* A defect of this change, small. Before it the section had one row. Now the accessibility tree has two identical buttons, and the
  provider's label is a plain `<span>` tied to neither. The same page names its other repeated row actions apart (`Revoke <token>`, `Delete <entry>`, the latter with a comment saying why). The confirm step
  names the provider, so nobody disconnects the wrong account unseen. Two "Retry" buttons have the same problem. See Change Request 2.
- *Test rules, sizes, docs.* No new browser test. The new tests are at the cheapest level that sees their fault. No new or grown file passes 400 lines. Docs, contract skill and MCP texts match the code; the
  line reference `GoogleSheetsOAuthRoutes.scala:114` is right.

### Phase 3: UI Review — FAIL

I looked at all states in both themes at 1280 and 390 px, on the e2e lane backend with the consent page, start and the failing preview stubbed. The new notice and the
Settings rows are sound: they look like the Twitch notice, there is no horizontal overflow, focus goes to Confirm and then to "Google Sheets is disconnected.", the grant and its credentials are
deleted while the Twitch grant stays, and there is no Connect or Reconnect while off. The phase fails on the duplicated edit form and its React console errors.

Screenshots in `/home/matt/Development/helio/.concertino/runs/HEL-2293/evidence/screenshots/`, each as `<state>-<light|dark>-<1280|390>.png`:
`source-no-grant`, `source-connected`, `source-preview-422`, `source-preview-422-full`, `source-returned`, `source-status-failed`, `source-off-grant`, `source-twitch-reference`, `settings-sheets-only`,
`settings-both`, `settings-confirming`, `settings-disconnected`, `settings-off-sheets`, `settings-off-both`; and `DEFECT-plain-rest-duplicate-edit-form.png`.

### Overall: FAIL

### Change Requests

1. **`frontend/src/features/sources/ui/SourceDetailPanel.tsx:238-241`: give the notices a key of their own.** For example ``key={`grant-${source.id}`}`` on both
   `TwitchConnectionNotice` and `GoogleSheetsConnectionNotice`, so neither shares a key with `EditSourceSettings` or `WebhookDeliverySection`.
   - Add a jest test, red first, in an existing `SourceDetailPanel` or `EditSourceSettings` suite: on a `rest_api` source, open, close and open "Edit settings" after the Connector list has
     loaded; there is exactly one form when open and none when closed.
   - Rerun `hel2227-sheets-edit-range.spec.ts` and `hel2235-edit-source-row-cap-notice.spec.ts`; both must pass.
2. **`frontend/src/features/settings/ui/ConnectedAccountRow.tsx:54`: tie each row's buttons to its provider.** `role="group" aria-label={product}` on the
   `.connected-account` div does it (`ConnectorSignInSection.tsx:89` does the same) and leaves the button names, and so Twitch's expectations (C6), as they are. In `ConnectedAccountsSection.test.tsx`,
   replace `getAllByRole("button", { name: "Disconnect" })[1]` with a query inside the "Google Sheets" group.

### Non-blocking Suggestions

- `GoogleSheetsRefusalSpec` starts one more embedded Postgres, while design D7 says "no new database". The split is justified by file length; correct the sentence.
- The new log lines are captured for a preview and a connection test, not a run. The code path is the same, so I ask for nothing.

### Housekeeping

- Both servers were stopped. My temporary browser spec was removed; nothing in the code was changed. Rows were written only to `helio_hel2293`; one user of the route probe (`eval2293-b-*`) is still there.
- My first probe printed part of a throwaway access token of a deleted lane user; that log is deleted.

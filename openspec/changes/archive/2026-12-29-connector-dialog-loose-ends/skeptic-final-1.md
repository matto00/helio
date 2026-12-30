## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `93c67f20ecd6a0ef6094dc70ceb87ed460ef924a`, live base `ed2e672f49a85d75f3cac3a9f0a1a1c326680413`.
Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2323/evidence/skeptic-final-1/`.

### What I verified (with evidence)

The eight points:

| Point | Result | Ground |
| --- | --- | --- |
| Return address in the edit dialog, with Copy | Met, ready and pending | `EditConnectorModal.tsx`; `sign-*`, `signpending-*` |
| Sign in keeps the unsaved name | Met | Live round trip through the real callback (declined access), name back in the form, stored name unchanged; `kept-*` |
| Log line names its callback | Met for all three | `sessionRedirectIdentity(callback)` and its three callers, one spec each |
| Seed row in `CONTRIBUTING.md` | Met | `ownerColumns` leaves out `SET NULL` references, and the self-test asserts a row per column; CI runs `selftest:dev-data` |
| Numeric host named as the server does | Met | The same rows in jest and in `SecretDestinationSpec`; also tried two `@` signs, backslashes and hex on the pattern |
| Second Save stores the credential | Met | Live, below |
| Pending Connector offers no Replace credential | Met, bearer and sign-in | 0 such buttons in all eight runs; `bearerpending-*`, `signpending-*` |
| Space above the message | Met | `replacemsg-*`, after a real 409 |

**No server check is weaker.** The only production backend change is the text of the log line. `SecretDestination`,
`ConnectorAddressWrites` and the credential routes are not in the diff.

**Trying to get "updated" without the credential being stored.** Real backend, a second session moving the Connector. In every case
the dialog closed only after a `PUT .../credential` with the typed value answered 200:
1. Moved to the typed address, with a rename in the same save: PATCH 200, PUT 409, value kept, second Save PUT 200.
2. After the conflict, the address respelled in another case and with the default port: still asked, PUT 200.
3. The rename's answer brings the new address into the page, then the PUT is lost on the network: value kept, 409, then 200.
4. The conflict's reread fails: value kept, 409 again, then 200.
5. After the conflict, the first address typed, then the other again: value kept, the field stays.
6. Moved to a third address: value kept, sent for the typed address with the fresh expected address.
7. "Replace credential" open during the move: 409, stays open, names the new address.
8. A full-width host that a browser reads as the stored one: the form does not ask, the server refuses with 400, the dialog stays open.

**Trying to break the kept name:**
- Markup and non-ASCII text in the name: shown as text. An unsaved base URL is not kept. A reload does not open the dialog again.
- Browser Back from the provider, then a plain visit: no dialog. A later sign-in with no name change removes the old record.
- The stored name became the kept one: Save writes nothing.
- Session gone at the provider: the record is deleted, and the message still appears after logging in again.
- The list fails on the landing: the dialog opens after Retry, and Save stores the name.

**Look**, light and dark at 1280 and 390 px: spacing, type and controls match the Add form. The only console entries are the browser's
lines for the responses I provoked.

**Gates.** Read the recorded logs for this commit: lint, format, build, `npm test` (1448 + 14583 passed). Full backend suite: 16984
passed, 2 failed, in an S3 source edit spec and a wide-row timing control; neither touches this change, and both passed alone
(13 of 13). Own check: jest for `features/connectors`, 28 suites, 257 tests passed (`skeptic-connectors-spot`). Red runs are committed
and the mutations cover each fix.

### Verdict: CONFIRM

### Non-blocking notes
- At 390 px the failure toast covers the top of the reopened dialog's footer buttons until it is dismissed. Both can be pressed.
- After leaving for the provider and pressing Back, the record stays in the tab until the next sign-in, a sign-out or 15 minutes. It is
  read only on a sign-in landing, and every sign-in started here replaces or removes it, so it cannot reopen the wrong dialog.

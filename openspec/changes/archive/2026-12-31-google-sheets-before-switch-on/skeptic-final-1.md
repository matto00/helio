## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed: `d25589bf1ead817c04d6ed261c992339041088d1` against the live base `1ca8d3fcd2171c60f0629a7d2b13ef58d5bf698f`.

### What I verified (with evidence)

**Gates.** Lint, format, test and build ran fresh through `run-gate.sh` on this commit, all with exit status 0 (Jest: 1451 and 14695 tests passed);
no call answered `REUSED`, so no spot check was due. Backend: the log `backend-test-1798723117157-1098286.log` names `d82e49e5e`, exit status 0,
17145 tests in 1611 suites, 0 failed. Only documents changed between that commit and this one. I did not run the full suite again, as ordered.
I ran 7 Google Sheets suites myself: 91 tests, 0 failed
(`/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/skeptic-final-specs.log`).

**Done when**

1. *Google is busy.* `RestSignIn.sheetsText` turns `429` and `500` to `599` into two fixed texts. `GoogleSheetsMessages.isMessage` shows them in a run and
   its stored error; `isUpstream` gives `503` with `Retry-After` elsewhere. `GoogleSheetsReadMessageSpec` and `GoogleSheetsRefusalSpec` cover preview,
   refresh, dry run, step preview, run, infer, connection test and create. The request counts (4 for engine reads, 1 for the others) are asserted.
2. *Disconnect.* `GoogleSheetsGrantService.disconnect` removes the grant, then `GoogleTokenClient.revoke` asks Google. An unconfirmed end is a `200` body
   that both pages turn into a sentence. A spec sees empty tables while Google has not answered.
3. *Refused reads.* `claimRefusalCheck` is one conditional `UPDATE` on the database clock, taken before Google is asked. It covers a refresh that works,
   fails or throws, and two instances (`GoogleSheetsRefusalSpec`, `GoogleSheetsTokenProviderSpec`).
4. *A test per point against the fixture servers.* Yes. The three red runs are committed, and all 12 mutation logs show failing tests.

**Must not.** The token goes in the form body only. A log line holds a status and a plain error code, or an exception class. `RootLogCapture` checks both.
None of the four texts quotes anything.

**Races, read in the code**

- Disconnect against a refresh: `storeRefreshed` compares the refresh credential under the row lock and writes nothing after the removal. A rotated
  token makes `removeIfRefreshCredential` answer `false`, and the disconnect starts again with the new token.
- Disconnect against a reconnect before the removal: the loop runs up to 3 times, then removes whatever is there and says "not confirmed". Both ends
  are tested with a reconnect placed inside the decryption. A reconnect after the removal but before Google acts loses the new access; design.md says so.
- Disconnect against `invalid_grant`: no grant is left, so the answer is `204`, which is right.
- Claim against a reconnect or a disconnect: the `UPDATE` names the access credential that was compared, so it changes no row.
- A process that dies after the claim costs one check for 10 minutes. The read's own text does not change.

**Time limit and late replies.** A timer completes the promise whatever the request does. A reply after the deadline is read with 1 ms left and so
cancelled. A reply that never starts is ended by the idle limit of the same length. The pool is separate and has no retries.

**No test reaches Google.** Every client built in `backend/src/test` is the stub (it overrides `revokeImpl`) or points at `127.0.0.1`, and the revoke
address is derived from that one. Any other last segment sends nothing (tested). The browser test that sends a real `DELETE` has no stored grant.

**Texts**

- The `429` and `5xx` texts are true wherever they appear.
- The sentence beside Disconnect is what Google documents for a confirmed end; the owner chose it.
- "Google did not confirm" is also true when Google was not asked (unreadable token, grant replaced three times) and when Google acts after the limit.
- After a confirmed end nothing is added. The sentence does not appear in Twitch's row.

**Owner's test rules.** No new browser test and no new spec file. Behaviour is tested where it is cheapest: a local server for the HTTP leg, the route for
the order, Jest for the texts. I found no cheaper test for any of them. `removed-tests.json` has the owner's answer in `ticket.md`.

**UI, seen by me** in the running app, light and dark, at 1280 and 390 px. All `google-sheets` routes and the flag were mocked, every other host was
aborted, and my two users have no stored grant. No sideways overflow. The new lines use the existing text classes and match the lines around them; both themes
read well. In Settings the focused status paragraph holds the unconfirmed text. Pictures and output are in
`/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/skeptic1/` (8 pictures and `ui.txt`).

**Fixtures.** 2 users, both recorded: `helio_hel2331/44f22ce9-e933-4826-b4e9-4c89ac8013a1` and `helio_hel2331/a43cea33-755f-4d55-a0f5-fcf6b01da656`.
Servers stopped.

### Verdict: CONFIRM

This holds for this commit. The later merge of `origin/main` (HEL-2258 touches `GoogleSheetsReadMessageSpec` and the contract skill) is not covered.

### Non-blocking notes

- In Add source, when the status read after a disconnect fails, focus falls to the page body (seen at 390 px in both themes). This change did not touch
  that code, and the panel is a live region.
- The pull request should say that ending the access also removes the consent of "Sign in with Google" for that Google account, and name the 10-minute
  window, as the driver ordered.

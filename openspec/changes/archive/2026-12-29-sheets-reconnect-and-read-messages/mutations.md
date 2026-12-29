# Mutations

Each was applied to the committed code (7deac4f24), run, and reverted; the tree was clean afterwards. The logs are the runner's own, in
`/home/matt/Development/helio/.concertino/runs/HEL-2293/gate-records/` (`mutation-N-*.txt`). Where one run holds two mutations, their
target tests do not overlap.

| Run | Mutation | Red (test) | Result |
| --- | --- | --- | --- |
| 1 | A text `The sheet PayrollTab is gone` added to `GoogleSheetsMessages` and its set | `GoogleSheetsMessagesSpec` "recognise every text it declares" | 4 failed, 17 passed (with the next row) |
| 1 | Start route ungated (`whenSheetsOn` removed) | `FeatureFlagSheetsRoutesSpec` "refuse start with 403 FEATURE_OFF", "run the flag check before the session-only check", "the refusal body the seam fixture pins" | as above |
| 2 | `NoAccess` dropped from the set | `GoogleSheetsMessagesSpec` "be shown as written and answer 422", "recognise every text it declares" | 3 failed, 18 passed (with the next row) |
| 2 | Status route gated again | `FeatureFlagSheetsRoutesSpec` "answer the status while off with the yes or no" | as above |
| 3 | The column name put back into the repeated-header text | `GoogleSheetsShapeAndGuardSpec` "fail with a message naming the problem for a duplicate ..." | 2 failed, 48 passed (with the next row) |
| 3 | Scopes and timestamps put back into the flag-off status | `FeatureFlagSheetsRoutesSpec` "answer the status while off ..." | as above |
| 4 | The `403` mapping removed | `GoogleSheetsRefusalSpec`, the four `403` tests | 4 failed, 18 passed |
| 5 | The check after a `401` removed | `GoogleSheetsRefusalSpec` "read as not connected ...", "stay connected, with the new token stored ...", "not hold the read back ..." | 3 failed, 19 passed |
| 6 | Google's reply added to the new log line | `GoogleSheetsRefusalSpec`, the four log tests (`400`, `401`, `403`, `404`) | 4 failed, 18 passed |
| 7 | Reconnect condition set by any failed read, not only `422` | `GoogleSheetsConnectionNotice.test.tsx` "offers no Reconnect after a read that failed with 503 / 429 / 502 / undefined" | 4 failed, 13 passed |
| 8 | The flag-off branch lets a problem's button through | `GoogleSheetsConnectionNotice.test.tsx` "offers no Connect or Reconnect while off" (both) | 2 failed, 15 passed |

## Section 6 (applied to `6a23a63d8`)

The wait and the `422` rule that runs 5 and 7 guarded are gone; these replace those guards.

| Run | Mutation | Red (test) | Result |
| --- | --- | --- | --- |
| 9 | Single flight removed (every refused read starts its own check) | `GoogleSheetsRefusalSpec` "start one refresh for many reads refused at the same moment" | 1 failed, 23 passed |
| 10 | The check is never cleared when it ends | `GoogleSheetsRefusalSpec` "check again on the next refused read after a check that failed or threw" | 1 failed, 23 passed |
| 11 | The 3 s wait put back in `RestSignInRepeat` | `GoogleSheetsRefusalSpec` "hold up neither the refused read nor another source's read ..." (the other read is answered "busy") | 1 failed, 23 passed |
| 12 | "reconnect Google Sheets" dropped from `NoAccess` | `GoogleSheetsMessagesSpec` "say to reconnect Google Sheets in exactly the two texts ...", "be shown as written and answer 422" | 2 failed, 5 passed |
| 13 | The page offers Reconnect after any failed read, without looking for the words | `GoogleSheetsConnectionNotice.test.tsx` "offers no Reconnect after" a wrong tab, a deleted sheet, a repeated header, an outage, no answer | 5 failed, 14 passed |

# Mutations (task 2.4)

Each was applied to the committed code (70a3be5fe), run with `testOnly`, and restored from the commit; `git status` was clean after each.
Raw logs: `.concertino/scratch/HEL-2266/mut1.txt` to `mut7.txt` in the main checkout.

| # | Mutation | Red test(s) |
| - | -------- | ----------- |
| 1 | `NotConfigured` dropped from `GoogleSheetsMessages.Exact` | `GoogleSheetsMessagesSpec`: "be shown as written and answer 422 ...", "recognise every text it declares" |
| 2 | New unregistered `val Forgotten` in the object | `GoogleSheetsMessagesSpec`: "recognise every text it declares" |
| 3 | New interpolated literal in `RestRowShape` | `GoogleSheetsMessagesSpec`: "be the only place the producers of a Sheets read write a sentence" |
| 4 | New plain literal in `GoogleSheetsConnectorTokenSource.message` | same literal-scan test |
| 5 | Sign-in mark not attached for `oauth2` (`RestRequestComposer`) | `GoogleSheetsReadMessageSpec`: "say to reconnect when Google answers 401 ..." |
| 6 | `isUpstream` removed from `isBusyError` | `GoogleSheetsReadMessageSpec`: "answer 503 with Retry-After ..."; `GoogleSheetsMessagesSpec`: "answer 503 when Google Sheets is unavailable" |
| 7 | The `401` mapping removed (`RestSignInRepeat`) | the `401` cases of `GoogleSheetsReadMessageSpec`, `GoogleSheetsDriverReadSpec` and `GoogleSheetsSourceFlowSpec` |

After the first evaluation (test added for suggestion 2, applied to 755c10cd2 plus that test, restored from the commit; log `mut8.txt`):

| # | Mutation | Red test |
| - | -------- | -------- |
| 8 | The "header cell N is empty" pattern dropped from `GoogleSheetsMessages.Numbered` | `HeaderRowLimitRoutesSpec`: "answer 422 with the shape text on preview" (got `502`) |

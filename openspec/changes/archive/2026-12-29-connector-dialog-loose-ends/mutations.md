# Mutations

Each fix broken once, the tests run, the file restored from the commit. Frontend runs cover the four new specs (44 tests); the
backend run covers the three callback specs (33 tests).

| Fix broken | Failed | Red tests |
| --- | --- | --- |
| D4: the written numeric host is never used | 7 | the six `a numeric host` rows; "names a numeric host as written" |
| D5: nothing is remembered about what was asked | 4 | "keeps the credential after a 409", "after the list is refreshed", "still asks after a path edit, and after the host is retyped", "drops the credential with the field when the address opened with is typed back" |
| D5: only the last asked origin is remembered | 1 | "still asks after a path edit, and after the host is retyped" |
| N1: a hidden field keeps its value | 2 | "drops the credential whenever the address stops naming one", "drops the credential with the field when the address opened with is typed back" |
| N3: the hint always says "This is another address" | 1 | "keeps the credential after a 409, and the second Save stores it" |
| D6: a pending Connector is not treated as waiting | 3 | "offers no button and shows no mask" for bearer, client credentials, sign-in |
| D1: no redirect address in the edit form | 4 | the four `the redirect address` tests |
| D2: the record is written with the name as it was at the click | 1 | "keeps the name as it is when the browser leaves, also one typed while the sign-in starts" |
| D2: nothing is written | 5 | both reopen tests, "reopens once only", "is not read on a visit that is no landing", "keeps the name as it is when the browser leaves" |
| D2: an older record is not removed | 2 | "opens nothing when the name is unchanged / blank, and drops an older one" |
| D2: the record is read on any visit | 2 | "is not read on a visit that is no landing", "opens nothing when the name is unchanged, and drops an older one" |
| D2: the kept name is not put in the field | 3 | both reopen tests, "keeps the name as it is when the browser leaves" |
| D7: the shared form class is removed | 1 | "spaces its fields and message as the other connector forms do" |
| D3: each of the three callbacks passes another name | 3 | one per callback: `GoogleSheetsOAuthIdentitySpec`, `TwitchConnectSpec`, `ConnectorSignInReadSpec` |

Added after evaluation 1, run on `EditConnectorModal.redirectAddress` (9 tests):

| Fix broken | Failed | Red tests |
| --- | --- | --- |
| Not set up: the sign-in section is not told | 2 | "says so once on a server that is not set up, offering no sign-in", signed in and not |
| Not set up: the form says it too for a Connector that is not pending | 3 | the same two, and "says so once when the sign-in was asked for before the address answered" |

Guards, green with and without the change: "opens nothing for another user", "after 15 minutes" and "for a Connector that no
longer exists" (the first two are `returnRecordFor`'s rules), the named-as-the-browser-does rows of `connectorOrigin.test.ts`, the
numeric-host rows of `SecretDestinationSpec`, "does not ask when the form was not touched", "keeps the hint of a Connector without a
credential", "is not asked for by a ... connector".

No test covers the import of `signInReturnState` in `store/store.ts`.

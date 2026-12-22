## Standing Constraints

## 1. Red evidence (before any implementation edit)

- [x] 1.1 Write the jest tests of group 3 (3.1-3.3) and the e2e spec (3.5) against the unchanged code
- [x] 1.2 Run them; save verbatim runner output (jest --json --outputFile / Playwright JSON or `> file 2>&1`) as .txt
- [x] 1.3 Commit the red tests and red output before touching ConnectorSelectField.tsx

### Frontend

## 2. Picker

- [x] 2.1 ConnectorSelectField.tsx: remove `retryOnFailure` (prop, JSDoc, destructure); `showFailure = status === "failed" || retrying`
- [x] 2.2 GoogleSheetsSourceForm.tsx: delete the `retryOnFailure` line at the picker call site only
- [x] 2.3 Check the banner in the REST form at desktop and 375/390 px, light and dark, on the running app; fix layout in ConnectorSelectField.css only if needed

### Tests

## 3. Tests

- [x] 3.1 Replace RestApiForm.failedList.test.tsx GUARD: failed load shows alert + Retry, no "No REST Connector yet", no create offer
- [x] 3.2 REST Retry: re-requests the list, shows the loaded connector; Retry failing again keeps failure + enabled Retry
- [x] 3.3 REST fill-fail-retry test: every typed field keeps its value after Retry succeeds
- [x] 3.4 ConnectorSelectField.test.tsx: failed -> banner (no prop); successful empty load -> empty state, no banner
- [x] 3.5 New e2e/hel2213-rest-connector-list-failure.spec.ts: route-fail GET /api/connectors, banner, Retry, fields kept; empty list shows empty state; desktop + phone
- [x] 3.6 Mutation: re-gate showFailure behind a flag the REST form does not set -> 3.1-3.3 and 3.5 go red; record it
- [x] 3.7 Run existing Sheets connector tests and the selected e2e files (grep-selected) in full; lint, typecheck, format
